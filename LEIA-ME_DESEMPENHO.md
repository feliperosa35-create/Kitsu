# Correções de desempenho (POCO C65)
1. GrainView: grão pré-desenhado em bitmap (antes: 400 círculos com blend OVERLAY redesenhados a cada quadro da câmera).
2. OrbitRingView: anel desenhado uma vez; rotação feita pela GPU (antes: invalidate() a 60 fps com tracejado).
3. Histograma/zebra/peaking: cálculo por pixel em segundo plano e a cada 300 ms (antes: thread principal, 200 ms); peaking em 216x384.
4. Filigranas e camada Nouveau sem "overlapping rendering" (evita camada offscreen por causa do alpha).
5. Anel do disparador parado (animação desativada).
6. Analógico: prévia do shader com 4 amostras (eram 8); gravação segue em 5.
7. Analógico em foto: prévia do filme limitada a 20 quadros/s.
8. Grão extra do visor (GrainView) desativado no layout.
9. Layout novo (Compose→XML): colunas laterais ISO/S/EV/WB e lentes, 2 fileiras no topo, modos acima do disparador.
9. Novo layout (XML): colunas laterais ISO/S/EV/WB e lentes, 2 fileiras no topo, modos acima do disparador.
10. Estética FoxyDream: paleta (musgo #8BB887, menta #6EE0B0, íris #B9B2DE, creme #EFE7D6, âmbar #DF9E54), vinheta de lente estática, degradês de borda, retículo musgo+íris. Sem animações, sem grade sintética, sem grão (desempenho).

# v5.2 — núcleo em Rust + R8
- **R8 no release** (`isMinifyEnabled`/`isShrinkResources`) com `proguard-rules.pro`. Gere com `./gradlew assembleRelease`.
- **Rust (`native/foxycore`)**: os dois laços pesados do filtro de ruído da selfie (bilateral de luminância e de crominância) agora rodam em Rust,
  com divisão dinâmica de linhas entre as threads. Resultado idêntico ao Kotlin (testes comparam bit a bit). `NativeCore.kt` faz a ponte;
  se a `.so` não estiver no APK, o app usa o laço antigo em Kotlin, sem erro.
  - Pré-requisitos: `rustup target add aarch64-linux-android`, `cargo install cargo-ndk`, NDK instalado (`ANDROID_NDK_HOME`).
  - Build: `./gradlew assembleRelease -Prust`
  - Testes no PC: `cd native/foxycore && cargo test --release` (benchmark: `-- --ignored --nocapture`)
- `parallel()` do Kotlin: faixas de 8 linhas por demanda (antes: 4 fatias fixas; o núcleo lento do G85 segurava tudo).
- Conversão YUV→NV21: lê a linha de croma de uma vez (antes: 2 `get()` por pixel).
- `.cube`: leitor sem Regex.

# v5.3 — selfie: menos espera
- **Obturador liberado assim que os quadros chegam**; filtro, grão e JPEG rodam em fila própria (`procExec`), até 2 fotos pendentes.
  As opções (força, textura, grão, filme, espelho) são copiadas no disparo, então mexer na tela depois não altera a foto em andamento.
- **Grão no mesmo passe** que reconstrói o RGB (antes: mais uma leitura+escrita da imagem inteira).
- **Espelho da selfie vai no EXIF gravado junto com o resto** (antes: um 2º arquivo temporário reescrito inteiro em `mirrorJpeg`). Com filme analógico segue a ordem antiga.
- **Medição**: `adb logcat -s FoxyCam:D` imprime, por selfie, os ms de decodificar, filtro+grão, JPEG e EXIF.

# v5.4 — filtro de ruído na GPU + empilhamento em Rust
- **`DenoiseGl.kt`**: o filtro de ruído da selfie (bilateral de luminância e de crominância, textura e grão) roda em shaders GLSL ES 1.00,
  em 5 passes sobre texturas RGBA8, no mesmo contexto EGL fora da tela do modo Analógico. Usado no modo de força fixa; a força **automática** mede o ruído na CPU e continua na CPU.
- **Segurança**: qualquer erro de shader/GL/memória cai para a CPU (Rust ou Kotlin). Nas 3 primeiras selfies o resultado da GPU é comparado,
  em 2 recortes de 96x96, com o filtro da CPU; se a diferença média passar do limite, a GPU é desligada até fechar o app (log: `adb logcat -s FoxyCam:D`).
- Imagens acima de 20 MP não usam a GPU (memória).
- **Empilhamento (6 quadros)** em Rust: `merge_strip` (multi-thread), com teste contra a porta literal do laço do Kotlin.
- O log por selfie agora diz `rust=… gpu=…`.

# v5.8 — perfis de aparelho e modo seguro (`DeviceProfile.kt`)
Detecta RAM total, núcleos e `isLowRamDevice` na abertura. O foco é FULL (≈4 GB ou mais): nada mudou para ele.
| Perfil | Critério | Análise (hist/zebra/peaking) | Amostras do filme (prévia/grav.) | Empilhar selfie | Máx. pixels GPU/filme |
|---|---|---|---|---|---|
| FULL  | RAM ≥ 3,4 GB e > 4 núcleos | 300 ms, 216x384 | 4 / 5 | sim | 20 / 20,5 MP |
| LITE  | RAM 2,2–3,4 GB, ou ≤ 4 núcleos | 400 ms, 216x384 | 3 / 4 | sim | 12 MP |
| BASIC | RAM < 2,2 GB ou aparelho "low RAM" (Go) | 600 ms, 67% do tamanho | 2 / 3 | não | 8 MP |
- **Câmera LEGACY**: desliga empilhamento (manual e RAW já eram desligados) e avisa uma vez.
- **Modo seguro**: 2 aberturas seguidas que fecham antes do preview funcionar → 3 aberturas sem Analógico e sem filme no vídeo (perfil BASIC).
- **Permissões**: só a CÂMERA é obrigatória. Sem microfone o vídeo é gravado sem áudio (antes o app não abria).
- **Sem câmera / erro ao abrir**: mensagem em vez de fechar o app.
- Linha "Perfil: …" no painel de informações da câmera mostra o perfil detectado (útil para os testadores).

# v5.9 — modo ajuda ("?")
- Botão `btnHelp` (canto superior direito, abaixo do botão de ajustes; ajuste `layout_marginTop/End` em `activity_main.xml` se quiser mover).
- Ligado (ícone dourado), tocar num botão mostra o título + resumo dele no cartão central (`tvHelp`) em vez de executar a ação. Toque no "?" de novo para sair.
- Textos em `HelpMode.kt` (`HelpTexts`): uma linha por botão. Para um botão novo, adicione `e("Título", "Texto", R.id.seuBotao)`.
- Ficam de fora de propósito, e continuam funcionando normalmente: modos (Vídeo/Foto/Analógico/Pro), abas do painel, categorias do Analógico, deck Luz/Lente/Guias/Filme.
- Os cartões do Analógico (câmeras, lentes, filmes...) mostram o texto da categoria aberta (`FilmPanel.categoryHelp()`).
- Enquanto o modo ajuda está ligado, arrastar sobre um botão (sliders, rolagem de listas) não faz nada: desligue o "?" para usar.

# v5.10 — abertura sempre no automático
- A abertura do app (partida a frio) usa só os padrões do código: modo Foto, câmera traseira, 1080p/30, HDR desligado, ISO/obturador/foco automáticos, balanço de branco Auto, histograma/zebra/peaking desligados.
- Mudou nesta versão: "Painel ao vivo" agora começa DESLIGADO (antes ligado) e "Força automática" do filtro da selfie começa LIGADA (antes desligada).
- Os ajustes só são guardados durante a sessão (rotação, troca de idioma, volta do segundo plano). Fechar o app e abrir de novo volta ao automático.

# v5.11 — redução de ruído e nitidez em "Padrão do driver"
- Redução de ruído e Nitidez agora começam em "Padrão do driver" (automático), não mais em "Desligado/Desligada".
- Traseira: o app não define nada e o driver decide. Selfie: continua usando o filtro por força do slider (como se fosse "Desligado"), para não perder a limpeza de ruído.
- O modo Sol continua definindo explicitamente "Desligado" (comportamento anterior).

# v5.12 — seletor FOTO | VÍDEO do Analógico
- O texto pequeno "● FOTO/● VÍDEO" virou um seletor em duas metades (`analogKind` + `analogKindFoto` + `analogKindVideo`), 42 dp de altura, no começo da linha da força do filme.
- A metade escolhida fica preenchida: dourado = foto, vermelho = vídeo. Tocar na metade escolhida não faz nada; tocar na outra troca (usa o mesmo `toggleAnalogKind()` de antes).
- Estilo em `FilmUi.updateKindLabel()`; fundos em `kind_bg.xml`, `kind_sel_photo.xml`, `kind_sel_video.xml`.

# v5.13 — novo ícone (raposa kitsune com lente)
- Ícone adaptativo: `drawable-nodpi/ic_launcher_foreground.png` (864 px) sobre a cor `ic_launcher_background` (#243026). O desenho cabe na área visível de 72 dp das máscaras do Android.
- Splash (Android 12+): `drawable-nodpi/ic_logo.png` (768 px), mesma composição, fundo igual ao da splash.
- PNGs legados em `mipmap-*` regenerados (o app usa o adaptativo, pois o minSdk é 29).
- `play_store/play_icon_512.png`: ícone de 512 x 512 (sem transparência) para o Play Console. `play_store/logo_master_2048.png`: arte limpa em 2048 px com fundo liso.
- Os ícones antigos ficaram em `docs/icones_antigos/`.
- PNGs em `drawable-nodpi` para o Android não ampliar a imagem pela densidade da tela (evita gastar memória na splash e no launcher).
