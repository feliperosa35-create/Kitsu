## Atualização 1.8 — conectividade

O verificador de atualizações agora declara INTERNET e realiza consultas somente ao GitHub público por HTTPS; pode ser desligado. Veja PRIVACY.md. Não houve nova dependência externa, alteração de licença nem inclusão de chave privada. A tabela abaixo descreve a auditoria histórica da versão original, cuja declaração de permissões era anterior a este recurso.

# Atualização da publicação (26/12/2026)

O mantenedor escolheu explicitamente a licença MIT para o código próprio do Kitsu e autorizou a criação de repositório público. O arquivo LICENSE foi adicionado; os avisos e as licenças de terceiros foram preservados. A escolha não elimina as limitações de procedência, titularidade, marcas, ativos e patentes descritas nesta auditoria histórica do ZIP.

# Kitsu 1.7 — revisão de licença, atribuição e prontidão de publicação

**Escopo:** revisão técnica estática do ZIP `Kitsu_1_7_Pro_virar (1).zip`, arquivo Gradle, grafo Android resolvido, Cargo.lock, fontes Kotlin/Rust, recursos, arquivos de documentação, avisos de dependências e APK recompilado. Não constitui parecer jurídico, verificação de titularidade, busca de patentes ou pesquisa exaustiva de marcas.

## Resultado executivo

Não foi encontrada nas licenças declaradas das dependências Android resolvidas ou dos crates listados uma obrigação copyleft forte de abrir todo o código do Kitsu. Foram identificadas licenças permissivas e requisitos de atribuição. Isso **não libera automaticamente a publicação**: o projeto não traz licença geral nem histórico de autoria, e a origem de certos ativos (incluindo LUTs, a marca própria e os pesos de processamento) precisa ser confirmada pelo titular. O uso de codecs e marcas tem questões distintas de copyright.

| Área | Evidência / análise | Situação antes de publicar |
|---|---|---|
| Código próprio | Não havia LICENSE geral, AUTHORS ou histórico Git no ZIP. Namespace identifica a conta, não prova titularidade. | **Pendente:** confirmar titularidade de cada contribuição e escolher licença do projeto, ou manter código privado. |
| Android / Kotlin | 48 entradas de runtime resolvidas (incluem metadados sem bytecode), POMs Apache-2.0, incluindo AndroidX, Kotlin e Guava. | Avisos disponíveis coletados e incluídos no projeto/APK. Preservar copyright, licença e NOTICE aplicável; conferir avisos adicionais de fontes originais antes de release definitiva. |
| Rust / JNI | 30 entradas de terceiros em Cargo.lock, algumas de build/Windows e não necessariamente no binário Android; MIT, Apache-2.0, Unicode-3.0 e escolhas alternativas Unlicense/MIT. | Avisos originais disponíveis incluídos. Unicode-3.0 tem obrigação adicional no unicode-ident. Biblioteca padrão Rust tem atribuições próprias; o compilador não é distribuído. |
| Oklab | Implementação matemática com referência de Björn Ottosson, cujo código de referência é disponibilizado sob MIT ou domínio público. | Incluído aviso MIT com copyright de 2020. |
| Fontes | Descritores de fontes baixáveis, Cormorant Garamond, JetBrains Mono e Plus Jakarta Sans; não foram encontrados arquivos de fonte binária próprios. | OFL 1.1 e créditos incluídos. Se redistribuir arquivos de fonte no futuro, preservar seus avisos e regras de nomes reservados. |
| Analógico | Nomes anteriores reproduziam referências diretas a marcas/formatos comerciais. | Nomes exibidos substituídos; índices, matemática e parâmetros originais preservados. Ainda é necessário verificar procedência dos efeitos, LUTs e molduras. |
| Steady / estabilização | Rastreamento, FAST, fluxo óptico Lucas–Kanade e filtros temporais são métodos conhecidos. O projeto possui implementação Rust própria no arquivo recebido, mas não há histórico que demonstre sua origem completa. | Não foi identificada biblioteca OpenCV/GPL ligada nas dependências examinadas; confirmar se algum trecho foi copiado de outro projeto e sua licença. Métodos matemáticos não asseguram ausência de patentes. |
| Selfie / RAW / IA | Código de fusão, processamento Bayer/YUV e `native/foxycore/src/sr32.bin`; há utilitário de treino `tools/selfie/train_sr.rs` com síntese de dados. | Confirmar que os pesos foram gerados pelo próprio projeto, e que não foram incorporados modelos, pesos, conjuntos de dados ou código de terceiros sem autorização. |
| K-Log, Retinal, Toned, Obsidiana, LUT | Fórmulas e ativos identificados no projeto, incluindo arquivos .cube e binário KNCS. KNCS inativo na UI atual, mas seu código/ativo permanece no projeto. | Verificar origem das LUTs e do binário KNCS mesmo quando não selecionável. Não alegar equivalência, aprovação ou afiliação com fabricante. |
| Marca Kitsu e logo | PNGs de logotipo, app launcher e demais desenhos presentes, sem documentação de autoria específica. | Confirmar direitos da raposa, tipografia e identidade; pesquisar disponibilidade da marca Kitsu nos mercados desejados. |
| Codecs e Camera2 | O app usa MediaCodec e Camera2 do sistema, não distribui FFmpeg ou x264 na lista examinada. H.264, HEVC, AV1, VP9 e APV dependem de suporte/disponibilidade. | APIs e licenças de software não são uma liberação universal de patentes de codecs; revisar conforme modelo de distribuição, uso comercial e jurisdição. |
| Build e testes | Gradle, AGP, Kotlin plugin, JUnit e Robolectric são componentes de desenvolvimento, não equivalentes ao runtime do APK. | Não auditados transitivamente como software redistribuído; revisar se distribuir toolchain completo. |
| Privacidade | Manifesto fonte sem INTERNET, com câmera e microfone; serviços do sistema podem operar fora do app. | Redigir política de privacidade real antes de Play Store/distribuição, incluindo voz, fontes e compartilhamento. |

