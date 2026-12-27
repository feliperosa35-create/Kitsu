# Kitsu — otimização do fluxo de prévia

**Documentação histórica do motor otimizado, base da candidata estável 1.8.1 (105).** A variante isolada 1.8.1-test.4 (104) foi disponibilizada como pré-release; veja o novo documento de organização e assinatura definitiva para a instalação oficial. Nome exibido: Kitsu. Base: Kitsu 1.8.1 Preview 2 (motor original). Não é a arquitetura multirresolução, nem a variante experimental TUNED_SIMPLE. As fórmulas GLSL do motor original, os efeitos, os LUTs e a biblioteca nativa Rust existente foram mantidos. Não houve migração para Vulkan, nem alteração no código Rust/NEON.

## 1. Resolução do visor com Efeito ativo

O DirectLut original não aceita `p.fx != 0`. O shader integral, portanto, é necessário nas combinações em que não há um caminho rápido equivalente. Não foi criado outro shader nem modificado o critério original de elegibilidade do DirectLut.

A política nova limita **apenas o buffer EGL/SurfaceTexture do visor**, inclusive na foto ou no vídeo antes de REC, mesmo quando não há filme ou LUT. Quando o aparelho é identificado como GPU modesta (incluindo o POCO C65) ou BASIC, o teto por efeito é 330.000 pixels; nos demais, 520.000. Se há orçamento menor do caminho LUT ou Steady, prevalece o menor. Não há ampliação de buffer pequeno.

Se W e H são as dimensões do visor, e B o menor orçamento positivo, o fator de escala é

    s = min(1, sqrt(B/(W*H)))
    W' = max(1, floor(W*s))
    H' = max(1, floor(H*s))

Exemplo geométrico: um buffer 1080 × 1920 com 330.000 pixels de orçamento passa a aproximadamente 430 × 765, enquanto o arquivo selecionado continua em 1920 × 1080 (ou a resolução escolhida). Isso é uma redução de aproximadamente 84% dos fragmentos **da passada do visor neste exemplo**, não uma previsão de 84% de ganho de FPS nem de toda a carga da GPU.

O codificador usa uma superfície EGL separada, `encW/encH`, sem mudança nas dimensões, bitrate, codec ou FPS solicitados. A revelação da foto também permanece no caminho original. O visor perde nitidez, o que foi a compensação escolhida.

## 2. ADAPT assíncrono

Antes: uma amostra de até 96 pixels no lado maior era desenhada e lida imediatamente com glReadPixels. A leitura sincronizava o pipeline e as estatísticas de cena eram calculadas na interface.

Agora: `AsyncFilmSample` desenha a amostra de entrada da LUT com a mesma transformação, interpolação e orientação de antes em um FBO pequeno, lê para um Pixel Buffer Object (PBO) e cria uma fence. Em quadros seguintes, verifica a fence com timeout zero (glClientWaitSync). Só mapeia um PBO concluído, copia o Bitmap e entrega ao consumidor. A memória é limitada a um slot para a sonda e um slot independente para os monitores. Buffer/texture são reutilizados quando as dimensões não mudam. Não existe fila ilimitada de imagens atrasadas: pedidos ADAPT não sobrescrevem a sonda explícita do editor.

O cálculo de SceneStats vai para a thread kitsu-adapt. A aplicação da receita/suavização permanece na interface, com verificação de revisão, LUT, estado de câmera e REC. Ao gravar, o ajuste permanece congelado. A leitura pre-LUT exige o pequeno desenho extra: por isso não se promete eliminar todo o custo GPU. A leitura PBO ainda pode provocar trabalho de resolução do tile no driver.

Se GLES3/PBO falhar, são descartados os objetos defeituosos e a sonda recorre ao caminho antigo somente fora de REC. Isso mantém ADAPT e amostragem do editor funcionais em drivers antigos, embora com possível engasgo de compatibilidade.

## 3. Medidor, histograma, zebra, peaking e monitores

Na visualização GL, a amostra pequena vem de um blit reduzido do quadro já desenhado, antes do swap do visor. O flip vertical entrega as linhas na ordem esperada pelo Bitmap. A transferência FBO → PBO usa a mesma política de fence sem espera.

