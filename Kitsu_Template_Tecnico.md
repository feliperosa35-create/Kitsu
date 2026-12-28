# Kitsu Camera — Template: Predefinições e Livre

**Histórico da prévia 1.8.4-preview.2**, versionCode 108. ID de teste: `io.github.feliperosa35_create.kitsu.templatefree`; Android 10+ (API 29). Nome no Android: Kitsu Camera; marca interna K I T S U. Código próprio GPL-3.0-only; demais licenças e créditos preservados. Base: estável 1.8.3 e prévia Template anterior. A prévia não foi publicada; veja a validação da versão estável ao final.

## O que mudou

O editor tem duas entradas visíveis, **Predefinições** e **Livre**, diretamente em Analógico → Template e no cabeçalho do editor. A prioridade das predefinições é a fotografia: fundos neutros e disposição das imagens, em vez de enfeites dominantes. Os oito modelos criativos anteriores permanecem disponíveis em seção separada. Todas as geometrias e elementos gráficos foram desenhados no próprio código; não há imagens, marcas, interfaces proprietárias ou fotografias de demonstração incorporadas.

| Predefinição fotográfica | Fotos | Páginas | Composição |
|---|---:|---:|---|
| Duas colunas | 2 | 1 | Dois retratos lado a lado |
| Duas linhas | 2 | 1 | Dois recortes horizontais |
| Grade 2 × 2 | 4 | 1 | Quatro regiões iguais |
| Três colunas | 3 | 1 | Três recortes verticais |
| Três linhas | 3 | 1 | Três recortes horizontais |
| Divisão | 3 | 1 | Uma foto grande e duas menores |
| Mosaico | 4 | 1 | Grade assimétrica |
| Sequência vertical | 3 | 1 | Fotos justapostas verticalmente |
| Sequência larga | 5 | 2 | Faixas atravessando o corte |
| Galeria | 3 | 2 | Fotografias com molduras e respiro |
| Sobreposição | 4 | 2 | Fundo fotográfico e três quadros |
| Retrato em camadas | 2 | 1 | Fundo fotográfico e retrato |
| Faixa fotográfica | 6 | 3 | Fundo contínuo e cinco recortes |
| Tríptico | 3 | 3 | Fotos grandes em panorama contínuo |
| Grade contínua | 12 | 3 | Grade repetida entre páginas |

Modelos criativos preservados: Solaris, Fotograma, Editorial, Memórias, Caos, Minimal, Diário e Contato. Total: 23 opções.

## Fluxo Livre

1. Abra **Analógico → Template → Livre**. Começa vazio, sem imagens obrigatórias. Há um rascunho independente das predefinições.
2. Toque **Páginas** (1 a 4). Cada página é 4:5. A opção **Todas** mostra o panorama e as linhas de corte; os números abrem uma página em detalhe.
3. Toque **+ Quadro** e no ponto do canvas onde deseja um novo quadrado. Arraste-o para mover, use o pequeno puxador no canto inferior direito ou dois dedos para redimensionar. Ao tocar **Formato**, escolha 1:1, 4:5, 3:2, 9:16 ou página inteira; o puxador permite proporções livres. **Moldura** alterna espessura e **Girar 15°** gira o quadro. **Para trás / Para frente** alteram ordem de desenho. O máximo é 12 quadros.
4. Use **Fundo** para adicionar uma região fotográfica do tamanho de toda a composição, abaixo das demais. Ela é preenchida posteriormente como qualquer quadro. **Paleta do fundo** alterna claro, grafite e bege. Também é possível ocupar uma região com uma foto sem moldura.
5. Toque **Preencher fotos**. A geometria deixa de responder ao arrasto; agora o toque seleciona o quadro e o arrasto/pinça atua no recorte da foto. Use **Adicionar fotos** para importação múltipla, **Trocar foto**, **Reordenar**, **Cor geral / da foto** e recorte.
6. **Fotografar** retorna à câmera real do Kitsu, preservando o rascunho e o quadro selecionado. Ao salvar o JPEG (ou selfie HDR processada), a URI preenche o quadro. A referência HDR é ignorada. O editor volta automaticamente quando o pipeline está ocioso e a Activity está visível; seleciona o próximo quadro vazio depois do capturado. Se a câmera continuar ocupada ou o app estiver em segundo plano, a foto continua no rascunho e **Continuar** permite retomar manualmente. A captura usa o arquivo JPEG completo; o enquadramento na região é feito no editor, não há imposição de aspect ratio ao sensor.
7. Toque **Montar quadros** novamente caso deseje mudar a composição após fotografar. A foto acompanha a sua região ao mover uma camada; trocar fotos muda somente o conteúdo dos quadros.
8. **Prévia** oculta guias de edição, contorno de seleção e puxadores. Preencha todos os quadros para exportar. As páginas são recortes de uma única composição, salvo como JPEG numerado em Pictures/Kitsu Templates.