## Alterações de nomes na aba Analógico

| Anterior | PT-BR | EN |
|---|---|---|
| Toy Lomo | Câmera toy | Toy camera |
| Polaroid | Instantânea clássica | Classic instant |
| Instax Mini | Instantânea compacta | Compact instant |
| Super 8 | 8 mm vintage | Vintage 8 mm |
| Cinemascope | Cinema 2.39 | Cinema 2.39 |

Também foi neutralizada a comparação com ProRes no texto explicativo de APV fora do Analógico. Nomes históricos em documentação técnica podem ser mantidos para descrever o desenvolvimento ou identificar referências, sem representar afiliação ou marca oficial. Não foi alterado o algoritmo dos efeitos, índices ou valores salvos. Renomear não comprova ausência de infração: molduras, ativos, identidade e eventuais trechos copiados também devem ser avaliados.

## Contribuidores e avisos

Ver [CONTRIBUTORS.md](CONTRIBUTORS.md). Créditos externos não são prova de contribuições diretas ao Kitsu. Inventários verificáveis:

- [Android](licenses/ANDROID_RUNTIME.md): versões resolvidas, licenças e organizações conforme POM.
- [Rust Cargo.lock](licenses/RUST_DEPENDENCIES.md): versões, licenças, autores declarados e URLs upstream.
- [Recursos](licenses/ASSET_INVENTORY.tsv): hashes SHA-256 dos 24 recursos inventariados.
- [Avisos de terceiros](THIRD_PARTY_NOTICES.md): textos e referências incluídos na árvore do projeto e na pasta `assets/third_party/` do APK. Não abrangem todos os possíveis titulares de um pacote por nome individual.

## Checklist antes do GitHub

- Confirmar autoria/contribuições no repositório original e permissões de ativos, LUTs, modelos e logotipo.
- Escolher licença de Kitsu expressamente. MIT ou Apache-2.0 são opções permissivas comuns se o objetivo for código aberto, mas não foram escolhidas nesta revisão. Apache-2.0 inclui concessões de patente nas condições da licença. Se não deseja conceder direitos de modificação/redistribuição, considere manter o repositório privado enquanto decide.
- Adicionar LICENSE do projeto escolhido e conservar os avisos de terceiros; conferir arquivos não rastreados e histórico.
- Nunca versionar chaves de assinatura ou segredos. O ZIP entregue não traz chave de produção; a assinatura de teste não serve como estratégia de lançamento.
- Verificar licenças de codecs e marca, e política de privacidade conforme o uso e mercados.
- Testar o APK fisicamente, inclusive PT/EN, gravação curta, galeria, RAW, Steady, troca de câmera e aparelhos de entrada.
- Publicar README.md, README.pt-BR.md, CONTRIBUTORS.md, THIRD_PARTY_NOTICES.md e os inventários; criar release com APK assinado pelo mantenedor. Nenhum upload externo foi realizado nesta revisão.

## Referências oficiais

- Apache License 2.0: https://www.apache.org/licenses/LICENSE-2.0
- MIT: https://opensource.org/license/mit
- SIL OFL: https://openfontlicense.org/open-font-license-official-text/
- Oklab: https://bottosson.github.io/posts/oklab/
- GitHub, licenciar repositório: https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/licensing-a-repository
- Android, formatos suportados: https://developer.android.com/media/platform/supported-formats
- Rust: https://www.rust-lang.org/policies/licenses
- Cormorant: https://github.com/CatharsisFonts/Cormorant
- JetBrains Mono: https://github.com/JetBrains/JetBrainsMono
- Plus Jakarta Sans: https://github.com/tokotype/PlusJakartaSans

**Conclusão:** a preparação técnica é possível e os avisos identificados foram adicionados. A publicação pública do código e distribuição comercial não estão juridicamente liberadas por esta revisão. As pendências principais cabem ao titular do projeto; não foi criada uma licença geral em seu nome.
