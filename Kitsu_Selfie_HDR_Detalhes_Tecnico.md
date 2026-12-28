# Kitsu Camera — detalhe e textura no HDR
## Candidata 1.8.3 (testada em 1.8.3-preview.4)

Base: revisão de memória 1.8.3-preview.3 (seleção de até 12 quadros, NV21 nativo, proxies preparados na captura e limites de temperatura/memória). Identidade visual e nome de instalação **Kitsu Camera**, marca interna K I T S U. A versão de teste usa pacote isolado `io.github.feliperosa35_create.kitsu.selfiehdrdetail` (versionCode 107), assinatura descartável e não substitui a estável ou a prévia anterior. A prévia não foi publicada. O mantenedor aprovou a publicação do código desta revisão; a distribuição estável depende do novo APK de produção assinado com a chave original e do teste de atualização.

## 1. Filtro espacial orientado por apoio efetivo

Para cada posição, preservamos os pesos reais da fusão robusta, incluindo a referência, após rejeição fotométrica, confiança de alinhamento e atenuação de descontinuidades de movimento:

`N_eff = (Σ w_i)^2 / Σ(w_i²)`

É o número efetivo de observações independentes igualmente ponderadas (estimativa de apoio, não quantidade literal nem garantia de independência estatística). Com uma referência e 11 extras quase rejeitados, N_eff permanece perto de 1, mesmo quando 12 quadros foram entregues. O peso de referência é 160; cada extra tem peso de 0 a 256. O cálculo usa aritmética inteira Q8.

O mapa tem células de 16×16 pixels e amostra o peso real a cada 4×4 pixels, em mapas separados de luminância e crominância. A agregação divide pela quantidade real de posições, inclusive nas células parciais da borda. A interpolação bilinear entre centros evita degraus de intensidade no filtro. Nenhum mapa de ponto flutuante em resolução integral é criado.

| N_eff | Escala relativa do filtro Y antes dos limites de ruído/borda |
|---:|---:|
| 1 | 100% |
| 2 | 68,75% |
| 3 | 43,75% |
| 4 | 29,69% |
| 5 | 20,31% |
| 6 | 14,84% |
| 7 | 10,94% |
| 8 | 7,81% |
| 9 | 7,03% |
| 10–12 | 6,25% |

Interpolamos os intervalos intermediários. O MAD residual da imagem fundida e o MAD da referência ajustam o nível de ruído local; regiões com pouca fusão não herdam exclusivamente o baixo nível de ruído global de uma rajada bem sucedida. Os filtros de duas escalas continuam guiados por bordas. Em VU há piso de 12,5% de força relativa para não abandonar a proteção contra manchas cromáticas. Estes valores multiplicam a força do filtro, não representam porcentagem de ruído removido. A curva de tom e a referência original foram preservadas. Onde a fusão ainda é boa, algum ruído residual pode ficar mais visível em troca de textura.

## 2. Reconstrução bicúbica da luminância

Aplicamos Catmull–Rom, a = −0,5, kernel cúbico separável com pesos Q7 para as fases 0, 1/4, 1/2 e 3/4. A estimativa de deslocamento continua refinada a 1/4 de pixel.

| Fase | Pesos Q7 (soma = 128) |
|---|---|
| 0 | [0, 128, 0, 0] |
| 1/4 | [−9, 111, 29, −3] |
| 1/2 | [−8, 72, 72, −8] |
| 3/4 | [−3, 29, 111, −9] |

O filtro lê um pixel no deslocamento inteiro, quatro amostras quando só um eixo é fracionário e até 16 quando os dois são fracionários. O cálculo é inteiro; no limite da imagem, usa a via bilinear já validada. Limitamos o resultado ao mínimo e máximo da vizinhança 2×2 imediata para evitar halos/overshoot. Essa proteção é conservadora e pode reduzir parte da vantagem da bicúbica em picos muito finos. Crominância NV21 e sua guia Y continuam bilineares para limitar custo e evitar criar falsa cor. A malha de SAD mantém o caminho NEON ARM64 já existente; a bicúbica nova é escalar inteira, não Vulkan.

