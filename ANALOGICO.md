# Aba "Analógico" — histórico do motor

> Na prévia 1.8.4, a categoria Efeito descrita abaixo foi substituída por Template. Os shaders antigos permanecem no código, mas o seletor não é exposto e a preferência antiga é zerada. Veja [Template](Kitsu_Template_Tecnico.md). As descrições abaixo são históricas.

Arquivos novos em `app/src/main/java/com/example/procam/`:
- `FilmShader.kt`  shader GLSL único (visor, foto revelada e vídeo)
- `FilmLook.kt`    catálogo: 7 câmeras, 7 lentes, 63 filmes, 7 molduras, 10 efeitos (valores editáveis)
- `FilmLut.kt`     leitor de LUT .cube (3D) e armazenamento das LUTs importadas
- `FilmGrades.kt` 37 looks com LUT 3D gerada no app (Golden Hour ... Eternal Sunshine); curvas e cores editáveis
- `FilmGl.kt`      FilmView (visor OpenGL + saída para o codificador) e FilmProcessor (revela o JPEG)
- `FilmUi.kt`      painel Câmera / Lente / Filme / Moldura / Efeito + força + FOTO/VÍDEO

Alterados: `MainActivity.kt` (modo 3 = ANALÓGICO, botão FILME na aba Vídeo, seletor de LUT) e `res/layout/activity_main.xml`.

## Molduras
Instantânea clássica, Instantânea compacta, Quadrado 1:1, Quadrado com borda, Borda fina, Negativo 35mm.
- Foto: o arquivo salvo é o cartão inteiro (ex.: Instantânea clássica tem proporção 88x107).
- Visor e vídeo: o cartão aparece centralizado sobre fundo escuro, com sombra.

## Efeitos
Pele suave, Clareza, Noite, Documento (ignora o filme), Miniatura, VHS (com "PLAY"), Glitch, Espelho, Pixel.

## 8 mm vintage
Câmera "8 mm vintage" + filmes "8 mm vintage Quente" e "8 mm vintage Desbotado". Cantos arredondados (janela do projetor), grão pesado,
riscos e poeira. No **vídeo**: o quadro treme (gate weave), a luz cintila e o vazamento de luz pulsa (~18 quadros/s).
Na foto fica fixo, para o que se vê ser o que sai.

## Meu LUT e os 37 presets de cor
Na primeira abertura sem preferências, câmera e lente simuladas começam desligadas. Escolhas salvas continuam valendo.
Para avaliar só a cor, desligue câmera, lente e efeitos e deixe a força em 100%.
Durante o arraste, a prévia adapta a resolução ao aparelho. Ao soltar, o Meu LUT usa 33 pontos por eixo,
assim como o seletor de cor e a exportação. Se a tabela ainda estiver em processamento ao tocar em gravar,
aguarde a atualização no visor e toque novamente.
Os 37 presets usam curvas individuais de luminosidade em OKLab, com proteção gradual de neutros e tons de pele.
A força de 100% aplica a tabela completa. A 50%, o shader mistura a imagem de entrada com a saída do filme em partes iguais.
Essa calibração não altera receitas do Meu LUT nem tabelas importadas.

## LUT (.cube)
Aba ANALÓGICO > FILME > "+ LUT": escolha um arquivo .cube (LUT 3D). Ela aparece no visor na hora, vale em foto e vídeo, e fica
salva no app. Segure o cartão da LUT para remover. O controle FORÇA regula a intensidade. LUTs de 65 pontos são reduzidas
para 33. LUT 1D e LUTs de câmera (log, ex.: S-Log) não são suportadas: o visor assume imagem normal (Rec.709/sRGB).

## Vídeo
- Aba ANALÓGICO: toque em "● FOTO / ● VÍDEO" (linha da FORÇA) para escolher o que o obturador faz.
- Aba VÍDEO: botão FILME (ao lado de 0.6x/1x/2x) liga o look na gravação.
- Câmera, lente, filme, moldura, efeito, LUT e 8 mm vintage passam pelo mesmo shader no visor e no codificador.
- Limites: sem HDR; até 4K/30 ou 1080p/60. Com LUT ativo e força acima de zero, o app avisa e impede o início da gravação se não puder aplicar a tabela.

## Gravar abaixo de 24 fps (ex.: 8 mm vintage a 18 fps)
O sensor do celular não aceita taxas tão baixas, então a câmera segue no fps do app (24/30/60) e a GPU deixa passar só os
quadros da grade escolhida, carimbando cada um com o horário ideal (1/fps). O arquivo sai com intervalo constante e o
codificador é configurado com a taxa final. O visor também roda nessa taxa, para você ver o ritmo ao filmar.
- Painel > aba FPS (só no vídeo): Automático (pelo estilo: 8 mm vintage = 18), Normal (igual ao app), 12, 15, 18 ou 24.
- Só vale com o filme ligado (aba Analógico em vídeo, ou botão FILME na aba Vídeo) e sempre abaixo do fps do app.
- Limite natural: a câmera não "aumenta" o fps; e o obturador continua o do app (1/30 no máximo a 30 fps).

## Liga/desliga por toque
No painel, tocar num item liga; tocar de novo no mesmo item desliga. Em Câmera, Lente e Filme "desligado" = neutro (sem vinheta,
brilho, grão ou cor daquele item); em Moldura e Efeito volta para "Sem moldura"/"Nenhum"; numa LUT volta ao filme escolhido; em FPS
volta para "Normal". As abas com algo ligado ficam com o texto mais claro. Com tudo desligado a imagem sai igual à original.

## Nova tela · Art Nouveau (v3, porta do protótipo Compose)
- **Paleta** (`values/colors.xml`): musgo #243026 (fundo), linho #F7F4EC, sálvia #84B082, ouro #C9AB72, carmesim #D64545.
- **Fontes** (Google Fonts, baixadas pelo provedor do Play Services): Cormorant Garamond (wordmark, modos, cena, contagem),
  JetBrains Mono (telemetria: res/fps, ISO/S/EV/WB, zoom), Plus Jakarta Sans (texto de interface).
- **Topo:** linha 1 = wordmark "FoxyCam" (itálico) + pílula de resolução/fps com fio de ouro; linha 2 = engrenagem, grade, peaking,
  histograma ... flash e seta de ajustes rápidos (grade, proporção, temporizador). Histograma à esquerda e "Cena + travar" à direita, logo abaixo.
- **Visor:** vinhetas, grão leve (`GrainView`, mais forte no Analógico) e filigranas nos 4 cantos (`filigree_tl/tr/bl/br`), sempre do tamanho da imagem.
- **Base:** miniatura (44dp), obturador com anel orbital girando (`OrbitRingView`, 28 s por volta; miolo sálvia, carmesim em Vídeo/Pro),
  botão de virar (44dp), abas de modo em Cormorant (ativa em itálico, com ponto sálvia/carmesim).
- **Sliders:** losango carmesim com contorno de linho sobre trilho em degradê ouro/linho/ouro (`seek_thumb_diamond`, `seek_track_gold`).
- **Toast:** pílula de vidro no topo (`tvToast`), entra deslizando e some em 1,7 s.
- **Painel Pro/ajustes:** musgo escuro com fio de ouro no topo; abas em Cormorant.
- O layout anterior continua em `docs/activity_main.antes_da_nova_tela.xml`.

## Cinema (v4)
14 looks "Cine …", molduras Cinema Scope 2.39 / Widescreen 1.85 / Cinema 2:1, LUT com interpolação tetraédrica e .cube 1D. Ver `docs/CINEMA.md`.
