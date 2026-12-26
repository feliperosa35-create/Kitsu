# Kitsu • K-Log 1.4

Perfil experimental para vídeo SDR de 8 bits, processado antes da compressão. A opção vem desligada para preservar as gravações habituais. A revisão 1.4 mantém a curva K-Log v1 e as LUTs anteriores. O número da revisão identifica o módulo de vídeo.

## Híbrido sem dependência de RAW

Escolha **Vídeo → Manual → Cor → K-Log → Híbrido · automático**. Comece em 16:9, 1080p e 24 fps. Se a câmera declarar curva manual, a seleção mantém a superfície do visor normal e atualiza os parâmetros. O modo usa até 64 pontos. A opção **Híbrido · leve** usa até 32. Ao tocar em gravar, a câmera configura o visor e o encoder juntos. O aplicativo aguarda três respostas compatíveis com o modo de contraste solicitado antes de enviar imagens ao encoder. A indicação K-Log direto identifica esse caminho. A confirmação do modo pelo driver não garante fidelidade ponto a ponto.

O Kitsu calcula a curva e o ISP a aplica. O encoder recebe a imagem diretamente. A calibração residual, o ganho de cinza, a correção visual e o ruído azul do shader ficam disponíveis em **Híbrido · GPU avançado**. Esse caminho também é usado quando a câmera não anuncia curva manual ou há recorte de vídeo. Sem curva manual a entrada é SDR aproximada. Só **Somente RAW** pede um fluxo Bayer. Falhas na sessão de vídeo não iniciam outro clipe automaticamente.

Para comparar, grave dez segundos em automático e repita em leve. Confira o caminho, os níveis e a cadência em Última gravação. Caso o visor caia, consulte Info e Compatibilidade desta câmera. No primeiro erro de acesso durante a prévia direta o app tenta reabrir com até 32 pontos. Se a câmera continuar falhando, o app pode desligar o K-Log com aviso.

O código de recuperação e os controles de sessão da revisão 1.3.1 foram mantidos. A bancada simula a configuração do encoder e do visor sem GPU. A câmera física ainda precisa de validação.

## Compatibilidade por câmera

O POCO C65 é a referência de desempenho. Cada câmera que o Android disponibiliza ao Kitsu passa pela mesma seleção, incluindo a frontal. A marca do aparelho não decide o modo de gravação. Ter RAW para fotos ou ter um encoder de 10 bits não determina a velocidade de leitura Bayer. A captura RAW de entrada é experimental. O arquivo final é um MP4 K-Log SDR de 8 bits em todas as rotas.

O **Kitsu Lab** é um APK de teste separado para Android 10 ou superior. Usa o identificador `io.github.feliperosa35_create.kitsu.kloglab` e mantém preferências e calibrações próprias. Os clipes ficam na galeria do aparelho. O pacote principal continua com seu identificador original. Para publicação, use a assinatura de produção e siga o roteiro em **LEIA-ME_PUBLICAR.md**.

## Primeiro teste

1. Selecione **Vídeo**. Desative Analógico e HDR. Comece com a câmera traseira principal em 1×, 720p, H.264 e 30 fps. O perfil permite também HEVC e até 1080p/30, conforme as opções do aparelho.
2. Em **Manual → Cor → K-Log**, selecione **Híbrido · automático**. O perfil de cor normal fica suspenso no K-Log. Para voltar ao modo habitual, selecione **Desligado**.
3. Toque no obturador e espere o cronômetro começar. Os quadros da preparação ficam fora do clipe. O nome do arquivo começa com KITSU_KLOG8_ e a pasta é DCIM/Camera.
4. Confira a indicação no cronômetro e em **Última gravação**. Guarde a indicação junto do clipe para comparar testes.
5. Para uma referência rápida use **Híbrido · GPU avançado**. Para exigir entrada Bayer use **Somente RAW**. Se a lente for incompatível, essa opção encerra a tentativa e mostra o motivo.

