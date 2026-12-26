# Kitsu 2.2 • LUT na gravação: queda de FPS e melhorias de cinema

## Diagnóstico (queda de 24→12 e 30→8 fps com LUT)

Com filme + LUT ligados, **a GPU desenha cada quadro duas vezes com o shader completo**: uma no visor (`previewProgram.draw`) e outra no codificador (`drawEncoder`). O visor não tinha teto de resolução na gravação e o shader inteiro (desfoque, nitidez, brilho, halação, estria, aberração) rodava nas duas passadas. Um estoque típico com LUT custa ~3× o custo de "cor + LUT" puros e um pesado ~4,8× (medido no harness; os laços de amostragem dominam). Na Mali-G52 MC2 do Helio G85 (POCO C65) 1080p × 2 passadas × esse custo passa de 1/fps: a câmera perde quadros e o gate de fps entrega 8-12.

Além disso `filmVideoBlockReason` liberava até 1080p@60 e 4K@30, onde esse aparelho nunca teria folga.

## O que foi feito

| Mudança | Onde | Efeito |
|---|---|---|
| **Governador de custo** (6 níveis) | `FilmGovernor.kt`, `FilmGl.kt` | Mede o custo real do quadro e tira trabalho na ordem que menos aparece: 1) visor ≤ 520 kpx; 2) visor LITE (cor+LUT+joelho+vinheta idênticos ao arquivo, sem passadas de vizinhança); 3-5) arquivo sem estria → sem brilho/halação → sem desfoque/aberração/nitidez. **Cor e LUT nunca saem.** Sobe de volta com folga, trava o teto se oscilar. Nível inicial 1 no C65. |
| Visor LITE | `FilmShader` (`#define LITE`) | 24% do custo do shader completo (medido). |
| Soma de ângulos nas espirais | shader + `FilmProgram.setSpiral` | Sai `cos`/`sin` por amostra e por pixel; imagem idêntica (dif. máx. 0,0027 = só o dither novo). |
| Aviso quando o arquivo perde efeito | `FilmView.feedGovernor` | Toast único; `Log.i("FilmGov")` por troca de nível e no fim. |
| Teto 1080p@30 em GPU de entrada | `MainFilm.filmVideoBlockReason`, `DeviceProfile.modestGpu` | Em vez de gravar a 8 fps, avisa. |

## Itens do MELHORIAS_LUT_CINEMA.md

| # | Item | Estado |
|---|---|---|
| 1 | LUT em half-float | **Feito.** `Lut.half` (a partir do float do .cube) sobe como RGBA16F em ES3, com checagem de erro e volta para 8 bits. Conversão testada contra `numpy.float16` (5.008 valores, 0 diferenças). Luts do Meu LUT seguem 8 bits (o compilador já quantiza). |
| 2 | FORÇA perceptual | **Feito, com correção do MD.** Misturar em OKLab linear **não** melhora (erro de croma 0,1006 vs 0,1020 RGB). Interpolar L e a/b com a **magnitude** do croma separada reduz o erro de saturação de ~5% para ~1% a 30-70%. Só roda com FORÇA < 100%. |
| 3 | Preview/gravação em 33 | Já garantido por `startRecording` (bloqueia com `pendingRecipe`). Sem mudança. |
| 4 | Mesmos taps preview/encoder | Mantido (`fullPreview` = mesmo programa). Só o visor LITE difere, e só sob pressão. |
| 5 | Joelho por LUT | **Parcial.** `uKnee` virou uniform; LUT importada usa 0,80 (antes 0,70). Valor escolhido sem teste em aparelho: ajuste `IMPORTED_KNEE`. |
| 6 | Contrato de espaço de cor | **Feito.** `.cube` com `# kitsu:space=linear` linearizam antes e voltam depois (`uLutLinear`). Padrão = display. |
| 7/11 | **ApplyRecipe** (sombras/meios/realces, saturação do look, detalhe, pele) | **Feito.** Shader, `ApplyRecipe.kt`, persistência por LUT, chip **Aplicação** no painel. "Salvar predefinição" assa uma tabela 33³ nova (bake validado contra o shader: erro médio 0,0004, p99 0,0017 < 1 LSB). |
| 8 | Grão por resolução | **Feito** (`uGrainRes`, célula 1,0-2,2 px). O visor usa a densidade de 1080p até gravar. |
| 9 | Dither | **Feito.** Triangular ±1 LSB, mais forte em baixa saturação. |
| 10 | Ritmo/obturador, vinheta, halation lateral, gate weave, preview fixo | **Não feito.** Dependem de teste visual no aparelho. |

## Rust

`native/foxycore/src/lut_map.rs` (`NativeCore.lutMap`): aplica a LUT a blocos de pixels (miniaturas do seletor, monitor), multi-thread, **bit a bit igual** ao Kotlin (100 mil pixels, incluindo bordas, comparados com a saída real de `LutSampler`). `LutSampler.map` usa Rust acima de 16 mil pixels e cai para Kotlin sem a `.so`.
**O look ao vivo no visor continua na GPU de propósito**: passar o quadro para a CPU só para aplicar a LUT custaria mais que o shader inteiro. Rust ajuda nos trabalhos de CPU, não aqui.

## Como validar (não rodei no aparelho)

1. `cargo ndk --platform 29 -t arm64-v8a -o ../../app/src/main/jniLibs build --release --locked`, depois o APK.
2. Grave 30 s com um estoque com LUT em 1080p@30 e depois `adb logcat -s FilmGov`. O que esperar: poucas trocas de nível, `nivel 1` ou `2` estável. Se aparecer `ARQUIVO lod=...`, o filme escolhido ainda é pesado demais para o aparelho.
3. Compare o arquivo com o visor: nos níveis 0-2 cor e LUT são iguais.

## Limites (honestidade)

- **Nada foi compilado com o SDK Android nem rodou em aparelho.** Kotlin: o compilador só acusa classes `android.*` ausentes (mesmos erros do projeto original). Shader: compilado e renderizado em Mesa llvmpipe com GLSL 1.20 adaptado; os tempos de llvmpipe são só **proporções**, não ms da Mali.
- Os limiares do governador (85%/55% do período, 6 quadros, 520 kpx) são razoáveis, não calibrados no C65. O log `FilmGov` serve para calibrá-los.
- Ganho só do shader (sem LITE/governador) foi pequeno (~5-15% no llvmpipe): a correção real é estrutural.
- Testes reproduzíveis em `tools/filmperf/` (harness Python+EGL, governador, bake, half-float, Rust).