Cada grupo mantém um rascunho, não uma biblioteca ilimitada de projetos personalizados. Trocar uma predefinição que contenha fotos pede confirmação e não apaga a composição Livre. Remover quadros não apaga os arquivos originais. Para reduzir páginas, primeiro mova os quadros para que caibam nas páginas restantes.

## Implementação e matemática

- **TemplateModel.kt**: catálogo de geometria original; `TemplateDraft` tem geometria livre serializável, fotos alinhadas por índice, páginas, rotação, camadas e paletas. Os limites são 1–4 páginas e 12 quadros, dimensões mínimas de 0,12 unidades. As coordenadas são independentes da resolução. Cada página mede 1 × 1,25; o canvas completo mede N × 1,25.
- **Transformação de quadro:** posição inicial (x,y), largura w, altura h, rotação t ao redor do centro. O arrasto altera x,y em unidades do canvas. Redimensionar mantém o centro, altera w,h e limita o retângulo sem rotação ao canvas. A rotação é aplicada posteriormente na renderização, podendo recortar a moldura nas bordas; isso é intencional. A ordem da lista determina o desenho de trás para frente. Ao mudar uma camada, a foto correspondente acompanha a geometria.
- **Seleção:** converte a posição de toque para coordenadas do canvas, aplica rotação inversa e testa o retângulo do quadro. Em sobreposições, a região superior recebe o toque; as setas permitem escolher as regiões ocultas. O puxador é desenhado na extremidade local inferior direita. Pinça escala o quadro ou a foto conforme a etapa.
- **Recorte:** depois de uma rotação de 90° da imagem, para dimensões efetivas da foto Sx,Sy e região W,H, escala = max(W/Sx,H/Sy) × zoom (1–3×). O deslocamento por eixo é limitado a ±max(0,(escala × S − dimensão da região)/2). Assim o pan não revela borda vazia. A geometria da região não é alterada nessa etapa.
- **TemplateDraftStore.kt:** dois JSONs internos AtomicFile, com permissões persistentes do seletor Android, números finitos/sanitizados e limites de quantidade. A troca de uma categoria não elimina o outro rascunho. Permissões são liberadas apenas quando a referência não aparece em nenhum dos dois rascunhos.
- **TemplateActivity.kt:** editor separado da Activity Camera2. Modo Montar, modo Preencher, galeria visual e prévia limpa, sem mudanças em shaders de vídeo. O estado de atividade salva seleção e modo; o rascunho é persistido após gestos concluídos.
- **TemplateRender.kt:** Canvas/Skia na CPU (não Vulkan). Renderiza o mesmo espaço global e desenha o recorte de cada página. Imagens de fundo e quadros podem cruzar cortes; não há reencaixe independente entre páginas. A prévia limpa e o export não incluem guias nem numeração de seleção; os números e sinais de mais aparecem apenas em espaços ainda vazios, que não são exportáveis.
- **Cor:** reutiliza `FilmGrades.lut` e `LutSampler.map` trilinear já existentes; Rust/JNI quando o bloco atinge pelo menos 16.384 pixels, Kotlin quando necessário. Não reproduz efeitos completos dos shaders, texturas, grão ou halation do motor de vídeo. O restante dos motores nativos/câmera é preservado.
- **Memória:** decodificação de miniaturas em worker único, lado maior até 480 px, cache URI + cor; o ajuste de posição e de recorte não exige decodificar novamente. Exportação sRGB, JPEG 95, fontes decodificadas até 2160 ou 3072 px (alta resolução), uma fonte por vez; no carrossel, uma página de saída por vez. O tamanho real da textura depende da resolução de origem e do zoom. MediaStore usa IS_PENDING até concluir e tenta desfazer a operação em falha tratada. Não modifica originais, não usa rede nem pede permissão geral da galeria.

