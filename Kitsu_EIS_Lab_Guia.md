# Kitsu EIS Lab

Este APK de teste pode ficar ao lado do Kitsu Selfie 3.0. O pacote independente `io.github.feliperosa35_create.kitsu.eislab` começa com preferências próprias. A base desta versão foi o projeto Selfie 3.0, com LUT Live 2.1 e Steady 2.2.

## O que mudou

Na base, a leitura de capacidades exibia os modos EIS, mas a função `applyParams` enviava `CONTROL_VIDEO_STABILIZATION_MODE_OFF` em todos os pedidos. O interruptor existente controlava o OIS. Agora a escolha de estabilização em vídeo é independente do OIS nas fotos.

Abra **Vídeo → Guias (ícone de grade) → Estabilização** com um toque curto. O botão também está na seção Vídeo do painel de configurações. O toque longo na grade continua abrindo o Kitsu Steady. A seleção fica salva. O Kitsu consulta as capacidades novamente a cada abertura de câmera e monta a lista de tentativas para a nova sessão.

| Seleção | Funcionamento |
|---|---|
| Automático, padrão | Prefere EIS convencional na gravação direta. No visor e no caminho pela GPU, prefere EIS com visor se estiver disponível. Considera o outro modo eletrônico e depois o OIS. |
| Auto + Natural | Segue a escolha automática. Em uma lente que não anuncia nenhum modo nativo utilizável, seleciona Kitsu Steady Natural quando o processamento é compatível. Pode haver recorte e custo de GPU. |
| Somente EIS | Solicita EIS convencional com OIS desligado. Útil para comparar gravações. |
| EIS com visor | Solicita estabilização também no visor quando o sistema oferece essa função. A câmera pode gerenciar o OIS por conta própria. |
| Somente OIS | Solicita a estabilização óptica e desliga a eletrônica. |
| Desligada | Desliga a estabilização nativa controlável e desativa a seleção manual do Steady. |

As opções manuais aparecem conforme as chaves oferecidas por aquela câmera. Se a lente mudar e a preferência manual deixar de estar disponível, o painel avisa e o pedido fica desligado. Volte a Automático para adaptar a seleção à nova lente.

Escolher uma opção do seletor de estabilização limpa o Steady manual para isolar o teste. Se você ligar o Steady depois, o Kitsu suspende o EIS para evitar dois recortes digitais. Em Automático ou Somente OIS, o OIS ainda pode acompanhar o Steady. K-Log somente RAW exclui a estabilização digital nativa. O Steady depende de SDR, da biblioteca nativa e do modo de segurança do aparelho.

## Teste de campo no Galaxy A24

A Samsung descreve OIS e VDIS no A24. O acesso de aplicativos de terceiros depende das funções oferecidas pela interface pública Camera2 em cada lente e sessão. A estabilização da câmera Samsung pode ter comportamento diferente.

1. Use a traseira principal em 1×, SDR, 16:9, 1920 × 1080 e 30 fps. Desative os looks, o K-Log e o Steady manual. Se possível, teste à luz do dia.
2. Abra Guias e ligue **Painel**. Primeiro selecione **Desligada**. Grave cerca de dez segundos, comece parado, caminhe devagar por alguns passos e termine parado.
3. Repita com **Automático**. Se aparecerem, teste também **Somente EIS** e **Somente OIS**. Observe o resultado após três a cinco segundos e compare os arquivos salvos no mesmo tamanho. Use uma quina ou poste como referência.
4. No fim de cada tomada, reabra **Guias → Estabilização → Salvar último REC**. Um TXT será salvo em **Download/Kitsu**. Exporte antes de fazer a próxima tomada ou fechar o app. O resumo do último REC fica em memória.
5. Repita o automático com o LUT ativado. Confira se o caminho informado passou de **direto** para **GPU**. Se o pedido EIS passou a retornar OFF, teste o EIS com visor se estiver disponível. Como alternativa, compare Somente OIS com Steady Natural.

