# Kitsu Camera — guia de publicação e atualização

A série estável usa `io.github.feliperosa35_create.kitsu`. A versão estável 1.8.3
(versionCode 107) conserva o pacote e exige o certificado das versões 1.8.2 (106) e 1.8.1 (105);
o nome mostrado no launcher é Kitsu Camera e a marca interna é K I T S U.
A versão 1.8.3 foi publicada como estável em 28/12/2026; assinatura, metadados e conteúdo do APK verificados. A tag v1.8.3 aponta para o código compilado (cd93a391dfa030696e96ee16e6e41a1fe7fb91bf).

A candidata 1.8.4 (versionCode 108) usa o mesmo identificador e certificado exigido. A prévia Template foi aprovada; publique somente após assinatura de produção, verificação de conteúdo e teste de atualização.

## Instalação / Installation

Obtenha o APK assinado na [release estável](https://github.com/feliperosa35-create/Kitsu/releases/latest).
As atualizações exigem o mesmo pacote, certificado e um versionCode maior.
A instalação é confirmada pelo Android; nunca desinstale a versão anterior
apenas para forçar a atualização. Preserve suas mídias.

## Compilação a partir do código / Build from source

Use JDK 21, Android SDK 36, Build Tools 35.0.0, NDK 27.2.12479018,
Rust 1.91.1 e Python 3. Consulte o README e o guia de compilação.
`./gradlew -PsignExternally=true :app:assembleRelease` gera um APK sem
assinatura. A distribuição oficial é assinada apenas pelo mantenedor.

## Integridade e distribuição / Integrity and distribution

A release contém o APK de produção e os metadados públicos de atualização.
A verificação deve conferir o pacote, a versão, SHA-256 do APK e o certificado
de produção. Chaves privadas, senhas, configurações locais e kits privados de
assinatura não fazem parte do repositório nem das releases. A assinatura é
realizada localmente pelo titular. Validação em aparelhos reais e no ambiente
oficial do F-Droid é independente da verificação criptográfica.

A receita experimental do F-Droid e a auditoria de procedência estão em
[tools/fdroid](tools/fdroid/README.md) e [AUDITORIA_FDROID_1.8.2.md](AUDITORIA_FDROID_1.8.2.md).