| Exportação | Resolução |
|---|---|
| JPEG/carrossel normal | 1080 × 1350 por página |
| Carrossel alta resolução | 2160 × 2700 por página |
| Imagem única contínua | N × 1080 de largura, 1350 de altura (até 4320 × 1350) |

A página normal ARGB ocupa ~5,56 MiB; a de alta resolução ~22,25 MiB, além da fonte e do cache. Recomenda-se 1080 no primeiro teste do POCO C65. A exportação pode exigir mais tempo com fundos que atravessam muitas páginas: a fonte é redesenhada no recorte de cada página, para manter a memória limitada.

## Compatibilidade, distribuição e teste da prévia (histórico)

O pacote de teste tem um identificador novo, separado tanto da estável quanto da prévia anterior. O nome exibido permanece Kitsu Camera. Não usa chave de produção e não altera nenhuma instalação existente; rascunhos não são migrados automaticamente entre IDs. Uma futura publicação estável deve ser recompilada sem `-PtemplatePreview` e assinada com a chave original do mantenedor. A preferência antiga de efeito ao vivo permanece neutra, pois foi substituída por Template.

Teste no aparelho:
- abrir uma grade simples, uma sequência e uma composição com fundo fotográfico;
- criar duas páginas Livre; adicionar, mover, dimensionar, girar, reordenar, excluir e atravessar o corte com um quadro; conferir prévia limpa;
- preencher as regiões por captura e importação, confirmar retorno ao editor após foto JPEG e selfie HDR; cancelar uma captura reabrindo Template;
- aplicar cor, mudar recorte, voltar a Montar, exportar em 1080 e comparar o panorama ao conjunto de páginas;
- alternar Predefinições/Livre e fechar/reabrir app, conferindo os dois rascunhos;
- testar filmagem/Foto/Selfie e LUT na câmera depois do editor. Não confundir compilação de software com validação de hardware, gestos, qualidade visual ou latência.

## Validação da entrega — 28/12/2026

- Gradle release otimizado (R8 e shrinkResources), lint vital: **BUILD SUCCESSFUL**.
- 17 testes JVM aprovados: 7 TemplateModelTest (23 modelos, crop, hit/rotação, importação/herança, movimento/redimensionamento/camada, limites, cruzamento e puxador); 3 TranslationCatalogTest; 4 SelfieHdrPolicyTest; 3 SelfieHdrBuffersTest.
- Testes Android TemplateIntegrationTest e FilmSelectionTest compilados, mas não executados: SDK instrumentado Robolectric e dispositivo físico não disponíveis.
- Fontes Rust conferidas em relação à estável, sem alterações. APK contém os quatro ABIs ARM64, ARMv7, x86_64 e x86. Alinhamento e assinatura APK verificados, pacote e versão confirmados.
- APK SHA-256: `c3cfba6d5c84617d7c1d4c71053c3404d3dddd253cbe1b0561b7fbdeba35944d`
- Certificado SHA-256 (teste descartável): `7335922ce6aa040daeb4fb4066761df322493196a06d0f7b9d398e106aec9651`
- Sem publicação no GitHub. É necessário validar captura e interação em aparelho físico e assinar o futuro build de produção com a chave anterior.

## Publicação estável (28/12/2026)

A [versão estável 1.8.4 (108)](https://github.com/feliperosa35-create/Kitsu/releases/tag/v1.8.4) foi compilada sem templatePreview, com ID `io.github.feliperosa35_create.kitsu` e certificado de produção original. O mantenedor assinou localmente e confirmou a atualização da 1.8.3 sem desinstalar. Build release, lintVital e 26 testes JVM focados passaram; as 563 entradas originais do APK assinado correspondem byte a byte ao build sem assinatura. Os hashes públicos dos quatro ativos da release conferem com os arquivos enviados. Outros aparelhos ainda precisam de validação. Commit da versão: `fcf7c608a4310337b374ddb89669f25482a1f83e`. A chave privada permanece com o mantenedor.