## 3. Redução de ruído antes da fusão (Camera2)

A opção do HDR passa a depender do total planejado, não do ISO:

- 1 ou 2 quadros: FAST, quando anunciado; se não houver FAST, MINIMAL ou OFF.
- 3 ou mais: OFF quando essa opção está selecionada; caso contrário, MINIMAL, depois OFF. Não solicitamos FAST como escolha automática para rajadas longas. Se só houver modos incompatíveis, não há substituição forçada; o driver pode manter seu padrão.
- Se captureBurst for recusado, a nova solicitação de um quadro tenta FAST quando suportado.
- O HDR controla esse parâmetro apenas no pedido de captura; não altera o valor armazenado da aba Cor nem o comportamento fora do HDR. Uma rajada iniciada com 3+ quadros mas interrompida já durante a aquisição mantém o modo do pedido original; o filtro espacial adaptativo cobre a falta de apoio.

O painel mostra NR req (pedido Camera2) e NR result (modo que o CaptureResult informou, quando disponível). A câmera pode não cumprir integralmente o pedido; OFF não significa acesso RAW nem ausência de todas as intervenções do ISP.

## 4. Alinhamento da região do rosto

O fundo mantém a grade de 64×64. Dentro da caixa facial detectada (ou região central padrão se não houver detecção), usamos suporte nominal de 32×32 (amostras de −15 a +15) com passo 16 px, isto é, 50% de sobreposição linear dos blocos. A grade grosseira/pose global fornece a semente. Cada bloco refina em passos 4, 2 e 1, ajusta a fase subpixel e mantém a verificação de ida e volta e o limiar de resíduos.

Para cada célula de síntese de 16×16, os quatro blocos sobrepostos participam. Escolhemos o grupo de fluxos compatíveis com uma estimativa dominante, escolhida pelo melhor apoio, descartando outros deslocamentos. O peso é a soma da confiança dos vizinhos aceitos dividida por quatro; deslocamentos incompatíveis reduzem apoio, em vez de serem misturados. O fluxo é interpolado em aritmética de quarto de pixel. Onde a estimativa muda bruscamente, suavizamos a confiança na fronteira, inclusive na transição rosto/fundo. A validação de cada pixel na fusão continua ativa.

A sobreposição é de patches e estimativas de movimento, não quatro renderizações bicúbicas da mesma saída. Assim é possível melhorar o rastreamento local de olhos, boca e pequenas expressões sem multiplicar o custo por quatro. Não há detecção de pontos anatômicos específica; o refinamento vale para toda a região facial.

## 5. Custo e limites

- Mantida uma única cópia NV21 nativa por fonte, com liberação antes de JPEG/EXIF e a mesma política anterior de temperatura.
- Reserva estimada de trabalho nativo passa de 16 MiB + 4F para 16 MiB + 5F (F = bytes de uma imagem NV21); com ampliação, de 6F para 7F. Isso acomoda as malhas faciais e mapas compactos. Ainda permite 12 em cenários comuns de 5 MP com memória suficiente; não garante o número no aparelho.
- Malhas de alinhamento são liberadas antes do denoise espacial e do tone mapping.
- Mapas de apoio finais têm cerca de 2 bytes a cada 16×16 pixels por canal; acumulação temporária usa contadores de 32 bits. Para 5 MP, os dois mapas finais somam aproximadamente 76 KiB, além dos acumuladores temporários e malhas.
- O custo maior fica no processamento após a captura. Não modificamos o motor de vídeo, o Analógico ou o Steady.

## 6. Validação sintética (host)