| Indicação | Entrada do arquivo |
|---|---|
| K-Log direto | Curva no ISP, com envio direto ao encoder. |
| K-Log RAW | Quadros RAW_SENSOR, RAW10 ou RAW12 de uma câmera Bayer, desenvolvidos pelo Rust. A saída é um MP4 K-Log de 8 bits. |
| K-Log ISP | Curva de contraste solicitada ao processador da câmera e complementada por uma tabela na GPU. |
| K-Log SDR | A câmera já processou a imagem. A GPU estima a entrada linear pela inversa sRGB e codifica em K-Log. Esse caminho é aproximado. |

O visor sempre usa a imagem processada da câmera. No caminho RAW, enquadramento, ruído e cores do clipe podem diferir do visor. **Correção da prévia** altera só o visor. Evite usar a prévia corrigida para medir os níveis do perfil.

## Teste no próprio celular

Em **Manual → Cor**, use **Testar faixa e cor do encoder** com a resolução e o codec desejados. Comece por 720p/30 H.264. No controle de bitrate, selecione 10 Mbps para testar a configuração mais leve. Repita em HEVC e 1080p se disponíveis.

A rotina cria um MP4 temporário no cache com 18 quadros de dez barras neutras, sem som ou imagem da câmera. Usa a superfície EGL do MediaCodec e lê até dez quadros pelo decodificador. Mede áreas centrais de 16 × 16 por barra no plano Y. Exibe o erro médio absoluto e os três níveis principais. Exige pelo menos cinco quadros e sinaliza divergência se uma média de barra desviar mais de três códigos da referência ou se o encoder ou arquivo indicar faixa completa. O arquivo temporário é removido. A incapacidade de ler Y dá resultado inconclusivo. Este teste verifica a cadeia de codificação e decodificação no aparelho. A câmera e a conversão do sensor precisam de validação separada com um cartão.

A gravação K-Log solicita BT.709, faixa limitada e vídeo SDR pelo MediaCodec. O shader envia RGB normalizado uma única vez. A conversão para vídeo cabe ao encoder. Evite converter RGB previamente para 16–235. O painel **Última gravação** separa o que o encoder declarou do que ficou registrado no arquivo. O modo de qualidade constante, B-frames, o perfil personalizado e a opção de faixa completa ficam suspensos no K-Log. O controle avançado de CBR é mantido se selecionado.

### Conferir um clipe real

Ao finalizar um MP4 K-Log, o app relê a marcação do arquivo em segundo plano, sem recodificá-lo. Em **Última gravação**, observe duas linhas. A linha MP4 mostra os campos explícitos de cor da caixa colr da entrada AVC ou HEVC. A linha Trilha Android mostra a leitura pelo MediaExtractor. O Kitsu procura faixa limitada, primárias e matriz BT.709 e sinalização de transporte SDR. A curva artística continua sendo K-Log e precisa da LUT correspondente para a edição.

Uma divergência gera um aviso e preserva o vídeo. Sem os campos necessários, a leitura fica incompleta ou inconclusiva. Um arquivo sem caixa colr pode ter dados de cor dentro do fluxo de vídeo. A inspeção direta do contêiner é complementada pela leitura do Android e pelo validador FFprobe do projeto. Marcação e níveis de pixel são verificações diferentes. Use também as barras e um clipe real do cartão.

## Escolha da fonte

Abra **Vídeo → Manual → Cor → K-Log** e selecione **Híbrido · automático**. O botão **Compatibilidade desta câmera** mostra os formatos e tamanhos anunciados, a duração mínima por quadro, o atraso informado pelo driver, o motivo de uma exclusão e o último teste RAW da configuração. O botão **Copiar** permite compartilhar o relatório manualmente. Na aba **Info**, os dados são um retrato da abertura da lente. Use o botão em Cinema para ver a seleção atual.