Na visualização sem GL (ou readback GL indisponível), é solicitado PixelCopy assíncrono na Surface do TextureView. O getPixels, as estatísticas e as máscaras são calculados em ioExec, não na thread da interface. Gerações e identificadores de pedido descartam quadros atrasados e mantêm só uma análise em andamento. A espera pela cópia tem watchdog, e uma Surface que rejeita PixelCopy tem intervalo de recuperação. Se a leitura não puder ser feita durante REC, perde-se a amostra, não se chama getBitmap sincronicamente para recuperá-la. Indicadores antigos são limpos após ausência de amostras válidas.

Compatibilidade: quando PixelCopy falha e o app não está gravando, há fallback legado com getBitmap no máximo uma vez por segundo. O alinhamento dos monitores e a disponibilidade de PixelCopy/GL blit precisam ser verificados com a câmera e o driver reais, inclusive selfie e mudança de orientação.

## 4. Preparação dos shaders antes de REC

Os programas completos continuam compilados na criação do contexto GL. Os programas DirectLut e LiveLut necessários ao visual em uso são preparados e armazenados enquanto o usuário usa a prévia de vídeo. O LITE relevante (externo ou Steady 2D) também é preparado fora do REC. Não se pré-compilam todas as combinações na abertura, o que seria caro em aparelhos modestos.

Em REC, DirectLut/LiveLut/LITE não compilam variantes novas: caso o programa correspondente ainda não exista, o renderer usa um programa integral já disponível. O caminho Steady, K-Log, a criação de outros recursos e os custos internos de compilação/posterior otimização do driver não são objeto dessa garantia. Trocar câmera ou LUT pode exigir recursos; teste essa interação também.

## 5. Tamanho fixo do visor por gravação

Ao anexar a superfície do codificador, escolhe-se uma dimensão inicial do visor e ela fica bloqueada até sair de REC. A política não faz setDefaultBufferSize no meio do take por mudança do nível do governador. Fora de REC, a dimensão volta a seguir a política normal.

O governador usa os níveis 0–2: o uniform uLod do arquivo fica em zero. Sob pressão pode reduzir a cadência do visor, nunca limitar a cadência do arquivo por essa regra; quando necessário e não há FX explícito, pode aproveitar o LITE original do visor. Com FX ativo, conserva-se o shader completo selecionado para o visor. A função VideoRates.previewDue usa os timestamps para espaçar apenas as passadas do visor (em 30 FPS, alvo de 15 FPS sob pressão). A capacidade da câmera/encoder de entregar FPS reais continua dependente de hardware, temperatura e complexidade do efeito; preservar qualidade pode resultar em menos quadros reais quando a GPU não sustenta a carga. Aviso de sobrecarga sugere reduzir FPS ou resolução no próximo take, em português e inglês.

O DirectLut e o LiveLut já possuíam aproximações em determinadas combinações: não foi modificada sua matemática nem inventada equivalência de todos os efeitos ópticos com o shader integral. Impedir cortes novos pelo governador não corrige aproximações preexistentes dos caminhos rápidos.

## 6. Cartões e miniaturas

FilmPanel mantém referências dos cartões da categoria aberta. Ao trocar um efeito, filme, câmera, moldura ou cadência, atualiza estilo/seleção dos cartões afetados e preserva os demais, inclusive o scroll quando aplicável. Mudança de categoria, importação/remoção de LUT, alteração de conteúdo e reconstrução necessária conservam a atualização completa. As abas só reaplicam estilo quando o estado muda.

FilmStrip mantém o LRU de miniaturas 80 × 80 entre aberturas, limitado por bytes: 2 MiB na GPU modesta e 4 MiB nas demais. A identidade da LUT/receita faz parte da chave; miniaturas são produzidas em worker para os itens visíveis e vizinhos. Ao destruir o painel, o cache é liberado. Não se lê o sensor para produzir miniaturas.

## 7. Como instalar

Release otimizado R8, Android 10+, quatro ABIs. ID privado de teste: io.github.feliperosa35_create.kitsu.analoglab, versionCode 104 e versão interna 1.8.1-test.4. Mesma chave de teste do APK anterior (versionCode 103), sem acesso à chave de produção. O APK pode atualizar essa instalação de teste sem substituir a oficial. Os dois ícones podem ter o mesmo nome Kitsu. Não há seletor do motor experimental nesta revisão porque ela usa o motor original. A variante anterior de teste foi publicada como pré-release; não confundir com o APK de produção 1.8.1 (105).

