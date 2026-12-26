# Kitsu 1.7-pro-en-pt-fix1 — validação da entrega

- Gradle :app:assembleDebug, variante paperLab + filmTest, Rust pré-compilado: BUILD SUCCESSFUL.
- APK: io.github.feliperosa35_create.kitsu.paperlab.filme, versionCode 8, versionName 1.7-pro-en-pt-fix1, minSdk 29, targetSdk 36; assinatura Android Debug v2 verificada pelo apksigner. Não é a chave de produção do mantenedor.
- zipalign: verificação de alinhamento APK (16 KiB) concluída com sucesso. ELF LOAD de cada biblioteca foi verificado com readelf, alinhamento de segmentos 0x4000.
- Rust recompilado com NDK r27c para arm64-v8a, armeabi-v7a, x86 e x86_64. Testes Rust: 60 passaram, zero falhas, quatro ignorados.
- 114 chaves de strings nos dois idiomas, sem diferenças de chaves; 1.477 entradas no catálogo JSON, sem diferenças de conjuntos de placeholders indexados. Nomes analógicos alterados conferidos no fonte e catálogo.
- Os fontes de testes Android compilaram; o runtime instrumentado Robolectric para Android 15 não estava disponível e não pôde ser baixado no ambiente. Assim, os testes Android não são considerados aprovados. Nenhum teste físico de captura, GPU, áudio, encoder, interface ou instalação foi realizado.
- Avisos de terceiros e catálogo de tradução verificados na listagem do APK.
- Não foi realizada publicação externa nem criada licença geral do Kitsu. O ZIP original permaneceu intacto.
- Correção Fix1: reprodução da incompatibilidade em ICU nativo 76; 159 expressões geradas testadas com sucesso, além do padrão literal de parâmetros e separador. Três testes JUnit de `TranslationCatalogTest` passaram; execução física ainda pendente. Os demais testes Android dependentes de Robolectric seguem não validados.
