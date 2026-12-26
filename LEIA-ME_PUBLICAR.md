# Kitsu — como gerar o app para a Play Store

ID do app: `io.github.feliperosa35_create.kitsu`  (NÃO muda depois de publicar)

## 1. Criar a chave de upload (uma vez só)
Rode no terminal, fora da pasta do projeto, e guarde o arquivo com BACKUP (pendrive + nuvem privada):

    keytool -genkeypair -v -keystore kitsu-upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000

Anote as senhas. Nunca suba o .jks nem as senhas para o GitHub.

## 2. Apontar o projeto para a chave
Crie o arquivo `keystore.properties` na raiz (ao lado de `settings.gradle.kts`):

    storeFile=C:/caminho/para/kitsu-upload.jks
    storePassword=SUA_SENHA
    keyAlias=upload
    keyPassword=SUA_SENHA

(Já está no .gitignore.)

## 3. Gerar o AAB (com Rust)
Para recompilar as quatro arquiteturas, instale o NDK, Rust e cargo-ndk. Execute na raiz do projeto.

    rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android
    cargo install cargo-ndk
    ./gradlew bundleRelease -Prust=true

O pacote para envio fica em `app/build/outputs/bundle/release/app-release.aab`. Para usar as quatro bibliotecas já compiladas sem recompilar o Rust, execute `./gradlew bundleRelease -Prust=false`. Se alterar o código nativo, recompile todas as arquiteturas antes de distribuir.

A variante de testes isolada usa `./gradlew assembleDebug -Prust=false -PklogLab=true`. O APK Kitsu Lab serve para ensaios locais e tem dados separados do app de produção.

## 4. Conferir antes de enviar
- Rode `./gradlew testReleaseUnitTest` e `cd native/foxycore && cargo test --release`.
- Instale o release (`bundletool` ou `assembleRelease -Prust`) em 3-4 aparelhos, incluindo fracos.
- Confira o alinhamento de 16 KB: `unzip -p app-release.aab ...` ou rode o "APK Analyzer" do Android Studio (aba lib: "16 KB page size").
- Ao enviar o primeiro AAB, ative o Play App Signing (a Play guarda a chave final; a sua é só de upload).

## 5. Git
    git init
    git add .
    git commit -m "Kitsu: base para publicação"
