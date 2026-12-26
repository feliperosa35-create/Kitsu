# Kitsu 1.7 Pro EN/PT — Fix 1

## Diagnóstico

O log do POCO C65 informado pelo usuário mostrou `ExceptionInInitializerError` em `MainActivity.attachBaseContext`, cuja causa era `PatternSyntaxException` em `UiLanguage.kt:27`. O padrão responsável era:

```text
\{(\d+)}
```

O fechamento literal de chave não estava escapado. O motor regex da JVM usado durante a compilação aceita essa forma, porém o ICU do Android rejeitou o padrão, antes da criação da atividade.

## Correção

O padrão foi substituído pela forma com as duas chaves literais escapadas:

```kotlin
Regex("""\{(\d+)\}""")
```

A implementação de tradução dinâmica foi isolada em `TranslationCatalog.kt`. O catálogo só é criado ao selecionar inglês. O carregamento tem tratamento de exceções, com retorno a português caso a inicialização falhe; se a tradução de uma mensagem específica falhar, o texto original permanece. Os erros são registrados no log Android, sem reproduzir o conteúdo das mensagens. A tradução em PT continua sem instanciar o catálogo de expressões regulares. Os 1.477 textos do catálogo, recursos XML, índices de efeitos, câmera, filtros, LUTs, Rust e documentação anteriores são preservados.

## Testes

- Motor ICU nativo no host (versão 76): reprodução da rejeição da expressão antiga e aceitação do padrão corrigido, do separador e das 159 expressões dinâmicas geradas a partir do JSON real. Cada expressão dinâmica foi testada com texto de exemplo.
- Testes JUnit isolados do catálogo Kotlin: três casos passaram (rótulos literais, parâmetros e reordenação, rótulos compostos e conteúdo desconhecido), sem falhas.
- Não houve acesso ao POCO C65 ou a emulador Android. Os testes de ICU e JUnit não substituem a validação do ciclo de vida da Activity e da câmera em hardware.
- A validação anterior dos 60 testes Rust continua documentada; os binários Rust não foram alterados neste hotfix.

## Instalação

O pacote de teste permanece `io.github.feliperosa35_create.kitsu.paperlab.filme`.
Versão 1.7-pro-en-pt-fix1, versionCode 8. O APK mantém assinatura de teste compatível com o APK anterior desta conversa. Não é o release assinado com a keystore de produção do titular.

Teste em português, toque em PT para mudar para EN, feche/reabra para conferir a persistência e toque em EN para retornar ao português. Verifique foto, vídeo curto e salvamento. Se houver outro erro, capture o trecho completo do Android começando por `Caused by`. Não desinstale o app ou limpe seus dados sem necessidade.
