# Meu LUT no Kitsu

O editor fica em **Analógico → Filme → Meu LUT**. A aba Filme também está disponível quando o visual de filme está ativo no modo Vídeo. A edição usa a câmera ao vivo. Para avaliar somente a cor, desative corpo, lente, moldura e efeito adicionais no painel de filme e deixe a intensidade em 100%.

## Primeiro ajuste

1. Abra **Luz** e toque em Exposição. Arraste sobre a régua ou toque no número para informar um valor em EV. É um ajuste do sinal já capturado. Áreas recortadas pelo sensor continuam sem informação recuperável.
2. Segure o dedo por um instante antes de arrastar para usar um décimo da sensibilidade. O toque duplo na régua ou um toque no nome do controle restaura seu valor inicial.
3. Em **HSL**, escolha a amostra laranja e ajuste Saturação. O controle Alcance define a meia largura da faixa em graus de matiz do OKLab. O deslocamento de matiz é relativo à cor original.
4. Em **Seletor**, abra o conta-gotas e toque em uma cor na amostra congelada. O seletor lê uma vizinhança de 3 × 3 pixels antes da LUT. Arraste para cima ou para baixo com Matiz, Saturação ou Luminosidade selecionado. Toque em Máscara para destacar a seleção em laranja e em Aplicar para voltar ao visor. O editor mantém uma amostra personalizada por vez, além das oito faixas HSL.
5. Ajuste a faixa de cor, a faixa de luz, o alcance do matiz e a suavidade. Use Ver seleção para conferir. A seleção é por cor em toda a cena. Uma parede com cor semelhante à pele também pode ser afetada.
6. Segure **Antes** para comparar com a entrada da câmera. As setas desfazem e refazem até 40 operações em memória. Pronto fecha o painel mantendo o visual ativo. Zerar restaura o Meu LUT. O corpo, a lente, a moldura e outros controles de filme são independentes.

## Cor e acabamento

- A proteção de pele reduz a ação da vibração em matizes próximos aos de pele. É uma aproximação por cor. A saturação global e outros controles continuam independentes.
- **Curvas** permite arrastar, inserir e remover pontos com toque duplo. Há curvas RGB conjunta, de luz e por canal, além de matiz × matiz, matiz × saturação, matiz × luz e luz × saturação. As pontas das curvas de matiz se conectam.
- **Gradação** tem discos para sombras, meios-tons, realces e ajuste global. O ângulo escolhe o matiz e a distância do centro define a força. Equilíbrio e transição alteram a distribuição entre as zonas.
- **Detalhes** reúne nitidez, textura e claridade. **Efeitos** oferece vinheta, grão, tamanho do grão, brilho difuso, halo vermelho e desbotamento. Textura e claridade usam contraste local em diferentes escalas. Para reduzir trabalho da GPU, deixe em zero os efeitos espaciais que não usa.
- **Análise** oferece histograma RGB, forma de onda e vetorscópio. São guias visuais de uma amostra SDR reduzida do visor. O cálculo periódico só ocorre com essa aba aberta.

## Desempenho

| Perfil durante o arraste | Grade inicial | Limite adicional do visor enquanto edita |
|---|---|---|
| Básico ou até quatro núcleos | 9³ | 15 fps |
| Intermediário ou identificação da família G85, MT676 ou C65 | 13³ | 20 fps |
| Demais perfis completos | 17³ | Mantém o limite existente |
| Leve manual | 9³ | 15 fps |

A identificação combina o perfil de memória e CPU com os dados de modelo reportados pelo Android. O limite de prévia aplica-se apenas sem codificador conectado. O modo Leve é persistente em **Análise → Leve**. Durante o uso do conta-gotas, o visor encoberto pela amostra é limitado a 5 fps. O sinal da câmera e a taxa solicitada para a gravação são mantidos.

O editor mantém um único trabalho de geração ativo e substitui os pedidos intermediários. Após várias medições lentas a prévia pode reduzir a grade. Nas grades menores, o Kotlin evita as cópias da chamada nativa. A partir de 17³, o Rust pode converter OKLab para RGB, comprimir cores fora da gama e aplicar as rampas. Há vetorização NEON em ARM64 e alternativa Kotlin. A GPU interpola a tabela e processa os efeitos locais. A versão final da LUT usa 33³ e 8 bits por canal. Ao disparar enquanto o cálculo está pendente, a revelação usa os ajustes congelados no momento da captura.

## Arquivos

- **Salvar preset** guarda uma configuração no aparelho. **Meus presets** permite aplicar e excluir. A primeira abertura lê os valores dos controles antigos. A nova resposta dos controles pode mudar a aparência dos ajustes anteriores.
- **Exportar .kitsu** guarda os valores e curvas do Meu LUT, inclusive o acabamento e o seletor. O arquivo não guarda uma fotografia. Importe novamente por Presets.
- **Exportar .cube** salva a transformação de cor sRGB, em intensidade total. A transformação inclui desbotamento. Textura, claridade, nitidez, grão, vinheta, brilho difuso, halo, corpo, lente e moldura ficam fora da tabela de cores. Para reimportar, use **Filme → + LUT**. A intensidade geral do painel de filme continua independente dos dois arquivos.

## Verificação

Na raiz FoxyCam, compile com `./gradlew.bat :app:assembleDebug`. Use `-Prust=false` para aproveitar a biblioteca ARM64 incluída sem executar o Cargo. O build padrão com Rust requer cargo-ndk e o alvo aarch64-linux-android. A pasta jniLibs é ignorada pelo Git neste projeto.

Com Kotlin CLI 1.9.24 no PATH e JDK 17 ou superior, execute `./tools/lut/Test-Lut.ps1`. Acrescente `-WithRust` para compilar a biblioteca local com Cargo e repetir o teste com JNI. O teste cobre neutralidade, exposição, laranja, seletor, 9 curvas, extremos dos controles, leitura dos presets, exportação e reimportação da tabela.

Para comparar no aparelho, mantenha a mesma cena e a mesma iluminação. Experimente alternar rapidamente os sliders de luz e HSL, girar a tela, abrir e fechar o seletor, voltar do seletor de arquivos e disparar imediatamente após soltar o controle. Compare Automática e Leve. Observe a resposta da prévia, a cor do JPEG e o aquecimento em uma sessão longa. Os ensaios de computador não medem o desempenho do aparelho físico.
