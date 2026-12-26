# Motor de Cinema (Analógico → Filme)

14 looks novos (nome começa com **Cine**), logo depois dos 37 looks de cor, mais 3 molduras de cinema e uma interpolação de LUT melhor.
Prévia: `docs/cinema_previa.png`.

## O que muda

**1. `CineGrade.kt`: um motor de look, não um filtro de cor.** Reproduz, na ordem do filme, o que faz um quadro parecer cinema:

1. luz linear, exposição e balanço de branco;
2. acoplamento de corantes: mistura leve entre canais, preserva cinzas;
3. curva de filme **por canal**, em stops: pé e ombro exponenciais, contraste e deslocamento por canal. O cross-over faz sombras e luzes
   ganharem matizes diferentes sem tinta artificial. O branco de entrada cai em `wmax` e os realces rolam para branco quente em vez de estourar;
4. OKLab: croma em função da luz (cor rica nos meios-tons, realces caminham para o branco), **densidade** (cor saturada escurece, como corante
   subtrativo), faixas de matiz com **proteção de pele**;
5. tons separados discretos, compressão de gamut em L e matiz constantes e bleach bypass opcional.

Os looks: Blockbuster, Print Quente, Tungstênio 500, Noir Prata, Bleach, Western, Nórdico, Neon Noir, Épico Verde, Drama Suave, Sci-Fi Frio,
Thriller Verde, Verão Dourado, P&B Película. Cada um já traz grão, halação e brilho próprios (os mesmos controles do filme).
Para criar o seu, copie um `CineLook` e mude os números (comentados na classe). O app gera a LUT 33³ em segundo plano, como nas outras.

**2. Interpolação tetraédrica no shader (`FilmShader.applyLut`).** A LUT passa a ser lida sem filtro e interpolada no shader em 4 nós
(antes, 8 nós por trilinear). Em LUTs com sombras e luzes de cores diferentes, o desvio de cor nos **cinzas** cai cerca de 4,5 vezes
(medido: 0,0099 → 0,0022). Vale para todas as LUTs, inclusive as .cube importadas.

**3. Molduras de cinema** (aba Moldura): Cinema Scope 2.39, Widescreen 1.85 e Cinema 2:1. A foto sai **recortada** nessa proporção.
No visor e no vídeo as barras pretas são gravadas no arquivo. A imagem é recortada no centro, nunca esticada.

**4. .cube 1D.** Arquivos com `LUT_1D_SIZE` agora são aceitos (viram uma LUT 3D de 33 pontos). Antes davam erro.

**5. Exportar para outros apps.** `CineGrade.toCube(CineGrade.BLOCKBUSTER, 65)` devolve um .cube 65³ (entrada e saída sRGB) para
Resolve, Premiere ou Lightroom. Ainda não há botão na interface.

## Arquivos

Novo: `CineGrade.kt`, `tools/cine/*`, `docs/CINEMA.md`.
Alterados: `FilmGrades.kt` (`Grade.cine`, delegação em `build`), `FilmLook.kt` (14 filmes, `GRADED_COUNT` 37 → 51, 3 molduras,
`scopeAspect`), `FilmShader.kt` (tetraédrica, barras), `FilmGl.kt` (LUT sem filtro, tamanho da foto com barras), `FilmLut.kt` (1D).
A escolha salva é migrada pelo mecanismo `gradedCount` que já existia.

## Verificado aqui, e o que falta

- Verificado: `CineGrade.kt` compila e roda; as 14 LUTs são monotônicas no eixo cinza; o resultado em Kotlin bate com o protótipo (diferença
  máxima 0,0004 em 126 pontos); .cube 65 exportado e relido dá a mesma LUT 33 (±1/255); o fragment shader completo passa no glslangValidator
  (GLSL ES 1.00, 6 e 12 amostras); a interpolação tetraédrica foi reproduzida em Python e medida contra a função exata
  (imagens reais: erro médio ≈ 0,0015; o pior caso são azuis e violetas muito saturados perto do limite do gamut).
- **Não verificado: build do Android e execução em aparelho** (sem SDK aqui). Compile com `./gradlew.bat :app:assembleDebug -Prust=false`
  e confira no aparelho: troca de looks, foto com moldura 2.39, gravação com barras, LUT importada.
- Teste local do motor: `tools/cine/Test-Cine.sh` (Kotlin CLI 1.9 + JDK 17).

## Limite que nenhuma LUT resolve

O sensor entrega ao app uma imagem SDR já tonalizada pelo ISP do celular. O motor suaviza o ombro, mas não recupera realce estourado.
Para o máximo de latitude, grave em **K-Log** e use uma LUT de log. Um passo natural seguinte é uma cadeia K-Log → Cine (entrada em log,
saída com o mesmo motor).
