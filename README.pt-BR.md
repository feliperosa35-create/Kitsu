# Kitsu Camera

[English](README.md) · [Créditos e contribuidores](CONTRIBUTORS.md) · [Licenças de terceiros](THIRD_PARTY_NOTICES.md) · [Auditoria de licenças](AUDITORIA_LICENCAS.md) · [Privacidade](PRIVACY.md) · [Histórico](CHANGELOG.md)

Kitsu é um projeto de câmera Android voltado à fotografia manual, vídeo cinematográfico, processamento de cor no aparelho e fotografia computacional em diferentes celulares. Usa Kotlin, interoperabilidade Java, Rust/JNI, Camera2, MediaCodec e OpenGL ES. Os controles e caminhos de processamento respeitam as capacidades de cada aparelho, sem prometer recursos que o sensor ou codificador não oferecem.

## Versão e instalação

**Instalação:** [Última release estável publicada](https://github.com/feliperosa35-create/Kitsu/releases/latest). A [release estável 1.8.3](https://github.com/feliperosa35-create/Kitsu/releases/tag/v1.8.3) (versionCode 107) foi publicada em 28 de dezembro de 2026. Usa o mesmo pacote e certificado de produção da 1.8.2 (106).

**Versão estável atual:** 1.8.3 (versionCode 107), Android 10+ (API 29), alvo API 36. Nome externo **Kitsu Camera**, marca interna K I T S U; identificador de produção inalterado. GPL-3.0-only, preservadas as licenças MIT anteriores e avisos de terceiros. Distribuição somente pelo GitHub. O mantenedor assinou e aprovou a publicação desta revisão com melhorias de memória e detalhes HDR. A assinatura, os metadados e as 560 entradas do APK foram conferidos contra a compilação sem assinatura; testes em mais aparelhos continuam necessários. A prévia Template aprovada está sendo preparada como 1.8.4 de produção (versionCode 108), aguardando assinatura original e teste de atualização por cima da versão estável.

Inclui bibliotecas Rust para arm64-v8a, armeabi-v7a, x86_64 e x86. O Android exige a mesma identidade de assinatura para atualizar um pacote instalado. Preserve suas mídias antes de trocar instalações.

### Template (1.8.4 candidata à publicação)

Analógico → Template oferece **Predefinições** e **Livre**. Quinze modelos fotográficos usam grades limpas, sequências, molduras sobrepostas, fotos de fundo e páginas contínuas; os oito modelos criativos anteriores permanecem disponíveis. Livre começa com uma tela vazia de uma a quatro páginas 4:5. Toque em + Quadro e no local; arraste, redimensione pelo canto ou pinça, escolha proporção, moldura, rotação e ordem das camadas. Adicione um fundo fotográfico que cobre a composição inteira. Monte antes, depois abra Preencher fotos para capturar no quadro selecionado ou importar imagens. A câmera retorna ao editor após salvar o JPEG, quando o pipeline estiver ocioso. Os rascunhos Livre e Predefinição são independentes e locais. Aplique tabelas de cor de filmes compatíveis, globalmente ou por foto, visualize sem guias e exporte JPEG de 1080 × 1350 ou 2160 × 2700 por página, ou panorama contínuo. O editor não exige rede nem acesso geral às mídias; os originais permanecem intactos. O seletor antigo de efeitos estilizados foi substituído. [Notas técnicas](Kitsu_Template_Tecnico.md).

### Kitsu Selfie

Ative Kitsu Selfie pelo painel K I T S U, selecione a frontal em Foto e deixe HDR adaptativo ligado (padrão). Escolha Quadros HDR: Automático ou 2–12. Esse número é o alvo; movimento, limites da câmera, temperatura e memória podem reduzir a rajada. Combina quadros YUV de exposição igual em Rust, alinha com precisão de quarto de pixel, rejeita movimento local, filtra ruído residual de luminância e crominância e limita o realce das sombras conforme o ruído medido. Protege altas luzes com compensação temporária de EV quando suportada, respeitando controles manuais. A resolução automática permanece a do sensor. Luz de tela, comparação com referência, textura e ampliação foram mantidas. RAW do modo anterior permanece disponível com HDR desligado quando suportado. Desempenho e qualidade fotográfica exigem validação física.

**Melhorias de memória do HDR:** um buffer NV21 nativo com propriedade explícita por quadro aceito, miniaturas de luminância preparadas durante a captura, sem cópia integral de entrada pelo JNI. Um pool limitado reutiliza até dois buffers pequenos. Calor moderado limita a rajada a 8 quadros (6 para exposição de pelo menos 50 ms); calor elevado limita a 1. O painel separa alvo, limite, quadros recebidos e úteis e informa a causa do limite e a memória disponível. Permanecem as proteções de câmera, movimento e memória. Veja [notas técnicas](Kitsu_Selfie_HDR_Memoria_Tecnico.md).

**Melhorias de detalhes HDR:** denoise espacial de luminância/crominância usa mapa compacto de apoio temporal efetivo; luminância subpixel usa bicúbica com proteção contra ringing; alinhamento da região facial usa blocos 32×32 sobrepostos a cada 16 pixels (fundo mantém grade de 64 pixels). A captura HDR pede FAST somente para 1–2 quadros planejados; em rajadas maiores, prefere OFF se selecionado ou MINIMAL quando disponível. O processamento pode demorar mais; conservam-se os buffers nativos e as proteções térmicas. Veja [notas técnicas](Kitsu_Selfie_HDR_Detalhes_Tecnico.md).

### Controles de gravação (1.8.1)

Os atalhos laterais de ISO e shutter ficaram visualmente cerca de 30% menores; os alvos de toque continuam com 48 dp. Toque em qualquer um durante o REC para ativar a exposição manual a partir da última medição AE da sessão, ajuste o slider e toque em AUTO para voltar ao automático. O botão de foco ativa o foco manual e abre o slider logo acima do REC; toque novamente para retornar ao autofoco. Câmeras de foco fixo não oferecem esse slider. O botão de troca frontal/traseira fica visível durante a gravação e a função vem preparada por padrão no vídeo SDR compatível. A opção em Ferramentas permite desligá-la antes de gravar se o custo de GPU for alto. HDR, Steady, K-Log, Perfil Pós e pares de câmeras incompatíveis restringem a troca. Durante a transição pode haver breve pausa de quadros enquanto a outra câmera abre.

O botão de grades contém apenas as opções de composição. **Ferramentas** reúne espelhamento da selfie (Padrão, Espelhada, Real), troca frontal/traseira durante REC e painel ao vivo (desligado, breve, completo). **Analógico → Qualidade LUT** oferece Leve e Qualidade, utilizando a preferência já existente. Os atalhos 20/100 Mbps saíram das grades; o slider completo permanece em Vídeo.

O motor analógico original foi mantido. Com efeito ativo, apenas o buffer do visor pode ser reduzido; resolução do codificador e qualidade do efeito no arquivo são independentes. Análise e amostragem ADAPT assíncronas, preparação de shaders, dimensões de visor fixas por take e cache de miniaturas reduzem trabalho desnecessário. O desempenho real depende do hardware.

## Idioma

O botão compacto **EN / PT**, na barra superior da câmera, indica o idioma atual. Toque em PT para mudar para inglês (EN), ou em EN para voltar ao português brasileiro (PT). A preferência fica armazenada localmente e é recuperada ao abrir o app. A troca atualiza a tela e fica bloqueada durante captura, contagem regressiva, calibração ou salvamento, para não interromper operações. A localização é offline, não uma tradução automática pela internet. Recursos XML, ajustes, ajuda, galeria, filtros e muitas mensagens dinâmicas foram localizados; alguns diagnósticos de baixo nível e mensagens incomuns de hardware ainda podem aparecer em português. Nomes de LUTs do usuário e conteúdo de arquivos não são traduzidos.

## Primeiros passos

1. Conceda acesso à câmera; conceda acesso ao microfone se for utilizar áudio ou comandos de voz.
2. O Kitsu abre em Foto. Ao selecionar Vídeo, solicita 1080p, 30 fps, H.264/AVC e 25 Mb/s, conforme o hardware.
3. Toque em **K I T S U**, no topo, para revelar Kitsu Selfie e Kitsu Steady. Ambos começam desligados numa nova sessão e revelam seus próprios controles quando ativados.
4. Selecione uma lente e abra os painéis de controles manuais, filtros, cor, áudio, enquadramento e guias. Use **?** para ajuda contextual.
5. Toque na miniatura ao lado do disparador para abrir a galeria. Espere o salvamento antes de capturar novamente ou trocar o idioma.

## Recursos

| Área | Funções e limites |
|---|---|
| Fotografia | JPEG, RAW_SENSOR/DNG quando fornecido pelo Camera2, proporções selecionáveis, temporizador, fluxos computacionais de múltiplos quadros, exposição, foco, lentes, processamento de imagem e baixa luz. Os caminhos RAW e híbrido dependem do aparelho; JPEG comum usa a cadeia da câmera. |
| Vídeo | Resolução, taxa de quadros, bitrate, formatos disponíveis no MediaCodec, SDR/HDR quando anunciado, opções de áudio, proteção térmica e encerramento coordenado da gravação. H.264 é o padrão conservador; HEVC, VP9, AV1 e APV dependem do sistema, codificador e regras do app. Não inventa quadros ou amplia para anunciar gravação indisponível. |
| Controles manuais | Exposição automática/manual, ISO, obturador, EV, foco, balanço de branco e Kelvin, zoom, anti-cintilação, lentes e configurações de compatibilidade, conforme Camera2. |
| Monitoramento | Grades, guias de proporção, histograma, auxiliares de exposição/zebra/foco, medidores de áudio e ferramentas de medição de retrato/luz. A interface em papel e guias não são gravadas na mídia. |
| Analógico | 40 perfis de cor (36 originais e quatro acrescentados), intensidade, câmera/lente/filme simulados, grão, halation, brilho, molduras e cadência (o seletor antigo de efeitos estilizados foi substituído na prévia). Inclui Retinal, Obsidiana e Toned Asfalto/Penumbra. Os efeitos atuam nos fluxos compatíveis de visor/captura/gravação, sem alegar reprodução oficial de filmes comerciais. |
| Meu LUT | Importação e gerenciamento de tabelas .cube compatíveis e receitas Kitsu, intensidade, visualização e exportação dos formatos suportados. Selecionar o fluxo LUT independente desliga a simulação analógica. |
| Cor / K-Log | Curva logarítmica própria e perfis flat em vídeo SDR compatível, incluindo caminho híbrido ISP/GPU e processamento raw experimental. K-Log não garante vídeo RAW nativo, 10 bits ou alcance dinâmico máximo em todos os aparelhos. Use a tabela de conversão adequada na edição. |
| Steady | Estabilização nativa opcional OIS/EIS quando disponível e modos de software Natural, Cinema, Caminhada e Cinema+; rastreamento em Rust, estimativa de movimento e compensação por recorte, com giroscópio quando disponível e suporte baseado em imagem quando ausente. Desempenho e recorte dependem da lente, fps e cena. Calibração e Perfil Pós são fluxos distintos; Perfil Pós destina-se à estabilização posterior com orientação de obturador. |
| Kitsu Selfie | Fotografia frontal opcional: automático, rápido, máximo e clássica, ajustes de textura, ruído e grão conforme aparelho e modo. Fusão de quadros, processamento RAW/YUV e ampliação/recuperação experimental de detalhes pela cadeia Kotlin/Rust. Pode demorar mais e não garante melhoria em toda imagem. |
| Troca de câmera durante REC | Combinações compatíveis de vídeo pela opção dedicada. Troca frontal/traseira com streams e relógios compatíveis; Steady, HDR, K-Log e outros modos podem restringi-la. |
| Galeria | Fotos/vídeos recentes desta instalação, filtro, grade, enquadramento da visualização, reprodução, seleção, compartilhamento Android e exclusão confirmada. Não solicita acesso irrestrito à biblioteca do celular. |
| Voz e som | Comandos de voz opcionais, com idioma do reconhecedor alinhado ao seletor; medidores de microfone e ajustes de áudio compatíveis. O provedor Android de reconhecimento pode usar rede mesmo quando se prefere o processamento local. |

## Compatibilidade e gravação

Os modos vêm das características Camera2, configurações dos streams e verificações MediaCodec; firmwares podem rejeitar combinações anunciadas. Se o filtro não conectar à gravação, é exibido um aviso em vez de iniciar silenciosamente sem o filtro. Em GPUs de entrada, o pipeline analógico pode reduzir a resolução ou a cadência do visor; o governador não reduz a qualidade dos efeitos no arquivo. QHD nas taxas suportadas é permitido nos perfis compatíveis; permanecem restrições HDR, RAW, térmicas e de GPU. Temperatura severa bloqueia novo REC e nível crítico solicita parada normal.

Em um aparelho da classe do POCO C65, comece com SDR, 1080p a 30 ou 24 fps, H.264; ative um processador opcional por vez. Esta versão não tem certificação de compatibilidade física. Confira duração, último quadro, movimento, áudio e publicação na galeria.

## Atualizações

Abra Opções → Versão. A consulta manual acessa as releases públicas do GitHub; a busca automática é opcional (uma tentativa por 24 horas, com a câmera ociosa). A seleção exige código de versão superior, pacote e certificado compatíveis, canal correto e SHA-256 do APK informado pelo GitHub. O app abre a página oficial somente mediante toque; não instala APKs silenciosamente. O canal estável é separado do teste; veja [instruções de assinatura definitiva](LEIA-ME_PUBLICAR.md). A versão 1.8.3 utiliza versionCode 107 e exige a mesma chave das versões de produção 1.8.2 (106) e 1.8.1 (105).

## Privacidade

O manifesto declara CAMERA, RECORD_AUDIO e INTERNET. O verificador de atualizações consulta as releases públicas do GitHub por HTTPS, sem enviar fotos, vídeos, conta, diagnósticos ou identificadores do aparelho. A consulta automática pode ser desativada; o download é iniciado pelo usuário. As mídias são publicadas via MediaStore e as preferências ficam no aparelho. A galeria compartilha itens escolhidos pelo seletor Android. Serviços opcionais do sistema (fontes baixáveis e reconhecimento de fala) estão sujeitos ao comportamento de seus provedores. O compartilhamento envia conteúdo ao app escolhido pelo usuário. Não há declaração sobre as práticas de dados desses serviços de terceiros.

## Compilação desde o código-fonte
Instale SDK 36, Build Tools 35.0.0, NDK r27c (27.2.12479018), Python 3, JDK 21, Rust 1.91.1 e os quatro targets em `rust-toolchain.toml`. A compilação padrão reconstrói o Rust pelo Cargo.lock. Não há bibliotecas .so pré-compiladas neste ZIP.
```sh
./gradlew -PsignExternally=true :app:assembleRelease
```
No Windows, use gradlew.bat. O APK de produção fica sem assinatura até o proprietário assinar com sua chave original. Veja [a preparação do F-Droid](tools/fdroid/README.md). A opção -PrustOffline funciona após as dependências Cargo estarem em cache.

## Estrutura

- `app/src/main/java/com/example/procam/` — sessões de câmera, controles, galeria, filme, LUT, K-Log, Steady, Selfie e localização.
- `app/src/main/res/` — recursos PT/EN, layouts, desenhos, recursos de processamento.
- `app/src/main/assets/kitsu_en.json` — dicionário offline de textos dinâmicos.
- `native/foxycore/` — biblioteca Rust e Cargo.lock.
- `luts/` — LUTs de conversão e cor fornecidas no projeto, não necessariamente no APK.
- `tools/` — utilitários técnicos de testes, análise e geração.
- `docs/` e documentos Markdown técnicos — histórico de engenharia; nem todo recurso antigo está ativo (KNCS está desativado na interface atual).
- `licenses/` — inventários de dependências Android, crates e recursos. `assets/third_party/` contém avisos de licenças incluídos no APK.

## Validação e próximos passos

Esta revisão introduz o verificador de atualizações compatíveis do GitHub e o script de assinatura definitiva, preservando a correção do crash de inicialização causado pela expressão regular do seletor no ICU, retira a compilação de traduções da abertura em português e acrescenta o retorno seguro ao português e a verificação de regressão ICU. Preserva o seletor por toque, nomes analógicos neutros, binários nativos atualizados, documentação bilíngue e inventários de licenças. Testes nativos da recompilação anterior: 60 passaram, quatro ignorados pelo projeto. 1.8: seis testes Kotlin da política de atualização e três de tradução passaram. Fix 1: três testes Kotlin do catálogo de tradução passaram e 159 expressões regulares ICU geradas foram verificadas no host. Os fontes de testes Android compilaram, mas não foi possível baixar o Android instrumentado do Robolectric no ambiente; esses testes não foram executados com sucesso. Câmera, áudio, GPU e encoder não foram exercitados em hardware físico. Antes de publicar como versão estável, teste idioma, captura, salvamento, rotação, compartilhamento e estabilização em celulares reais.

Na revisão anterior 1.8.2, as nove LUTs exportadas e a tabela KNCS foram reproduzidas byte a byte. Os pesos SR32 foram regenerados duas vezes com dados sintéticos; 61 testes Rust passaram e 30 comparações sintéticas de renderização com os pesos anteriores ficaram idênticas. Dois APKs sem assinatura, compilados localmente inclusive em uma árvore limpa, ficaram idênticos byte a byte. Teste no buildserver F-Droid e testes físicos ainda pendentes. Veja a [auditoria](AUDITORIA_FDROID_1.8.2.md).

## Créditos e licença

Veja [CONTRIBUTORS.md](CONTRIBUTORS.md), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) e [AUDITORIA_LICENCAS.md](AUDITORIA_LICENCAS.md). A licença para esta revisão é [GPL-3.0-only](LICENSE); a declaração do mantenedor e as verificações restantes estão em [LICENSE_STATUS.md](LICENSE_STATUS.md). A concessão MIT das versões previamente distribuídas permanece válida; veja o [aviso MIT histórico](licenses/KITSU_MIT_THROUGH_1.8.1.txt). Componentes e materiais de terceiros mantêm seus próprios termos; consulte os avisos. O mantenedor declarou a origem dos materiais próprios; a auditoria registra as evidências e limites da verificação independente. Kitsu não é afiliado a marcas de câmera, filme ou edição.
