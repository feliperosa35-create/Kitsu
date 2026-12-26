# Kitsu LUT Live 2.1

Esta atualização corrige o fechamento do painel com Steady e oferece dois modos de LUT em vídeo. A versão do estabilizador continua sendo Steady 2.2, com os ajustes de micromovimento e gelatina da base anterior.

## Instalação e uso

O APK usa o mesmo pacote e o mesmo certificado do APK Live 2 entregue anteriormente. A versão interna subiu de 1 para 2. Instale por cima da anterior para manter os ajustes e as LUTs importadas. Uma compilação assinada por outra pessoa ou por outro computador pode ter um certificado diferente.

Em **Guias → LUT ao vivo**, toque em **Leve** ou **Qualidade** antes de gravar. O botão **Painel** fica disponível nos dois modos. O seletor de painel das configurações também permite exibir as informações só no primeiro segundo.

- A opção antiga Direta corresponde a Leve. A instalação nova começa em Leve.
- Uma escolha explícita de Precisa passa para Qualidade. O novo modo usa uma versão intermediária da cadeia de filme. Ele não reproduz todos os efeitos do antigo modo Precisa.
- Os atalhos de 20 e 100 Mbps continuam disponíveis em SDR. Mudar o modo de LUT não altera a taxa de bits, o codec, a resolução ou o FPS solicitado. A exportação de fotos permanece no fluxo anterior.

## Correção do painel

A função `SteadyGl.stats()` incluía o sinal de porcentagem da confiança dentro de uma string passada a `format()`. Com a confiança em 84%, por exemplo, o formatador tentava interpretar o espaço após o sinal como parte de uma conversão. O teste com o código anterior reproduziu `UnknownFormatConversionException` em Natural, Cinema, Caminhada e Cinema+ em pt-BR e en-US. Com Steady desligado, a função retornava antes de montar o texto.

A correção formata os números separadamente e acrescenta o sinal de porcentagem como texto. Ela também limita a confiança a 0–100%, exibe um traço para valores não finitos e trata índices de modo inválidos. A versão compacta das estatísticas fica em Guias. A versão de gravação mostra confiança, zoom, taxas, leitura e tempo de processamento. Os percentis completos continuam nos arquivos de diagnóstico.

As seções do painel são lidas individualmente. Se uma delas lançar uma exceção de execução, o painel mostra qual leitura está indisponível e registra o erro em KitsuPanel. O relógio e as demais seções continuam. A leitura da bateria tem tratamento separado do estado térmico.

## Modos de vídeo

| Característica | Leve | Qualidade |
|---|---|---|
| Uso recomendado | POCO C65, gravações longas e Steady | Aparelhos com mais capacidade gráfica |
| Grade pré-calculada na GPU | 33³, 35.937 cores | 49³, 117.649 cores |
| Formato da grade | RGBA8 | RGBA16F quando suportado, com alternativa RGBA8 |
| Grade em memória, sem alinhamento | 143.748 bytes | 941.192 bytes em FP16 ou 470.596 em RGBA8 |
| Cor por pixel | Duas leituras bilineares e interpolação entre fatias | Mesmo método em uma grade mais densa |
| Acabamento | Sem grão sintético ou reforço de detalhe | Grão de luminância conforme o look, dithering e contraste local quando ajustado |
| Limite inicial do visor com LUT | 432 × 768 pixels de orçamento | 540 × 960 pixels de orçamento |

Os dois modos calculam a transformação de cor quando o look muda. O cálculo usa o mesmo trecho de exposição, ombro, curva, cor, mistura, proteção de pele e intensidade perceptual, com interpolação tetraédrica da tabela de origem. A grade maior pode reduzir o erro de reamostragem de curvas não lineares. A precisão FP16 é interna e não muda a profundidade de bits do vídeo salvo.

Em Qualidade, a correção local usa quatro amostras adicionais se houver nitidez, textura ou clareza. Uma máscara reduz o ganho perto de contornos fortes e nos extremos de luminância. O grão varia com a intensidade e o brilho, com ruído triangular para suavizar transições de cor. A gravação e a prévia compartilham os cálculos de cor e a fase temporal do grão.