O app consulta RAW_SENSOR, RAW12 e RAW10 e confere o mosaico Bayer, a área ativa, os níveis de referência, a biblioteca nativa, a memória disponível, a temperatura informada pelo Android e os tempos de captura do RAW e do visor. Os perfis básico, leve e completo limitam a entrada a 4,3, 8,5 e 16,5 milhões de pixels, respectivamente. A área do sensor precisa comportar a saída sem ampliação. O RAW exige zoom efetivo de 1×. Um atraso declarado diferente de zero reduz a prioridade. Quando a câmera omite a duração, a decisão depende do teste com quadros reais. Um formato anunciado pode ser recusado por falta de informações para interpretar a imagem.

Na preparação, cada quadro RAW é associado aos metadados pelo horário do sensor. O app descarta três quadros de aquecimento e mede os dez seguintes. Exige no mínimo 95% da taxa pedida, intervalos de até 1,8 período e até 11,5 períodos no relógio para os dez intervalos. O custo médio de processamento deve ficar em até 95% do período e o percentil 90 em até um período. O teste inclui a leitura, a conversão e o envio à GPU, com uma área de desenho de teste de um pixel. Ele não mede o trabalho completo do encoder nem o aquecimento de uma gravação prolongada.

Somente RAW testa até três configurações candidatas. O histórico local dá prioridade à última aprovada. O botão Retestar remove o histórico dessa configuração e restaura o limite de pontos da lente. Os modos híbridos dispensam as tentativas RAW.

Depois de iniciar, o app mantém o mesmo caminho até o fim. Uma falha de processamento ou ausência prolongada de quadros encerra a gravação. Verifique o último arquivo antes de continuar. Use gravações curtas no primeiro teste. Se o aparelho aquecer ou perder quadros, experimente Híbrido em 720p.

### Como comparar celulares

1. Use a mesma cena com uma área de sombra, um rosto e uma área clara. Comece em 720p, H.264, 30 fps e 1×. Use **Testar faixa e cor do encoder** e copie **Compatibilidade desta câmera** antes e depois de filmar.
2. Grave 30 segundos em **Híbrido · automático** e repita em **Híbrido · GPU avançado**. Confira o caminho no cronômetro, a taxa efetiva, a sincronização do som e os dados de **Última gravação**. Repita com a frontal, se disponível. Para comparar níveis de exposição, use um cartão cinza e o mesmo enquadramento.
3. Em celulares mais simples, se houver quedas de quadros, escolha 24 fps. O K-Log também pode oferecer 20 ou 15 fps quando a câmera declara a faixa fixa e o encoder é compatível. Uma taxa menor altera a aparência do movimento. A escolha é manual.
4. Em uma câmera com RAW, compare **Somente RAW** em 720p e 1080p nas taxas disponíveis. Em uma câmera sem RAW, confirme se Automático inicia o híbrido e Somente RAW mostra o motivo. Se a curva manual faltar, confira se aparece K-Log SDR.
5. Em cada aparelho, repita a melhor configuração por cinco minutos. Observe pausas, temperatura, deriva do som e mudanças de cor. Registre modelo, versão do Android, lente, diagnóstico e o clipe original sem recompressão. Compare pelo menos o POCO C65, um aparelho de menor desempenho e outro de fabricante diferente antes de liberar a versão.

## Cálculo

Para uma posição da matriz Bayer com amostra s, preto b e branco w, o Rust calcula o valor corrigido como máximo entre 0 e (s − b) / (w − b). Usa níveis dinâmicos quando disponíveis e os níveis estáticos como alternativa.

