# Kitsu • Guia do KNCS 1.3

Versão de teste do Kitsu 6 para Android 10 ou mais recente. O APK aparece como **Kitsu**, com pacote `io.github.feliperosa35_create.kitsu.kncslab`. Pode ser instalado ao lado do Kitsu 6. As preferências e as LUTs privadas ficam separadas.

## Comparação ao vivo

Em **K I T S U → KNCS**, ative **Comparar no visor**. A metade esquerda mostra a imagem sem a base cromática KNCS e a metade direita mostra a curva escolhida. O divisor só aparece enquanto o painel está aberto e a comparação está ligada. A captura usa a cor escolhida no quadro inteiro. O nome do aplicativo permanece **Kitsu** em qualquer versão de teste.

Selecione **K-Natural** e deixe um objeto atravessar a linha central. Use roupa azul, folhagem, tecido branco e pele na mesma iluminação. Essa versão altera a curva K-Natural nas fotos e no vídeo SDR. As demais curvas e as LUTs de saída Log continuam compatíveis.

- Com uma LUT ou um filme, os dois lados conservam o mesmo efeito e a conversão de domínio. O seletor de fidelidade pode suspender a base KNCS para LUTs importadas.
- Em Log, ambos os lados mantêm a mesma codificação e comparam somente a matriz. A curva SDR não afeta a captura Log.
- O divisor desaparece ao fechar o painel, desativar KNCS ou sair do aplicativo. Ele não entra em JPEG, DNG ou gravação.

## Como fotografar e gravar

1. Toque no nome **K I T S U** no topo. Ative **KNCS** e deslize o painel para cima para ver todas as opções.
2. Comece com **K-Natural**. Compare com o seletor desligado, mantendo luz, exposição e balanço de branco fixos.
3. Para vídeo Log, escolha **Curva Log** no painel. Depois, em Vídeo, ative **K-Log** na aba **Cor**. A primeira opção mantém a codificação original. K-Log 2 exige sua própria LUT de saída.
4. Para editar um clipe cujo nome começa com `KITSU_KNCS_LOG2_`, interprete os níveis corretamente e aplique uma vez `Kitsu_KLog2_Rec709_33.cube`, antes dos ajustes criativos. Evite outra transformação Log automática sobre o mesmo clipe. Para `KITSU_KNCS_LOG1_`, use a LUT v1 incluída no projeto.
5. Desligue o seletor para voltar à cor da versão anterior. A escolha vale para a sessão e sobrevive à recriação da tela. Uma abertura nova começa com KNCS desligado.

## O que muda

| Caminho | Implementação |
|---|---|
| Visor e vídeo SDR | A mesma função GLSL recebe a textura de câmera ou o quadro estabilizado. A gravação passa pelo MediaCodec. |
| JPEG, Selfie e baixa luz | O processamento de cor ocorre após a captura ou fusão. O JPEG é decodificado e recomprimido em qualidade 96. A orientação EXIF é preservada. A cópia de referência da Selfie fica sem KNCS. |
| Analógico, Retinal e Meu LUT | A base de cor antecede o tratamento do filme e a LUT. A revelação analógica mantém os limites de resolução do Kitsu 6. |
| LUT ao vivo | Quando a rota rápida está disponível, a base e a LUT são calculadas na mesma tabela. A troca de perfil invalida a tabela em cache. |
| Flat | O perfil solicitado ao aparelho permanece ativo. O KNCS recebe o sinal já processado. K-Linear é o ponto de partida com menos alteração de contraste. |
| K-Log híbrido | A GPU recupera uma aproximação do RGB linear usando a resposta do aparelho, aplica a matriz e codifica a curva selecionada. Mesmo no modo leve o KNCS requer a GPU. |
| K-Log RAW experimental | Se o aparelho aceitar o fluxo, a matriz é composta com a correção do sensor antes da tabela nativa. O visor continua sendo uma aproximação híbrida. |
| DNG e HDR | O DNG preserva os dados originais. Em vídeo HDR, o KNCS entra em pausa e retorna no SDR. |

