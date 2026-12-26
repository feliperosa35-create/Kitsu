# Kitsu Steady 2.1 • diagnóstico e correção da cadência

Base Kitsu Steady 2.0 com LUTs e correções de clipes curtos. Versão de teste para Android. O código Rust e o filtro de segunda ordem da versão 2.0 permanecem iguais. Os documentos 1.0 e 2.0 no projeto explicam as fórmulas e decisões anteriores. Esta nota substitui as descrições antigas da leitura da GPU, do visor e da telemetria.

## Diagnóstico

No Steady 2, o fluxo de desenho lia 90 × 160 × 4 = 57.600 bytes da GPU diretamente para a memória da CPU por quadro. A leitura exigia que a GPU concluísse o trabalho precedente antes da análise em Rust. O mesmo caminho era executado no preview e ao gravar. Além disso, a troca do buffer da tela vinha antes da entrega ao codificador. Uma tela congestionada podia atrasar ambos. Não há evidência de que outro aplicativo consumia recursos. Sem rastreamento físico, permanece incerta a contribuição de cada estágio no C65.

## Caminho rápido

1. O visor tenta criar um contexto OpenGL ES 3 e conserva a opção ES 2. Em vídeo SDR com Steady ativo, sem K-Log, entrada até 4.194.304 pixels e suporte gráfico, a GPU grava a miniatura em um dos dois Pixel Buffer Objects (PBO).
2. Cada posição guarda a textura completa em coordenadas do sensor, a matriz original, o timestamp e a leitura correspondente. O próximo quadro pode entrar na GPU enquanto a CPU trata a posição anterior. O visor ganha um quadro de latência nominal, cerca de 33 ms a 30 fps. Os horários enviados ao codificador continuam os de captura.
3. O teste de prontidão usa glClientWaitSync com timeout zero. Só mapeamos um PBO sinalizado. Em atraso isolado, a imagem segue com a correção disponível por até 120 ms ou com recorte central. O contador PBO aumenta. Após seis atrasos consecutivos ou erro de compatibilidade, a sessão volta à leitura síncrona. O driver ainda pode bloquear em outras operações, incluindo envio de comandos, mapeamento e troca de superfícies.
4. No caminho PBO, a apresentação ao encoder precede a troca do visor. Ao anexar o gravador, a fila de preview é descartada. Ao desanexar, a rotina tenta entregar a última imagem pendente antes de destruir a superfície de gravação.
5. O Steady solicita ao TextureView até 518.400 pixels de exibição, inclusive em 720p. A resolução solicitada ao arquivo permanece a escolhida. O visor pode ficar mais suave. As duas texturas RGBA8 custam aproximadamente 7,0 MiB em 720p e 15,8 MiB em 1080p, além de tráfego extra na GPU. O ganho real depende do driver.

## Por que guardar a imagem junto com a medição

Reapliquei ao vídeo desligado a métrica J do relatório 2.0, que mede mudanças da velocidade aparente em miniaturas. Ao usar a matriz do quadro anterior no atual, o resultado piorou nos três trechos. Quanto menor o número, menor a oscilação. Estes valores comparam estratégias de sincronismo, não medem FPS do telefone.

| Trecho | Cinema alinhado | Cinema atrasado | Caminhada alinhada | Caminhada atrasada |
|---|---:|---:|---:|---:|
| Ida | 0,227 | 0,981 | 0,224 | 1,028 |
| Cozinha | 0,420 | 1,406 | 0,484 | 1,472 |
| Volta | 0,291 | 1,465 | 0,272 | 1,514 |

Por isso a versão 2.1 adia imagem e cálculo juntos. A comparação em tools/steady/replay.rs usa PREDICT=-1 por padrão para alinhamento, 0 para atraso de uma amostra ou valores positivos para extrapolação experimental. São modos do ensaio de bancada.

## Validação

O teste tools/steady/check_pipe.py usa Python no Windows e SwiftShader do SDK em ANDROID_HOME/emulator/lib64/gles_swiftshader. Rode python tools/steady/check_pipe.py a partir da pasta FoxyCam. Ele compila e liga sete combinações de shaders, verifica texturas 1920 × 1080 e PBOs de 90 × 160 em sequências sintéticas de 1, 2, 3 e 60 quadros, inclusive o último. Com STEADY_INPUT apontando aos dados descritos no relatório 2.0, também compara byte a byte as miniaturas nas duas posições. Passaram 75 + 65 + 48 = 188 pares. Os vídeos e dados privados de teste ficam fora dos ZIPs.

O teste reproduz as operações gráficas em software. Não executa Camera2, SurfaceTexture de um sensor real, o áudio ou o MediaRecorder no C65. A verificação do APK cobre compilação, empacotamento e assinatura. Não foi possível fazer medição física por ADB.

## Leitura no celular

Em Vídeo SDR, segure a grade para escolher Cinema ou Caminhada. Abra Guias após alguns segundos para ver o estado. Durante a gravação, deixe o Painel ao vivo ligado para observar os três indicadores após o primeiro segundo. A indicação de FPS pedido no MediaRecorder é a meta.

- Sensor mede a cadência dos resultados Camera2 pelos timestamps de captura.
- Steady mede os intervalos das amostras analisadas. PBO indica a leitura assíncrona e o número de consultas atrasadas desde a reinicialização. FBO ou tela indicam compatibilidade síncrona.
- Encoder mede as entregas bem-sucedidas ao buffer de entrada. Não confirma quantos quadros terminaram no MP4.
- Leitura e total medem tempo da CPU no envio, mapeamento e processamento da estabilização. Não incluem a latência inteira da fila, os desenhos finais ou a codificação.

A taxa estimada usa FPS = 10⁹ × número de intervalos / intervalo total em nanossegundos. Para 30 fps, há 33,3 ms por quadro. Compare 720p30 e 1080p30 sem LUT, depois com LUT. Verifique o MP4 na galeria, sincronismo do áudio e um clipe curto. Se o sensor estiver perto de 30 e o envio baixo, verifique o contador PBO e o limite de quadros do filtro. Se todos estiverem baixos, investigue a cadência do sensor e a pressão da fila de captura.

## Projeto

O ZIP Projeto inclui o app compilável, o wrapper e as bibliotecas. O ZIP Motor é um recorte de integração. Com JDK 21 e SDK Android 36, execute .\gradlew.bat :app:assembleDebug na raiz FoxyCam. O APK sai em app/build/outputs/apk/debug/app-debug.apk. O APK fornecido usa a chave debug da versão 2.0.
