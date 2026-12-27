# F-Droid: receita experimental / draft recipe

A receita YAML é uma proposta desabilitada, **não uma submissão**. Ela precisa
passar pelo fdroidserver e pelo ambiente de build oficial. A receita referencia
a tag v1.8.2 e o APK de produção; a inclusão não é garantida.
Veja AUDITORIA_FDROID_1.8.2.md e LICENSE_STATUS.md na raiz.

## Fonte e compilação
- Android applicationId: io.github.feliperosa35_create.kitsu.
- Nome do launcher: KITSU CAMERA. Wordmark interno: KITSU.
- SDK 36, Build Tools 35.0.0, Gradle 8.11.1, JDK 21, NDK 27.2.12479018,
  Rust 1.91.1, Python 3. O Cargo.lock mantém as versões exatas.
- O Gradle chama tools/build/build_native.py e compila os quatro ABIs Android
  a partir da fonte. O APK não depende de .so distribuídas no repositório.
- Prepare dependências Cargo e Gradle em fase com rede; para Cargo offline:
  cargo +1.91.1 fetch --manifest-path native/foxycore/Cargo.toml --locked
  e ./gradlew -PrustOffline=true -PsignExternally=true :app:assembleRelease.
- Validar versão de rustup, JDK, NDK e Gradle no buildserver F-Droid. O wrapper
  Gradle 8.11.1 e a distribuição bin têm SHA-256 oficiais verificados.
- Conferir os dois .bin de dados com os geradores descritos na auditoria. Não usar
  scanignore para encobrir binários executáveis nem dependências fechadas.

## Preservar a assinatura original
O APK upstream deve ser assinado pelo mantenedor com a chave existente.
SHA-256 do certificado: f1c95bedbea23693ba017247ae43a55a5bb2a96e38a6e9c2446c64d088694c38.
O campo Binaries propõe distribuição do APK upstream após reconstrução e
verificação de equivalência. Não compartilhar a keystore. Se o F-Droid
assinar com chave diferente, não será possível atualizar diretamente uma
instalação do GitHub com aquele APK. Mesmo applicationId sozinho não basta.

## Etapas antes de abrir MR
1. Declaração do mantenedor e regeneração de dados concluídas. Conferir inventários, avisos de terceiros e disponibilidade da marca se necessário.
2. Confirmar teste de atualização real da 1.8.1, sem desinstalar.
3. Validar compilação em ambiente limpo e reproducibilidade por apksigcopier;
   comparar a partir do mesmo commit, ferramentas e conteúdo, não apenas
   versionCode. A validação local não equivale à aprovação do F-Droid.
4. Com aprovação do mantenedor, sincronizar o código-fonte completo público,
   confirmar o commit e criar tag v1.8.2; publicar release Kitsu.
5. Validar receita no fdroidserver, remover disable só após resolver as
   pendências e abrir MR em https://gitlab.com/fdroid/fdroiddata.
6. Acompanhar auditoria de AntiFeatures, provedor de fontes e update checker.
   F-Droid deve gerenciar as atualizações em seu cliente; o verificador
   GitHub atualmente só consulta notas/metadata e abre o navegador por ação
   do usuário. Nenhum download automático de APK.
7. Quando houver build aceito, discutir auto update por tags estáveis com
   o mantenedor. A proposta mantém AutoUpdateMode e UpdateCheckMode em None.

Links oficiais:
- https://f-droid.org/docs/Inclusion_Policy/
- https://f-droid.org/docs/Reproducible_Builds/
- https://f-droid.org/docs/Build_Metadata_Reference/
- https://f-droid.org/docs/Anti-Features/