1. O Rust interpola os quatro planos da matriz Bayer e aplica o balanço de branco de cada canal. Os metadados acompanham o quadro pelo timestamp do sensor.
2. O Kitsu pede o mapa de sombreamento somente na sessão RAW, em aparelhos que anunciam suporte. Interpola os ganhos de R, verde das linhas pares, verde das linhas ímpares e B usando coordenadas da área ativa inteira, mesmo no recorte de vídeo. O mapa é aplicado uma vez. Quando o sensor já faz correção, o contrato do Camera2 prevê um mapa residual. Um mapa unitário deixa a imagem intacta. Se estiver ausente ou inválido, o quadro segue sem correção adicional. A implementação descarta o mapa anterior.
3. Calcula a média dos verdes e limita os três canais a 1 antes de multiplicar o vetor pela matriz 3 × 3. Assim um canal acima do branco deixa de subtrair em excesso de outro canal nas matrizes com termos negativos. A operação não recupera cores já saturadas.
4. O ganho pós-sensor informado pelo resultado de captura entra como multiplicador linear da saída da matriz antes da limitação final e de K. O fator é CONTROL_POST_RAW_SENSITIVITY_BOOST dividido por 100. Uma leitura de 200 dobra o sinal e pode elevar o ruído. Uma leitura ausente ou inválida usa 1. Os caminhos híbridos permanecem sem ganho adicional porque o ISP já processou o sinal.
5. Confira o resumo do clipe para ver as contagens dos mapas e a faixa de ganho pós-sensor. As contagens se referem a quadros processados pelo caminho RAW durante a gravação. A quantidade final de quadros do MP4 depende do encoder.