- 73 testes Rust aprovados, 0 falharam, 5 ignorados (o benchmark de 8 MP foi executado separadamente).
- Em padrão analítico de frequência espacial média, erro quadrático acumulado de interpolação: 14.136,2 bilinear; 1.497,0 bicúbica limitada (89,4% menor **somente naquele padrão sintético**, não indica percentual de melhora em fotos reais). Testes também verificam rampa linear, bordas e ausência de overshoot.
- O mapa de apoio passou nos testes de rajada efetiva, extras quase sem peso, bordas parciais e interpolação. Num padrão de teste idêntico em duas regiões com apoio alto/baixo, o filtro Y modificou a região bem apoiada em 0 unidades de diferença absoluta acumulada e a região sem apoio em 6.280 unidades; isso demonstra adaptação espacial, não mede qualidade fotográfica.
- Teste de fluxo local recuperou deslocamento de 3 px em X e −2 px em Y dentro de uma região com fundo estático; outro teste comprovou que fluxos incompatíveis não são misturados.
- No teste sintético de 12 quadros ruidosos, 12 úteis e 100% de cobertura, desvio-padrão de luminância de uma região escura caiu de 10,51 para 5,01, com realces e cor verificados.
- JNI host: três rajadas de 12 quadros, igualdade de pixels e estatísticas entre o caminho direto e a cópia JNI (ambos usando o motor novo), com e sem proxy preparado; verificação de entradas e teto de buffers aprovada.
- Benchmark sintético de 8 MP, 5 quadros e 3 threads no host: revisão anterior ~0,33 s; atual ~0,77 s, uma execução por versão em momentos distintos, uma durante outras tarefas de build. São tempos indicativos, não uma comparação controlada nem medição no POCO C65. A nova qualidade tem custo real e deve ser testada no celular antes de publicar.

### Compilação e validação Android

- Gradle assembleRelease e lintVitalRelease concluídos com sucesso.
- 10 testes JVM específicos passaram (4 de política HDR, 3 de empacotamento, 3 de tradução). Na suíte ampliada, 27 de 45 passaram; os outros 18 falharam antes da execução da lógica dos testes, por `UnknownHostException` na busca da dependência Android do Robolectric. O ambiente não tinha a dependência em cache. Eles não constituem validação funcional nem demonstram regressão do código novo.
- APK assinado para teste; `apksigner verify` e alinhamento ZIP de 16 KiB verificados. Quatro arquiteturas: arm64-v8a, armeabi-v7a, x86, x86_64, com os símbolos JNI do HDR direto e anterior, preparação, alocação e liberação presentes em cada uma.
- SHA-256 do APK: `9093828413bc7ce47adf545491271577f6938e182a1643b8eff78217c3f8422b`.
- Não executamos o APK em Android físico ou emulador com câmera nesta sessão.

## 7. Teste sugerido no celular

1. Instale sem remover a estável e/ou a prévia de memória. Ative Kitsu Selfie, selecione Máxima qualidade, HDR e resolução automática/original.
2. Faça fotos de 2, 6 e 12 quadros com o aparelho frio, em boa luz e luz baixa; preserve a referência opcional. Na aba Selfie, confira limite, recebidos, úteis, NR req e NR result.
3. Fotografe olhos, sobrancelhas, cabelo, barba e tecido de textura média. Compare a nova imagem com a revisão de memória; observe ruído residual, detalhes, naturalidade da pele, halos e duplicação de contornos.
4. Repita com um pequeno movimento do rosto durante a rajada, e cronometre do toque de captura até a foto salva. Confirme que o app não fecha ou congela em capturas sucessivas.
5. O mantenedor aprovou a publicação do código. Antes de publicar a release estável, assine o APK de produção, confirme atualização direta sobre a 1.8.2 e valide a captura HDR.

## English summary

Local effective temporal support now controls spatial luma and chroma denoising. Quarter-pixel luminance warping uses bounded Catmull–Rom bicubic interpolation. Facial flow is refined with nominal 32×32 overlapping patches at 16 px spacing; inconsistent neighboring motion reduces confidence. The Camera2 HDR request uses FAST for short bursts only when supported, and MINIMAL/OFF for longer bursts. The existing direct Rust buffers and thermal/camera safeguards remain. The maintainer approved publication of the source. The production APK still requires the original signing key and real-device upgrade and HDR validation. The isolated preview is not an official update.
