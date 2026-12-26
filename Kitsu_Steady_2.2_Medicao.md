# Kitsu Steady 2.2 • medir onde o tempo vai (GPU, visor e encoder)

O objetivo é saber qual etapa limita o POCO C65 antes de otimizar qualquer coisa. Esta rodada só mede. Nada no caminho de vídeo mudou além dos marcadores de tempo.

## 1. O que o app passa a medir

Cada etapa guarda as últimas 128 durações (cerca de 4 s a 30 fps), sem alocação por quadro, e mostra p50, p95, p99 e máximo.

| Etapa | O que cobre | Como ler |
|---|---|---|
| `quadro` | Intervalo entre quadros processados, pelo carimbo da câmera | O que o arquivo herda. Meta: p95 até 40 ms a 30 fps |
| `cópia` | Enqueue completo: miniatura 90×160, leitura PBO e cópia do quadro | Custo do pareamento imagem + medição |
| `slot` | Só a cópia do quadro inteiro e o `glFlush` | Parte maior da `cópia` em 1080p |
| `leitura` | Cerca da GPU e mapeamento da miniatura | Alto = a GPU está atrasada |
| `apply` | Passo visual (Rust) e composição da matriz | CPU pura. Compare com o benchmark do Rust |
| `visor` | Envio dos comandos de desenho do visor | Pequeno quase sempre (só enfileira) |
| `enc` | Passada do encoder, inclusive a troca de buffer | Soma do desenho e da espera |
| `encSwap` | Só a troca de buffer do encoder | Alto = o codificador não libera entrada |
| `swap` | Troca de buffer do visor | Alto = visor ou compositor atrasado |

**Limite importante.** São tempos de relógio da CPU. Uma chamada de GL que volta rápido só colocou trabalho na fila, e o tempo real da GPU não aparece diretamente. O que revela atraso da GPU ou do encoder são as **esperas**: `swap`, `encSwap`, `leitura` e o intervalo entre quadros. O contador PBO (`misses`) completa o quadro.

No painel ao vivo, há duas linhas novas ao final: p95 de cada etapa e `quadro p50 • p95 • p99`. A cada 5 s o app também despeja tudo no logcat (etiqueta `KitsuProbe`) e, durante a gravação, em um arquivo de texto no próprio celular, sem precisar de USB. Quando o arquivo existe, o painel mostra a linha `log: Download/KitsuProbe/...`.

**Só em build de depuração.** Em release a medição fica desligada (nada é medido, logado nem gravado). Para testar com um APK de release, mude `ALWAYS_ON` para `true` em `SteadyProbe.kt`.

## 2. Como capturar

1. Instale o APK 2.2. Confirme `Steady 2.2` no painel ao vivo.
2. Esfrie o aparelho e feche outros apps. Anote a temperatura inicial.
3. Abra a câmera e grave 60 s com um percurso fixo (por exemplo ida e volta pelo corredor). Para cada variante, repita o mesmo percurso. O arquivo `kitsu_probe_AAAAMMDD_HHMMSS.txt` aparece em **Download/KitsuProbe** (app Arquivos ou Downloads) assim que a gravação começa e cresce a cada 5 s, então dá para abri-lo durante a gravação. Cada gravação gera um arquivo novo: ele traz uma linha `# inicio` (resolução do encoder, modo, temperatura da bateria e estado térmico), um despejo a cada 5 s, um despejo final e uma linha `# fim`. Ao parar, aparece um aviso na tela com o local do arquivo. Fora da gravação nada é salvo no arquivo (o logcat continua).
4. Passe o arquivo para o computador (cabo, Drive, mensageiro) e rode `python tools/steady/analisar_probe.py kitsu_probe_....txt`. Para comparar duas rodadas, passe os dois arquivos.

O adb continua valendo como alternativa: `adb logcat -c` e `adb logcat -s KitsuProbe > rodada_A.txt`. O formato é o mesmo.

### Rastreamento do sistema (opcional, mostra o encadeamento no tempo)

Com a interface do Perfetto (ui.perfetto.dev), em *Record new trace*, escolha o aparelho e ative CPU (escalonamento e frequência) e *Android apps & svcs*. Em *Atrace apps*, adicione `io.github.feliperosa35_create.kitsu`. Os marcadores `steady.copy`, `steady.read`, `steady.apply`, `steady.visor`, `steady.enc`, `steady.encswap` e `steady.swap` aparecem na thread `film-gl`. Frequência da GPU só aparece se o fabricante expuser esse contador.

## 3. Quais rodadas fazer

Mantenha lente, codec, bitrate, luz e percurso. Altere uma coisa por vez.

| Rodada | Pergunta |
|---|---|
| A. 1080p30, Steady Cinema | Linha de base |
| B. 720p30, Steady Cinema | Quanto o custo cai com menos pixels no encoder e na cópia |
| C. 1080p30, Steady desligado (o log traz só `visor`, `enc`, `encSwap` e `swap`; não há `quadro`, `cópia`, `leitura` nem `apply`) | Quanto do tempo é do Steady e quanto é do pipeline de gravação |
| D. 1080p30, Cinema, visor menor (em `Steady.kt`, troque o primeiro valor de `budgets` por `432*768`) | O visor limita a cadência? |
| E. A com bitrate do encoder reduzido | O encoder limita a cadência? |

Registre também o fps do Sensor e do Encoder no painel. Se `Sensor` já estiver abaixo de 30, a limitação é da câmera (exposição automática em pouca luz) e não do app.

## 4. Como decidir

Limiares de partida, não regras:

| Medida | Leitura | Próximo passo |
|---|---|---|
| `encSwap` p95 > 8 ms | O codificador não libera entrada | Reduzir bitrate ou resolução. Isso não é problema de GPU |
| `swap` p95 > 8 ms | Visor ou compositor atrasados | Descer o degrau do visor. Verificar a taxa de 90 Hz da tela |
| `cópia` p95 > 5 ms, com `slot` dominante | A cópia em resolução cheia pesa | Reduzir a cópia fora da gravação (item 3 da lista de melhorias) |
| `leitura` p95 > 2 ms ou `misses` crescendo | A GPU está atrasada de modo geral | Medir qual passada é a maior (rodadas B e C) |
| `apply` p95 > 6 ms | CPU do passo visual | Conferir se a `.so` foi recompilada |
| Tudo baixo, `quadro` alto | Cadência vem da câmera | Olhar o fps do Sensor |

Se a rodada C (sem Steady) já tiver `enc` e `encSwap` altos, o gargalo é a gravação em si e o Steady não é o responsável.

## 5. Limites

- Não há medição de GPU real. As esperas indicam atraso, mas não separam qual passada o causa. Para isso, compare as rodadas A, B e C.
- A janela de 128 amostras mostra o comportamento recente, não a média da gravação. O script agrega todos os despejos (mediana dos p95, pior p99).
- Um instantâneo térmico ruim contamina a rodada. Repita, alternando a ordem das variantes.
- O código de medição não foi compilado com o SDK Android. Foi validado em harness isolado (anéis, percentis, balanceamento dos marcadores) e checado pelo compilador Kotlin sem erro novo além das classes `android.*` ausentes.
