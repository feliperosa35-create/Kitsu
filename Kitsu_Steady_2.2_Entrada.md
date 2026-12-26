# Kitsu Steady 2.2 • verificação da 2.1 e ajustes para aparelhos de entrada

Base: `Kitsu_Steady_2_1_Projeto_corrigido_v2_1.zip`. Referência de hardware: POCO C65 (Helio G85, Mali-G52 MC2, 4 GB, sem giroscópio).
Esta nota resume o que foi verificado no código, o que mudou e o que ainda precisa de medição no aparelho. Não houve teste físico. Os números de CPU vêm de um PC e servem para comparar versões entre si, não para prever milissegundos no C65.

## 1. O timestamp

**Zip anterior (v3).** O visor entregava ao encoder o carimbo bruto da câmera (`setPresentationTime(es, ptsNs)` com `ptsNs = st.timestamp`). Esse carimbo pode estar em relógio MONOTONIC, enquanto o áudio usa BOOTTIME. A diferença vira um buraco enorme no MP4, compatível com as durações de 19 h e 59 h relatadas.

**Zip 2.1.** Corrigido. `encoderPts()` mede o relógio uma vez por gravação e converte tudo para BOOTTIME. O resultado é estritamente crescente e `resetEncoderClock()` roda ao anexar o encoder. O rastreador continua usando o tempo original da câmera. Cada posição do pipe guarda textura, matriz e timestamp da mesma captura, e `drawFrame` descarta timestamps repetidos.

Nada a alterar aqui. Os sensores também estão coerentes: `SensorEvent.timestamp` usa a mesma base de `elapsedRealtimeNanos()` (documentação do Android).

## 2. Conferência dos dois documentos de análise

| Afirmação | Veredito | Motivo |
|---|---|---|
| `check(++late<6)` derruba o Steady na sessão inteira | **Parcialmente incorreta** | `renderBuffered` roda dentro do `try` de `drawFrame`. O erro vai para `disablePipe`, que volta à leitura síncrona. O Steady continua. O que existe de fato: o PBO fica desligado até o fim da sessão, e `apply` grava `failed=true` com um único erro (isso encerra o Steady). Ambos foram tratados (seção 3). |
| Visor deveria desenhar direto da textura OES | **Incorreta e regressiva** | A correção calculada é do quadro N−1 e a OES já guarda o N. Aplicar uma à outra reproduz o defeito da tabela J da v2.1 (oscilação 4 a 5 vezes pior). A cópia em resolução cheia é o preço do pareamento. |
| Relógio dos sensores pode estar deslocado | **Incorreta** | Mesma base de `elapsedRealtimeNanos()`. Nada mudou. `FASTEST` não foi adotado, pois só acorda o app mais vezes. |
| Horizonte por gravidade sem giroscópio | **Não implementado** | A aceleração da caminhada contamina a gravidade, e o filtro de rotação já dissipa o erro (não acumula deriva). O próprio documento de prioridades adia esse item. |
| C65 4 GB cai no perfil FULL | **Correta, mas é decisão global** | O corte é 3400 MB e o aparelho informa ~3,7 GB. Mudar o corte altera selfie, filme e análise do app inteiro, então não foi mexido. |
| Escada de degradação | **Parcial** | Implementado o degrau do visor. Desligar o look e baixar para 720p dependem de decisão de interface e não foram feitos. |
| Trava de 30 fps com Steady | **Não implementada** | Decisão de produto. O C65 só grava 30 fps. |
| Guarda `w<90 \|\| h<160` | Correta, rara | Só ocorre em janelas muito pequenas. Não alterada. |
| Reuso de pontos e parada antecipada do RANSAC | **Não feito** | O RANSAC custa 4 µs de 1165 µs (0,3%). O custo estava na detecção de cantos (57%), tratada abaixo. |
| Zoom menos perceptível | **Sem evidência para mudar** | Nos cenários de tremor e caminhada simulados o zoom praticamente não varia: só cresce quando o desvio passa de ~0,045 do quadro no Cinema. |
| Amortecimento por eixo | **Feito só no vertical** | Seção 3. Sem dados de rotação em bancada, `kθ` e `kx` ficaram em 1,0. |