Compilação reproduzível do projeto (Java 17+ e SDK 36, com libs Rust precompiladas incluídas):

    gradlew.bat -PkitsuTest -Prust=false :app:assembleRelease

O release gerado por esse comando é sem assinatura; a assinatura de teste distribuída aqui foi feita separadamente. A chave de teste não está no ZIP. Em publicação futura, usar o fluxo de produção com a chave privada do proprietário já criada; nunca subir keystore ou senha ao GitHub.

## 8. Roteiro de teste no POCO C65

Comparar com o original que funcionou melhor, mantendo posição, luz, lente, intensidade, temperatura inicial, codec e configurações. Use o painel ao vivo do Kitsu para observar câmera, GL, envio, saída e visor.

1. 1080p, 30 FPS, 30 Mbps, H.264 SDR; inicialmente desligar Steady e ferramentas de monitoramento. Testar Efeito Nenhum por 30 s e o mesmo efeito que antes travava por 30–60 s (com e sem LUT). Verificar o visor antes do REC e se a gravação salva inteira sem congelamentos, com áudio e orientação corretos. Conferir a resolução real do arquivo.
2. Repetir em 720p, 30 FPS, 30 Mbps, H.264. Registrar a taxa de saída real, não apenas a taxa escolhida.
3. Ativar ADAPT com LUT em cena variando de clara a escura antes de gravar; verificar que o ajuste reage e que congela ao começar REC.
4. Ativar zebra, peaking, histograma e medidor um por vez e depois juntos; conferir alinhamento em câmera traseira/frontal, retrato/paisagem e durante REC. ADAPT e Steady podem exigir testes independentes.
5. Trocar efeitos repetidamente e reabrir a aba Analógico; observar se a interface responde mais rápido e se as miniaturas reaparecem. Testar importação/remoção de LUT e edição explícita de amostras.
6. Repetir em take de 2 min para avaliar aquecimento. Se continuar travando, verificar se ocorre no visor, no arquivo final ou em ambos. Testar FPS mais baixo só como diagnóstico, não como condição de aceitação.

Meta de teste para 30 FPS: orçamento por quadro de 33,33 ms, idealmente custo de serviço abaixo de 28,33 ms (85% do período). Não é medição no POCO. A taxa real e a qualidade visual devem ser avaliadas antes de qualquer aprovação.

## 9. Validação

- Compilação inicial do código Android: concluída.
- OpenGL ES 3.2/Mesa: oito quadros artificiais copiados com blit reduzido, ordem vertical corrigida, fence com timeout zero e bytes RGBA conferidos.
- Mesa: 13 variantes GLSL originais compiladas/ligadas; testes existentes de cor, orientação, bypass, comparação e OES aprovados.
- **Sem acesso ao sensor, câmera, Mali-G52 ou codificador físico do POCO:** os testes sintéticos não demonstram FPS real, ausência de travamento, nem compatibilidade de leitura em todos os drivers.
- Comparação byte a byte com a base: FilmShader.kt, os quatro libfoxycore.so e os fontes Rust correspondentes estão inalterados.
- 23 testes solicitados no Gradle: 18 aprovados (4 regras novas de orçamento/cadência/governador, 4 de controles de gravação, 7 de atualização, 3 de catálogo de traduções). Cinco testes Robolectric (incluindo o teste do reaproveitamento dos cartões) não executaram suas asserções: a dependência android-all-instrumented para SDK 35 não estava em cache e o download Maven foi bloqueado por falha DNS/rede. Portanto, não se considera esses cinco testes aprovados.
- Build final :app:assembleRelease concluído com sucesso (R8 e lint vital release).
- APK validado por apksigner e zipalign (16 KiB para bibliotecas nativas). Nome visível Kitsu, Android mínimo 29, versionCode 104, quatro ABIs e certificado de teste idêntico ao do APK anterior.
- SHA-256 do APK distribuído: `11041652563ed170ea82d9be1db90e22467e2e87f2647c0dd75b2d191b5491db`.
