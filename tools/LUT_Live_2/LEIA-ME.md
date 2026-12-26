# Coletor do Kitsu LUT Live 2 e 2.1 para Windows

O aplicativo de teste gera registros de desempenho durante a gravação de vídeo com look, inclusive com o painel oculto. O coletor lê apenas arquivos com o padrão kitsu_lut_AAAAMMDD_HHMMSS_mmm.txt. Ele procura em Download/KitsuProbe e na pasta externa própria do aplicativo. Clipes com menos de dois segundos podem ter apenas os totais. Os registros contêm informações do aparelho e da gravação, como modelo, temperatura, taxa de quadros, parâmetros do Steady e nome do codificador.

1. Extraia este ZIP em uma pasta onde possa gravar. O script usa Python 3.9 ou superior e o ADB do Android SDK. Ele reconhece o diretório padrão do Android Studio, ANDROID_HOME, ANDROID_SDK_ROOT e o PATH.
2. Conecte apenas o celular de teste por USB. Habilite a depuração USB e autorize o computador de confiança no celular.
3. Abra **Iniciar.cmd**. O coletor consulta a pasta a cada cinco segundos e também encontra clipes anteriores dessa versão.
4. Grave até terminar cada clipe e aguarde o arquivo aparecer em **Sessoes**, ao lado do script. Cada ZIP contém o TXT original e taxas.csv. Para encerrar, pressione Ctrl+C. Desative a depuração USB quando terminar, se desejar.

O coletor mantém os originais no aparelho, não lê o vídeo e não envia dados pela internet. Para análise, basta compartilhar o ZIP da sessão desejada. Caso prefira usar o celular, o TXT original em Download/KitsuProbe contém as mesmas medições.

## Comparação sugerida

Em Guias, escolha Leve ou Qualidade em LUT ao vivo e ligue Painel. Na versão 2.0, Leve se chama Direta. Grave cerca de 15 segundos com a mesma cena, a mesma LUT e a mesma luz em 1080p24 HEVC a 100 Mbps e depois a 20 Mbps. Mantenha o Steady na mesma posição durante o par. O atalho muda a taxa no controle normal do aplicativo e continua valendo até o próximo ajuste. Se os dois clipes continuarem lentos, compare também AVC a 20 Mbps. Confira o modo efetivo no painel. Para comparar Leve e Qualidade, fixe o mesmo bitrate nas duas gravações e troque somente o modo de LUT.

## Leitura do CSV

Cada linha representa uma janela de aproximadamente 2 s. Para comparar clipes, prefira as janelas depois da primeira. O separador de campos é vírgula e o decimal é ponto. Os campos cam, gl, envio, saida e visor medem quadros por segundo em pontos diferentes. rec_p95_ms e tela_p95_ms medem o tempo de troca dos buffers no percentil 95 das últimas 128 amostras disponíveis. Eles podem incluir esperas por trabalho anterior da GPU. A gravação continua com a resolução e a meta de FPS escolhidas mesmo se o visor reduzir sua cadência.

Este coletor usa o formato do LUT Live 2. O conjunto específico de calibração de eixos da série Steady Lab tem outro formato.