## 3. O que mudou

### Rastreador em Rust (`native/foxycore/src/steady.rs`)

A interface JNI e a versão (2) não mudaram. O Kotlin novo funciona com a `.so` antiga, mas só ganha estas melhorias depois de recompilar.

| Mudança | Efeito medido |
|---|---|
| Detector FAST com janela única de 7 linhas e deslocamentos constantes | Resultado **idêntico** ao anterior em 51.744 posições testadas |
| Lucas-Kanade amostrando uma grade 9×9 / 7×7 com pesos compartilhados | Trilhas ~6× mais rápidas. Em 5.069 trilhas: diferença média 4,4×10⁻⁶ px, uma única acima de 0,002 px, nenhuma troca entre aceita e rejeitada |
| Varredura de cantos em 2 passadas (passo 2 primeiro, célula completa só se nada for achado) | Mesma taxa de detecção. Erro médio 0,004 px nos dois métodos, 120/120 estimativas válidas inclusive com 25% de contraste |
| Banda do eixo vertical ×0,85 (`AXIS_GAIN`) | Aceleração residual vertical −25% no teste Rust (0,090 contra 0,120 no X). Na simulação, −24% na caminhada, uso do recorte igual (34%), pico em panorâmica 57% → 60% |

Tempo de `estimate` no PC (por quadro):

| Cena | v2.1 | 2.2 |
|---|---:|---:|
| Sintética (senoides) | 1,09 ms | 0,24 ms |
| Blocos de ruído (só varredura nova × completa) | – | 0,69 → 0,27 ms |
| Contraste 25% (idem) | – | 0,45 → 0,18 ms |

Isso roda na thread de GL, então cada milissegundo poupado reduz a espera do quadro. No ARM a proporção deve ser parecida, mas o valor absoluto só se conhece medindo.

### Kotlin

- **Visor adaptativo** (`SteadyGl`, `FilmGl.sizeDisplay`). Três degraus: 540×960, 432×768 e 360×640 pixels. Começa no tamanho pleno em qualquer aparelho. Desce quando o Steady processa menos de 88% do que a câmera entrega por 3 janelas de 0,6 s (1,8 s). Sobe de volta após 9 janelas seguidas acima de 97% (5,4 s). Só reage se a câmera entrega ao menos 24 fps, para não punir o visor por pouca luz. Nunca altera câmera nem encoder. Simulado em harness separado nos casos: normal, sobrecarga, recuperação, pouca luz, zona morta e sobrecarga intermitente.
- **Falha passageira não encerra o Steady.** Um erro no passo reinicia o rastreio com o recorte neutro. Só o terceiro erro seguido marca `failed`. Biblioteca nativa incompleta continua fatal.
- **Reentrada no PBO.** Depois do recuo para a leitura síncrona, tenta o caminho assíncrono de novo após 10 s, 20 s e 40 s (máximo 3 vezes por sessão). Troca de caminho pode custar um quadro.
- **Sensores a 25 Hz** em vez de ~50 Hz. Eles só modulam a confiança do filtro.
- Telemetria: `Steady 2.2 … • visor n/3`, para identificar a versão e o degrau durante o teste.
- **Medição por etapa** (`SteadyProbe.kt`): cópia, leitura, apply, visor, encoder, trocas de buffer e intervalo entre quadros, com p50/p95/p99 no painel e no logcat. Detalhes em `Kitsu_Steady_2.2_Medicao.md`.

## 4. O que foi verificado e como

- Rust: 26 testes passam (12 do Steady, 4 novos), a biblioteca com a ponte JNI real compila sem avisos.
- Kotlin: o compilador 2.0.21 não acusa erro de sintaxe nem de símbolo novo nos três arquivos editados em comparação com a v2.1. Os erros restantes são só as classes `android.*`, ausentes sem o SDK. **O app não foi compilado com o SDK Android.**
- Simulador do filtro: `python tools/steady/sim_filter.py`.

## 5. O que fazer no aparelho