A especificação de [CaptureResult](https://developer.android.com/reference/android/hardware/camera2/CaptureResult#STATISTICS_LENS_SHADING_CORRECTION_MAP) descreve os mapas completos e residuais. O [ganho pós-sensor](https://developer.android.com/reference/android/hardware/camera2/CaptureRequest#CONTROL_POST_RAW_SENSITIVITY_BOOST) descreve a relação entre RAW e as saídas processadas.

O sinal x é a componente linear normalizada de cada canal, limitada a 0…1. A calibração híbrida usa x ajustado = mín(1, g·x). Em Zerar, g = 1. A inversa de K recupera o valor já exposto até a saturação. A LUT oficial permanece a mesma. Um ganho acima de 1 diminui a margem nas altas luzes. Abaixo de 1, o sinal pode deixar de alcançar o código máximo. Com T = 0,020, B = 0,016 e H = 0,036, a curva usa logaritmo natural.

```text
D = T/H + ln((1+B)/H) = 3,8956652452378724
Até T          K(x) = (x/H) / D
Acima de T     K(x) = (T/H + ln((x+B)/H)) / D

Inversa        q = D·y
Até q = T/H    x = H·q
Acima disso    x = H·exp(q − T/H) − B
```

As duas partes se encontram no mesmo valor e com a mesma inclinação. Na entrada RAW, uma tabela de 16.384 posições armazena códigos de 16 bits antes da redução a 8 bits pelo Rust. A resolução da tabela não indica a profundidade nativa do sensor.

Na revisão 1.4, o Kitsu solicita de 16 a 64 pontos, conforme o modo e o limite anunciado pela câmera. O primeiro é (0,0). Os seguintes usam x = H·((1+B)/H)^((i−1)/(N−2)) − B para i de 1 a N−1. No caminho avançado, a GPU usa uma tabela de 1.024 entradas por destino, calculada com a inversa da interpolação solicitada ao ISP, o ajuste de cinza e a função K. A superfície OES fornece o RGB já convertido pelo Android. Esse caminho evita copiar o vídeo inteiro para a CPU. Se o driver rejeitar a curva antes da gravação, o app tenta limites menores de 64 e 16 pontos, quando aplicáveis, e por fim a estimativa SDR. A limitação dura enquanto essa instância do app estiver ativa ou até Retestar. O fabricante pode aplicar outros ajustes internos. A curva não recupera informação perdida por ruído, saturação ou quantização anterior.

A tabela usa FP16 se a GPU anunciar suporte à textura e à interpolação linear nessa precisão e aceitar o envio. O caminho compatível usa dois componentes de 8 bits para cada entrada, com reconstrução no shader. A saída continua em 8 bits. Antes do arredondamento final para RGB8, os dois caminhos usam a mesma matriz de limiares de ruído azul 64 × 64. O padrão é fixo no espaço, compartilhado pelos canais, com erro de arredondamento distribuído por uma perturbação de até meio código RGB. A prévia híbrida fica sem essa perturbação. O arquivo **tools/klog/noise.py** permite recriar a matriz por distribuição de vazios e aglomerados. O app carrega o resultado pronto.

## Validação de exposição

**Exposição automática · reservar 1 EV nas altas luzes** começa ligada dentro do K-Log e pode ser desligada. Partindo de 0,18, metade da luz corresponde a 0,09. O app pede cerca de −1 EV além da posição escolhida no slider, respeitando o passo e os limites da câmera. O valor efetivo é o solicitado ao Android. O resultado fotométrico varia conforme a medição da cena. Se já ajustou o slider para −1 EV, volte a zero antes de usar a reserva. Na baixa luz, compare com a reserva desligada, já que receber menos luz pode aumentar o ruído das sombras. ISO e obturador manuais continuam sob seu controle. A LUT de visualização inclui a volta de +1 EV.

Use iluminação constante, cartão cinza de 18% uniforme, balanço de branco e exposição travados. Comece com o ajuste de cinza zerado, sem a correção de prévia e sem LUT no editor. O cinza é uma referência de exposição. Ajuste ISO ou obturador até o cartão atingir aproximadamente 42% na gravação. Uma câmera em automático pode posicionar o cartão em outro nível.

O modelo assume x = 0,09 · 2^EV. Para obter −1 EV, reduza o tempo de exposição pela metade. Para +1 EV, dobre-o, mantendo o ISO fixo e respeitando o tempo disponível por quadro. Compare a área central uniforme no waveform. A coluna de 8 bits limitada usa arredondamento de 16 + 219·K(x). A completa usa 255·K(x). Os códigos valem para uma amostra neutra e podem variar com a compressão e o processamento da câmera.

| Referência | x | K-Log | Y limitado | Y completo |
|---|---:|---:|---:|---:|
| −3 EV | 0,01125 | 8,02% | 34 | 20 |
| −2 EV | 0,0225 | 15,98% | 51 | 41 |
| −1 EV | 0,045 | 27,80% | 77 | 71 |
| Cinza de referência | 0,09 | 41,98% | 108 | 107 |
| +1 EV | 0,18 | 57,76% | 142 | 147 |
| +2 EV | 0,36 | 74,48% | 179 | 190 |
| Branco de 90% na mesma luz | 0,45 | 79,99% | 191 | 204 |
| +3 EV | 0,72 | 91,72% | 217 | 234 |

O limite teórico acima do cinza é log₂(1/0,09) ≈ 3,47 EV na função. O alcance dinâmico utilizável do aparelho depende da exposição, do sensor e do ruído.

**Medir cartão 18% · alvo de 42%** lê sete quadros, sem salvar ajustes. Com a correção da prévia desligada e luz uniforme, use exposição manual ou trave a automática. Coloque o cartão no centro. O valor mostrado usa a calibração híbrida vigente. O alvo de 41,98% corresponde aproximadamente ao código 108 na faixa limitada. A indicação em stops é log₂(0,09/m) para a mediana linear m. Se indicar +1 EV, dobre o tempo de exposição se o FPS permitir, ou dobre o ISO. Repita a leitura. No RAW, a medição pelo visor é uma aproximação. Confira o arquivo gravado.

**Calibrar cinza 18%** usa a imagem híbrida sem correção de monitor, com exposição travada ou manual. Centralize um cartão neutro e preencha pelo menos o terço central do quadro. A medição usa sete quadros distintos, medianas de uma região de 16 × 16 da prévia de 100 × 100, controle de neutralidade e de variação espacial e temporal. Para a mediana linear m, o ganho é 0,09/m. O intervalo aceito vai de 1/√2 a √2. Leituras inválidas preservam o ajuste anterior. A nova medição começa com g unitário para evitar acumular correções. O ajuste da revisão 1.1 é convertido em g linear por 0,09 + 0,91·g antigo para conservar a referência do cartão. A conversão não altera arquivos já gravados.

**Medir resposta da lente · 5 exposições** cria uma aproximação local de P⁻¹ no caminho híbrido.

1. Escolha Híbrido. Desative a correção da prévia e use luz constante. Trave o balanço de branco na opção Travar. Use tripé e cartão cinza uniforme.
2. Selecione exposição manual. Para 30 fps, comece com 1/160 s. Ajuste a iluminação ou o ISO para obter cerca de 42% no cartão sem correção. A medição exige espaço para variar o tempo de −2 a +2 EV.
3. Inicie a medição. A rotina mantém o ISO e mede cinco tempos confirmados pela câmera. Cada etapa descarta quatro retornos iniciais e exige sete amostras. Se o driver ignorar os comandos, o balanço de branco não travar ou faltar estabilidade, a rotina cancela. É possível cancelar pelo mesmo botão. O obturador original volta ao final.
4. A curva residual interpola os pares (mᵢ, m₀·tᵢ/t₀), com referência central m₀, tempos reais t e extremos fixos (0,0) e (1,1). Os pontos precisam ser crescentes, com inclinações entre 0,25 e 4. O ganho de cinza vem depois. O perfil fica local por fabricante, modelo, firmware, câmera, lente, pontos da curva, resolução selecionada e FPS. **Zerar** remove o ganho e a resposta da configuração ativa. Ajustes antigos de um quadro ficam separados.
5. Verifique os níveis em um clipe independente. Essa estimativa é tonal e depende da iluminação e do processamento da câmera. Ela não identifica a resposta completa de cor ou o processamento adaptativo do fabricante. Nenhum modelo recebeu dados inventados. O RAW mantém g de calibração unitário e ignora a curva residual do visor. Os ganhos físicos da captura são tratados separadamente.

## Verificações da revisão 1.3

Foram aprovados 14 testes funcionais em Rust. O benchmark opcional de selfie ficou fora da execução. O teste JNI comparou RAW10 e RAW12 com a mesma imagem em RAW_SENSOR nos quatro mosaicos Bayer, com recorte e preenchimento de linha. A seleção foi verificada com dados simulados de memória, formatos, geometria, atraso, custo e cadência. O erro máximo da interpolação ideal da curva foi de 0,0204 intervalo de luminância de 8 bits com 64 pontos e de 0,0080 com 101 pontos. Estes números medem a interpolação matemática antes da câmera e da compressão.

Na bancada, passaram os testes de curvas, calibração, ruído azul, níveis e interpretação das marcações de seis MP4 sintéticos e de um arquivo inválido. Também passaram as verificações de alinhamento do Motion, guias de enquadramento, medição facial e LUT com e sem a biblioteca nativa. Os testes de bancada não permitem afirmar que uma câmera específica sustenta RAW contínuo. A avaliação em aparelhos físicos está pendente.

## Histórico de verificações da revisão 1.2

O conjunto Rust passou em 13 testes funcionais. O teste de desempenho de selfie permanece opcional. Os casos RAW incluem os quatro mosaicos, verdes independentes, offsets de recorte, mapa neutro, estrutura inválida e uma matriz com coeficientes negativos. O teste Kotlin/Rust alterna ganho 1×, 2× e 1× e remove o mapa no quadro seguinte. A calibração foi comparada à exposição linear em 5.005 amostras. As LUTs de 33³, 65³ e linear foram regeneradas e comparadas byte a byte com a revisão 1.1.

Em uma execução local do núcleo Rust pelo JNI no computador, um quadro sintético de 1280 × 720 levou 13,78 ms na mediana sem mapa e 14,50 ms com mapa de 17 × 13. Os percentis 95 foram 20,59 e 22,84 ms. Foram 20 medidas por opção depois do aquecimento, alternando as duas condições. Isso exclui captura, cópia do mapa pelo Camera2, GPU e encoder. Não é uma previsão de FPS no POCO C65.

O leitor de cor foi testado em seis arquivos sintéticos. Dois arquivos BT.709 limitados em H.264 e HEVC foram identificados corretamente. As amostras com faixa completa, matriz e primárias SMPTE 170M ou sinalização BT.2020/PQ foram identificadas como divergentes. A amostra sem marcação retornou informação ausente. Os resultados bateram com o FFprobe. Uma caixa MP4 truncada não provocou falha. O Android, o encoder físico e as lentes ainda exigem teste em aparelho.

## Referências de bancada da revisão 1.1

**luts/KLog_stops.png** e **luts/KLog_stops.csv** mostram Y e a densidade local de códigos. Com x = 0,09·2^EV e g = 1, a derivada de Y é 219·ln(2)·x / (D·(máx(x,T) + B)). Ela é crescente para x entre 0 e 1. A densidade mínima entre −3 e +3 EV é 12,18 códigos por stop. Em −4 EV a densidade local cai para 6,09. Entre −4 e −3 EV a diferença contínua é de 8,78 códigos. O gráfico caracteriza a curva nominal. Ruído, quantização de entrada, resposta do ISP e compressão podem reduzir os tons distinguíveis.

O arquivo **luts/codec.csv** contém 16 ensaios FFmpeg com libx264 e libx265 em 30 fps no computador. Cada clipe tem dois segundos de barras neutras, uma rampa e textura em movimento. A comparação usa luminância Y antes da compressão e depois da decodificação, sem reconversão RGB. Os testes com dithering simulam o arredondamento RGB8 nas barras e na rampa. O alvo de bitrate e a taxa realmente obtida são colunas distintas.

| Resolução a 30 fps | Codec | Piso solicitado | Erro médio absoluto de Y | Percentil 95 do erro absoluto |
|---|---|---:|---:|---:|
| 720p | H.264 | 10 Mbps | 0,217 | 1 |
| 720p | HEVC | 8 Mbps | 0,254 | 1 |
| 1080p | H.264 | 20 Mbps | 0,157 | 1 |
| 1080p | HEVC | 14 Mbps | 0,349 | 1 |

Os pisos são escolhas iniciais para buscar percentil 95 de até um código com dithering nessa sequência. Reduzir cada alvo pela metade elevou esse percentil a dois códigos. O piso escala de 24 a 30 fps. A taxa maior selecionada pelo usuário prevalece dentro dos limites informados pelo codec. O slider normal começa em 10 Mbps, inclusive em HEVC. Com taxa variável, o encoder pode entregar menos que o alvo. Em equipamento de entrada, confira o slider antes de gravar, já que o app pode estar em 100 Mbps.

As médias das barras de preto e branco foram 16 e 235. O cinza ficou entre 108,00 e 108,04. A compressão produziu pequenas excursões além de 16–235 em alguns pixels da sequência. O erro médio contra o próprio sinal de entrada aumentou com dithering nas comparações de mesma taxa, pois o codec tende a remover o padrão fino. A vantagem esperada é reduzir faixas visíveis em gradientes. A presença desse ganho perceptual na cena real depende de avaliação visual.

Em renderização por software SwiftShader, a rampa de 256 colunas no shader com entrada 2D simulada teve erro máximo das médias por coluna inferior a 0,12 código RGB com dithering e 0,53 sem dithering, nas duas tabelas. A entrada OES foi compilada e vinculada separadamente. Os testes físicos em celular continuam pendentes.

## Material incluído

- **luts/Kitsu_KLog_Rec709_33.cube** é a LUT oficial 33³ para edição móvel. Contém 35.937 entradas e a compensação de +1 EV. Use a interpretação de faixa de vídeo do arquivo e aplique a LUT uma vez. O maior erro de interpolação medido em 100.001 amostras por eixo foi 1,06 código em escala RGB de 8 bits. No cinza médio foi 0,044 código.
- **luts/Kitsu_KLog_Rec709.cube** é uma LUT 3D de 65 pontos por eixo para monitoramento e edição SDR. Aplique uma vez ao vídeo original, sem outra normalização Log automática. A inversa recupera x, em seguida a LUT multiplica por 2, comprime suavemente a região acima de 0,90 e aplica a função de transferência de câmera Rec.709. Para z = 2x acima de 0,90, o valor comprimido é 0,90 + (z−0,90)/(1 + (100/11)·(z−0,90)). A transformação é tonal, com primárias de referência sRGB/Rec.709. Não inclui uma caracterização colorimétrica específica do aparelho.
- **luts/Kitsu_KLog_Linear.cube** é a inversa pura, LUT 1D com 4.096 pontos. Use separadamente para recuperar RGB linear normalizado. Evite empilhar as duas LUTs.
- **luts/KLog_referencias.csv** contém os valores teóricos e os dois intervalos de código.
- **tools/klog/validar.py** usa Python 3, FFmpeg e FFprobe instalados no computador. O programa calcula a mediana de luminância de 64 × 64 pixels no centro por um segundo, antes de qualquer LUT. Se o intervalo estiver ausente nos metadados, apresenta ambos os resultados.

```powershell
python tools/klog/validar.py "cinza.mp4" --inicio 2 --ev 0
python tools/klog/validar.py "menos_um.mp4" --inicio 2 --ev -1
python tools/klog/validar.py "mais_um.mp4" --inicio 2 --ev 1
```

## Reproduzir os testes

No Windows, com Kotlin 1.9.24, Java 17 ou superior, Rust, Python 3, Pillow e FFmpeg, execute os comandos a partir de FoxyCam. A versão do Gradle para Android pode recompilar a biblioteca com cargo-ndk. O projeto inclui bibliotecas arm64-v8a, armeabi-v7a, x86_64 e x86. Para gerar o Kitsu Lab separado, use o primeiro comando abaixo. Sem a propriedade klogLab, o pacote de depuração usa o identificador habitual.

```powershell
.\gradlew.bat -Prust=false -PklogLab=true :app:assembleDebug
$src = 'app/src/main/java/com/example/procam'
$jar = Join-Path $env:TEMP 'kitsu-klog.jar'
kotlinc "$src/KLogMp4.kt" "$src/KBlue.kt" "$src/KLog.kt" "$src/NativeCore.kt" "$src/KLogPolicy.kt" tools/klog/KLogChecks.kt tools/klog/AdaptiveChecks.kt "$src/SessionHandoff.kt" tools/klog/SessionChecks.kt -jvm-target 17 -include-runtime -d $jar
java -cp $jar com.example.procam.SessionChecksKt
java -cp $jar com.example.procam.KLogChecksKt luts
python tools/klog/plot.py
python tools/klog/codec.py
cargo test --manifest-path native/foxycore/Cargo.toml --locked --release --lib
cargo build --manifest-path native/foxycore/Cargo.toml --locked --release
$samples = Join-Path $env:TEMP 'klog-color-samples'
python tools/klog/color_samples.py $samples
java "-Djava.library.path=native/foxycore/target/release" "-Dklog.samples=$samples" -cp $jar com.example.procam.KLogChecksKt --native --mp4 --bench
java "-Djava.library.path=native/foxycore/target/release" -cp $jar com.example.procam.AdaptiveChecksKt --native
```

A validação de bancada incluiu curvas, processamento de Bayer sintético, ligação Kotlin/Rust, shaders por software, transições simuladas e arquivos de teste H.264. A cadência real, o aquecimento, a sincronização de áudio e a compatibilidade da câmera ainda dependem de teste em aparelho físico.