A GPU valida o tamanho da textura, o limite do visor gráfico e o framebuffer. Se a grade 49³ não funcionar em FP16, o app tenta 49³ em RGBA8. Se a grade maior ou o programa de Qualidade falhar, o app tenta Leve. Molduras, FX, Super 8 e comparações do Retinal podem ativar o programa de compatibilidade. O painel identifica o caminho efetivo durante a gravação. O visor pode reduzir a cadência sob carga, enquanto o arquivo mantém a meta selecionada.

## Verificação realizada

- Compilação Android de depuração concluída com as quatro bibliotecas nativas da versão anterior. A assinatura v2 foi validada e o alinhamento de 16 KB foi verificado. O certificado coincide com o APK Live 2.
- Teste JVM dos métodos de painel extraídos das fontes atuais com 1.260 combinações de modo, confiança, idioma, formato compacto ou completo, taxa de envio e caminho de leitura. Também passaram os casos de modo inválido, falha simulada de uma seção e valores não finitos.
- Testes de contagem por janela, cadência do visor, reinicialização entre clipes, formatação pt-BR e leitura dos arquivos pelo coletor passaram.
- No SwiftShader para Windows, os programas para a câmera externa OES e os quadros 2D do Steady compilaram e foram ligados com e sem o ramo de lente. O teste de pixels usou texturas 2D sintéticas.
- Leve produziu valores idênticos ao Live 2 em 10.240 comparações de pixels. O ensaio incluiu LUTs de 17³ e 33³, identidade, troca de canais, mistura parcial, intensidade zero e domínio linear.
- Qualidade passou no teste de permutação de canais com a grade 49³ em FP16 e RGBA8. Com grão desligado, o máximo observado na escala 0–255 foi 1 nível em FP16 e 3 em RGBA8. Também foram testados o efeito de detalhe, a variação do grão entre quadros e a intensidade zero.
- O POCO C65 não apareceu no ADB. O toque no painel no aparelho, o desempenho sustentado, a temperatura e a gravação com a LUT do usuário ainda precisam de validação física. A reprodução do erro em JVM identifica um defeito concreto sem excluir outras causas de fechamento.

## Teste curto no POCO C65

1. Use a LUT da gravação anterior, ative Steady e escolha Leve. Em Guias, ligue Painel, feche a tela de opções e abra-a de novo.
2. Grave 15 segundos em 1080p24 com os mesmos ajustes da comparação anterior. Verifique o painel e o vídeo salvo.
3. Se desejar comparar, troque apenas o modo de LUT para Qualidade e repita. Observe a linha Saída e o número de descartes depois da primeira janela.
4. O coletor do Live 2 continua compatível. Os arquivos ficam em **Download/KitsuProbe**. O projeto inclui o coletor para Windows em **tools/LUT_Live_2**. Se o app fechar novamente, o registro de falha do Android é o dado mais útil para investigar uma segunda causa.

## Reprodução técnica

- Compilar na raiz FoxyCam com `gradlew.bat -Prust=false -PliveLutLab=true :app:assembleDebug`. A opção de Rust reutiliza as bibliotecas do projeto.
- Gerar o teste JVM com `python tools/steady/check_panel.py PanelCheck.kt`. Compile o arquivo com o compilador Kotlin para JVM e execute a classe PanelCheckKt.
- No Windows com ANDROID_HOME e SwiftShader do emulador instalados, execute `python tools/steady/check_live2.py`. Acrescente `--compare-live2 caminho_do_zip_anterior` para repetir a comparação de pixels.
- O teste de cadência usa VideoRates.kt e tools/steady/VideoRatesCheck.kt compilados juntos para a JVM. A validação do coletor fica em tools/LUT_Live_2/test_coletar.py.

Identificador do aplicativo de teste `io.github.feliperosa35_create.kitsu.livelutlab2`.

SHA-256 do APK entregue

`c2aafc9d3b7f58c282d6b476de4bbdd35bc8283657d266c21a2abb28f239ef65`