1. Recompilar a ARM64: `cd native/foxycore && cargo ndk --platform 29 -t arm64-v8a -o ../../app/src/main/jniLibs build --release --locked`, depois `gradlew :app:assembleDebug`.
2. Comparar 2.1 e 2.2 no mesmo percurso, 1080p30, Cinema e Caminhada, sem LUT. Anotar do painel: `total ms`, fps do Sensor, do Steady e do Encoder, contador PBO e o degrau do visor.
3. Aceitar a 2.2 se o p95 do tempo por quadro cair, a cadência do arquivo não piorar e a caminhada vertical melhorar. Se o visor descer de degrau e a cadência do arquivo não melhorar, o degrau não está ajudando aquele caso.
4. Para isolar o efeito do eixo vertical, altere só `AXIS_GAIN` em `steady.rs` e recompile.

## 6. Limites

- Nenhuma medição no C65. Os ganhos de CPU são de PC.
- O eixo vertical a 0,85 foi escolhido por simulação. A rotação não foi calibrada, e no C65 ela fica sem o reforço de panorâmica, porque `spin` vale zero sem giroscópio.
- A escada pode deixar o visor mais macio mesmo quando o gargalo é o encoder. Se o degrau subir e a cadência não melhorar, o ajuste não ajuda aquele caso.
- Ainda falta o que os documentos de prioridades pedem como medição: tempo da cópia em resolução cheia, espera do encoder e comparação com o caminho síncrono.

## 7. Revisão da versão com log em arquivo

A versão `Kitsu_Steady_2_2_Projeto_logfile` já gravava o log no celular. Antes de fechá-la, foi auditada em qualidade e custo. O que saiu ou mudou:

| Item | Problema | Decisão |
|---|---|---|
| Visor já começava em 432×768 em aparelho de entrada (`DeviceProfile.entry`) | Perda certa de nitidez no visor, com ganho nunca medido. A escada reativa já cobre sobrecarga | **Removido.** Todos começam em 540×960 e só descem se a carga medida exigir. O campo `entry` foi apagado |
| Reentrada no caminho assíncrono durante a gravação | Trocar de caminho no meio do arquivo custa um quadro gravado | **Só fora da gravação** |
| Medição, logcat e arquivo ativos em qualquer build | Em release, o app gravaria arquivos na pasta Downloads do usuário e abriria uma marca de rastreamento por etapa | **Só em build de depuração** (`ALWAYS_ON` liga em release) |
| Thread de E/S criada na abertura do app | Thread ociosa para quem nunca grava log | **Criada só na primeira escrita** |
| Formatação do texto do despejo na thread de vídeo | `String.format` e data custaram ~14 ms no primeiro despejo na simulação, o bastante para perder um quadro | **Formatação e escrita na thread de E/S.** A de vídeo só copia números (52 µs no PC) |
| Arquivo sem contexto | Impossível comparar rodadas depois (resolução, modo, calor) | **Linhas `# inicio` e `# fim`** com resolução do encoder, modo, degrau do visor, temperatura da bateria, bateria e estado térmico |
| Sem aviso de onde o arquivo ficou | Quem testa andando não vê o painel o tempo todo | **Aviso na tela ao parar a gravação**: "Log salvo em Download/KitsuProbe/…" |
| Entrada órfã no Downloads se o arquivo não abre | Lixo na pasta | Entrada apagada se o fluxo de saída falhar |
| Teste Rust com variáveis sobrando | Código morto | Limpo (mesmos 12 testes, mesmos números) |

Mantido por ter evidência: varredura de cantos em duas passadas, Lucas-Kanade com pesos compartilhados, banda vertical ×0,85, tolerância a falha passageira, sensores a 25 Hz.

Cada despejo grava no arquivo o campo `dump_us`, o custo do despejo anterior na thread de vídeo. No aparelho deve ficar em dezenas de microssegundos. Se aparecer acima de 2000, o analisador avisa.

## 8. Cinema+ (lookahead)

Modo novo no seletor do Steady, com o gravador atrasado em 2 quadros para olhar o futuro. Detalhes, números e como testar em `Kitsu_Steady_2.2_CinemaMais.md`.