## Leitura do painel

| Indicação | Significado |
|---|---|
| Pedido EIS | O Kitsu solicitou a correção eletrônica. |
| EIS ON | A câmera reportou EIS convencional ativo. |
| EIS visor | A câmera reportou o modo de estabilização que inclui o visor. |
| OIS ON | A câmera reportou o mecanismo óptico ativo. |
| OFF | O resultado recebido indica que aquela função está desligada. Nos primeiros quadros ainda pode haver inicialização. |
| ? | O sistema omitiu o dado ou retornou um valor desconhecido. |
| Pedido EIS → OIS | A primeira tentativa não foi aceita ou o EIS permaneceu desligado e o Kitsu passou a solicitar o OIS. |

O relatório traz modelo, versão do Android, identificação da câmera, tamanho, FPS solicitados, codec, caminho de vídeo, tentativas e contagens dos estados informados pela câmera. Ele não contém imagens, áudio ou o próprio vídeo. O relatório é local, sem envio automático. Os números incluem os primeiros quadros e representam respostas da câmera. A eficiência física da estabilização precisa ser avaliada no clipe.

## Decisões técnicas

- O Kitsu consulta os modos EIS e OIS, as chaves de pedido e os parâmetros de sessão. Usa o modelo de pedido de gravação durante REC, exceto no caminho RAW dedicado. Quando há suporte, propõe a estabilização na abertura da sessão. Se os parâmetros opcionais forem recusados na configuração, tenta abrir sem eles.
- A resposta é lida em `TotalCaptureResult`. Visor e gravação são avaliados separadamente. O EIS convencional pode aparecer como OFF no visor e funcionar no arquivo gravado.
- No automático, o Kitsu espera pelo menos 1,5 segundo e 12 respostas EIS OFF consecutivas na gravação antes de tentar o próximo modo disponível. Após uma confirmação estável de três resultados, evita novas trocas automáticas nessa tentativa. Dados ausentes não contam como OFF. Essa janela de tempo é uma decisão do projeto.
- Uma mudança de modo pode alterar o enquadramento ou provocar uma breve transição em alguns drivers. Para uma tomada importante, teste antes e fixe o modo que funcionou. A opção Auto + Natural não troca o pipeline para software no meio de uma gravação recusada.
- O Android documenta condições específicas para estabilização em saídas diretas MediaCodec e MediaRecorder de até 1080p e 30 fps. Ao aplicar LUT pelo OpenGL, a câmera entrega quadros a uma superfície intermediária, com suporte dependente do dispositivo. É por isso que o teste compara os dois caminhos.

## Verificação e compilação

A seleção foi testada em 384 combinações sintéticas de capacidades, preferências e rotas. Os ensaios também verificam inicialização lenta, resultados ausentes, contadores e recuo sem repetição infinita. Não houve teste físico no A24 ou POCO C65.

Com JDK 21 e SDK Android 36, na pasta FoxyCam, use o Gradle para incluir as bibliotecas Rust pré-compiladas do projeto. Os testes da política também podem ser executados em um computador com Kotlin no PATH.

```powershell
.\gradlew.bat -PeisLab=true -Prust=false :app:assembleDebug
kotlinc app/src/main/java/com/example/procam/StabilizationPolicy.kt tools/StabilizationCheck.kt -include-runtime -d eis-test.jar
java -jar eis-test.jar
```

## Referências

- [Android Camera2 · resultados de estabilização de vídeo](https://developer.android.com/reference/android/hardware/camera2/CaptureResult#CONTROL_VIDEO_STABILIZATION_MODE)
- [Android Camera2 · estabilização com visor](https://developer.android.com/reference/android/hardware/camera2/CameraMetadata#CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION)
- [Samsung · relatório da divisão DX, Galaxy A24, página 340](https://images.samsung.com/is/content/samsung/assets/global/ir/docs/2025_4Q_Interim_Report.pdf#page=340)
