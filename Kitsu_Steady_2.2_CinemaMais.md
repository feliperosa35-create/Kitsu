# Kitsu Steady 2.2 • Cinema+ (lookahead na gravação)

## Resposta curta

Viável, e menor do que eu esperava. Os logs do C65 mostram folga: o fps ficou em 30, sem leituras atrasadas, e a thread de vídeo usa algo entre 8 e 21 ms dos 33 ms. O lookahead não acrescenta passada de GPU, porque os quadros já são copiados para texturas de anel. O custo é memória e atraso no arquivo.

**Cinema+ é um modo novo** (quinto item do seletor). Os outros modos não mudaram.

## Como funciona

O visor continua sem atraso e usa o filtro de hoje. Só o gravador espera F = 2 quadros (67 ms). Com isso, quando um quadro u é desenhado no arquivo, já se conhece a posição suavizada da câmera em u + F, e a correção é:

    C(u) = E(u + F) − movimento medido entre u e u + F

Isso cancela F quadros do atraso do filtro. Em panorâmica rápida, a posição suavizada acompanha a câmera real e a fórmula empurraria a imagem para a frente. Por isso a correção é misturada de volta à correção causal conforme a janela contém panorâmica. A fórmula e a mistura estão em `native/foxycore/src/steady.rs` (`look_correction`).

## Evidência

Usei o movimento real do seu vídeo sem estabilização (24 s, 712 quadros, com viradas de até ~3 larguras por segundo) como entrada do filtro verdadeiro em Rust. Está em `native/foxycore/testdata/mao_andando.csv`, e o teste `look_on_real_walk_keeps_jitter_low_and_crop_small` repete a medição e falha se o resultado piorar.

| Eixo | Aceleração residual (menor = mais suave) | Tempo acima da margem de recorte |
|---|---|---|
| | Cinema → Cinema+ | Cinema → Cinema+ |
| Horizontal | 0,58 → 0,58 | 6,1% → 4,6% |
| Vertical | 0,28 → **0,16** (−43%) | 5,1% → **0,0%** |
| Rotação | 0,15 → 0,15 | 3,0% → **0,0%** |

Resumo: a vertical fica 43% mais suave e para de gastar recorte; horizontal e rotação ficam iguais com menos recorte.

**Por que F = 2.** Com a salvaguarda escolhida, F = 2 já entrega o ganho inteiro. F = 1 deixa a vertical em 1,4% acima da margem. De F = 5 em diante a rotação piora (1,8%, 2,8% e 4,5% em F = 5, 6 e 8). Isso evita pagar memória e atraso à toa.

**O que não funcionou** (vale registrar para não repetir):
- Deslocar a saída sem salvaguarda: a horizontal ficou em 0,98 (praticamente sem estabilização), porque as viradas rápidas saturam o filtro.
- Salvaguarda que incluía o reforço de borda: a vertical foi para 0,38 e a rotação para 0,35, piores que o filtro causal. O reforço de borda dispara em oscilação grande, não em panorâmica.
- Só subir o limiar de panorâmica, sem lookahead: a vertical melhora, mas o tempo acima da margem sobe para 9,6% na vertical e 21,8% na horizontal.

## Custo

| Item | Valor |
|---|---|
| Memória (1080p) | 5 texturas de anel em vez de 2: ~41 MB contra ~17 MB, **+25 MB** (720p: +11 MB) |
| GPU | Sem passada nova. O gravador desenha de um quadro mais antigo do anel |
| CPU | Um segundo passo do filtro por quadro, na mesma chamada JNI (microssegundos) |
| Arquivo | Video atrasado 67 ms em tempo de parede, mas com os carimbos originais. Os **últimos 2 quadros (67 ms) não entram no fim** da gravação |

## Escopo e salvaguardas

- Só no modo Cinema+, e só no caminho simples de gravação (sem look de filme e sem K-log).
- Precisa da biblioteca nativa nova (versão 3). Sem ela, o Cinema+ grava como Cinema, e a tela avisa.
- Um quadro sem medição (leitura atrasada) reinicia o histórico: 2 quadros deixam de entrar no arquivo naquele ponto. Nos seus logs isso não aconteceu (0 leituras atrasadas).
- Trocar para o caminho de leitura síncrona durante a gravação também perde 2 quadros naquele instante.

## Verificações feitas

- Rust: 33 testes passando e biblioteca sem avisos. Dois cobrem o lookahead com dados reais, um prova que o refator do filtro é idêntico bit a bit ao original (2.000 quadros, 4 modos).
- JNI: chamada de ponta a ponta com a biblioteca real numa JVM (versão 3, retornos 1, 1, 2…, estado do visor idêntico ao de `steadyStep`, entradas inválidas rejeitadas).
- Anel de texturas: invariantes validadas para antecipações de 1 a 4 quadros.
- Kotlin: o compilador não acusa erro novo além das classes `android.*` ausentes. **Não foi compilado com o SDK Android nem rodou no aparelho.**

## Como testar

1. Recompile a `.so` (`cargo ndk --platform 29 -t arm64-v8a -o ../../app/src/main/jniLibs build --release --locked`) e o APK de depuração.
2. No seletor do Steady, escolha **Cinema+**. A linha `# inicio` do log traz `look=2` quando o modo está ativo.
3. Grave o mesmo percurso em Cinema e em Cinema+. Confira: sincronia do áudio no início e no fim, duração do arquivo (~0,07 s menor) e se o app segue estável (a memória extra é a principal incógnita no aparelho de 4 GB).
4. Se algo falhar, escolha Cinema: é o caminho de antes.

## Limites da evidência

Os números vêm de **um** trecho de movimento real (uma pessoa, 24 s) medido por fluxo óptico num vídeo recomprimido. Mostram o comportamento do filtro nesse movimento, não a percepção de qualidade. O teste de verdade é o A/B no aparelho. Para medir antes e depois **na mesma tomada**, o próximo passo seria gravar no log o movimento original e a correção de cada quadro.