O seletor funciona de forma independente dos seletores de Selfie e Steady. A versão mantém as combinações permitidas pelo Kitsu 6. Analógico e gravação K-Log continuam mutuamente exclusivos. O KNCS pode ser usado em qualquer uma dessas duas rotas. O ajuste da curva SDR fica em espera durante o Log.

## K-Natural 1.3

A versão 1.3 troca o aumento de contraste e croma da 1.2 por uma resposta mais contida. A receita está em `tools/kncs/natural.py` e a tabela 33³ em `res/raw/kncs_natural.bin`. A referência conceitual é a [descrição do HNCS pela Hasselblad](https://www.hasselblad.com/learn/hasselblad-natural-colour-solution/). Os parâmetros são próprios e não vêm de uma câmera Hasselblad.

- **Tom:** curva monotônica por pontos sobre o cinza equivalente, com sombras mais abertas e ombro nas altas luzes. 0 e 255 ficam fixos. O ombro não recupera detalhe já cortado pelo ISP.
- **Croma:** ganho menor, ainda menor em pele, folhagem e vermelhos, com queda suave perto do branco e do preto.
- **Gamut:** apenas o aumento de croma é comprimido, pelo espaço disponível. Cada canal usa no máximo 60% da folga, sem criar novos cortes.
- **Adaptação** a ISO e luz quente e o shader continuam como na 1.2.

| Medida (entrada sintética, resposta nominal) | 1.2 | 1.3 |
|---|---|---|
| Cinza 32 / 64 / 192 / 224 | 25 / 55 / 203 / 230 | 31 / 62 / 196 / 224 |
| Croma em três tons de pele | +11 a +12% | +1 a +2% |
| Croma em azul e roxo | +16 a +25% | +7 a +10% |
| Erro de interpolação p99 / máximo (níveis de 255) | 3,8 / 23 | 1,9 / 12 |

Falta validar no aparelho com fotos reais e calibrar com ColorChecker por lente.

## Base de cor das outras curvas

A matriz experimental atua sobre RGB linear estimado. As linhas somam 1 para preservar um sinal neutro.

```text
 1.026   -0.018   -0.008
 0.008    1.004   -0.012
-0.009    0.021    0.988
```

Na rota Bayer, o aplicativo usa o produto M_KNCS × M_câmera. O código Rust existente recebe o resultado sem mudança de interface. No SDR, a aproximação usa a transferência sRGB de entrada e saída. O cálculo de tom usa Y = 0,2126 R′ + 0,7152 G′ + 0,0722 B′ e B = Y(1 − Y). Os valores abaixo são decisões criativas de partida.

| Curva | Tom T | Fator de croma inicial |
|---|---|---:|
| K-Film | Y + B[0,46(2Y − 1) + 0,05] + 0,026(1 − Y) − 0,034Y | 0,95 |
| K-Soft | Y + B(0,28 − 0,38Y) | 0,91 |
| K-Dense | Y + B[0,49(2Y − 1) − 0,11] | 1,19 |
| K-Linear | Y | 1,00 |

K-Linear mantém a matriz e a limitação de gamut. O arquivo continua em SDR convencional. O algoritmo reduz alterações de saturação em cores quentes por relações entre R, G e B. Também pode afetar tecidos, madeira ou fundos. Não identifica rostos. Perto dos limites RGB, a compressão reduz o vetor de croma inteiro em torno de T. Se a ocupação máxima q ultrapassar 0,90, o destino é 0,90 + 0,10(q − 0,90)/(q − 0,80).

### LUT importada

A escolha de entrada e saída vale globalmente para as LUTs importadas. Troque-a ao carregar uma LUT com outra especificação. O formato .cube nem sempre informa o espaço esperado.

- **Padrão do Kitsu** mantém a interpretação anterior do arquivo. A opção explícita Linear usa a transferência sRGB exata para entrar e sair do domínio linear.
- **sRGB**, **Rec.709** e **Linear** assumem entrada e saída no mesmo domínio.
- **K-Log → Rec.709** e **K-Log 2 → Rec.709** preparam sinal Log para uma LUT que já devolve Rec.709. Essa transformação a partir de SDR não recupera altas luzes perdidas no ISP.
- **Fidelidade à LUT importada** ignora a matriz e o tratamento tonal global nessa rota. Continuam ativos os ajustes de domínio, intensidade e o restante do filme escolhido. Para comparar a LUT sozinha, use 100% e neutralize os demais efeitos.

## K-Log 2

Para uma entrada linear x entre 0 e 1, a função é L(x) = ln(1 + 44x) / ln(45). A inversa é x = (45^L − 1) / 44. Com a reserva de um ponto de exposição, 18% de cinza corresponde a x = 0,09 e L = 0,420685. A função é monotônica e redistribui os códigos disponíveis. Não aumenta a faixa dinâmica do sensor. A versão de vídeo Log continua em 8 bits.

No monitor corrigido, a saída de referência usa 2x, ombro a partir de 0,90 e transferência Rec.709. A correção de monitor não entra na gravação. A LUT 33³ reproduz essa conversão e conserva a matriz criativa já gravada. Sua ordem é vermelho rápido, verde intermediário e azul lento. Em 65.536 amostras escalares o erro máximo de interpolação foi 1,30 nível ou menos em 255.

## Teste recomendado no POCO C65

1. Com tripé e luz constante, fotografe uma carta neutra, uma pele e um objeto vermelho. Faça o par desligado e K-Natural, depois K-Soft e K-Dense. Compare sombras, brancos, matiz e resolução do JPEG salvo.
2. Faça um clipe de 15 segundos em 720p e outro em 1080p a 24 fps. Repita com o Steady. Confira duração, movimento do primeiro ao último quadro, áudio e calor. O custo da GPU não foi medido no C65.
3. Grave dois clipes híbridos com cartão cinza, um em cada curva Log. Confira o prefixo. Aplique a LUT correspondente uma vez e compare com o monitor corrigido.
4. Repita com luz natural e luz quente. Para medir fidelidade, use uma carta com valores de referência sob iluminação controlada. Uma comparação de preferência estética não mede ΔE00.

## Limites e reprodução

Esta é uma interpretação criativa própria, sem os perfis proprietários da Hasselblad. A matriz é genérica. Ainda não há calibração ColorChecker por lente, definição de gamut KWG independente ou estabilização temporal própria do balanço de branco. A base SDR depende da resposta do ISP. A precisão de cor física, a estabilidade da câmera e o desempenho em celulares permanecem pendentes de teste real.

A rota JPEG comum usa uma imagem mutável e blocos de até 768 × 768 pixels, preservando as dimensões de entrada. A decodificação ainda requer memória para a foto completa. Se a aplicação de cor falhar, o app tenta salvar a foto sem o efeito e avisa na tela.

Para recompilar, abra a raiz FoxyCam com Android SDK 36, Build Tools 35 e JDK compatível com Gradle 8.11.1. As quatro bibliotecas nativas do Kitsu 6 acompanham o projeto.

```sh
./gradlew -PkncsLab -Prust=false :app:assembleDebug :app:testDebugUnitTest
python3 tools/kncs/natural.py
python3 tools/kncs/cube.py
python3 tools/kncs/check_gl.py
```

O teste gráfico requer Linux, EGL Mesa, GLES e NumPy. O teste Android usa Robolectric API 35. A simulação não acessa uma câmera real.

## Verificação desta versão

- Gradle gerou o APK de teste com assinatura v2 verificada e alinhamento de 16 KB conferido.
- Os 13 testes Android passaram. A versão 1.2 verifica também adaptação gradual, metadados ausentes e reinício da medição. Eles cobrem painel, seletores, pausa em HDR, retorno a SDR, tabela Log, neutros da matriz e regressões de interface, galeria e controle de gravação.
- No Mesa llvmpipe, 13 combinações de shaders compilaram e vincularam. As cinco curvas mantiveram a rampa de cinza neutra e monotônica. O caminho por textura 2D e a referência sintética diferiram em até um código de 8 bits no teste. A orientação da textura foi conferida. Nas cinco curvas, o teste verifica o lado esquerdo contra a entrada e o direito contra a cor integral. Também verifica a linha central e a restauração ao fechar a comparação. O aplicativo completo com sensor e encoder reais continua sem validação física.
