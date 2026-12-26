# Kitsu 1.8 — Atualizações pelo GitHub e assinatura

## Implementação

A função foi separada em `UpdatePolicy` (regras puras testáveis), `GithubUpdateClient` (cliente HTTPS sem credenciais, limitado a URLs/hosts GitHub), e `UpdateController` (UI, ciclo de vida, fila própria, preferências e aviso). Não há dependência nova nem mudança de código Rust. O seletor está em Opções → Versão/Update. Atualizações automáticas são opcionais, limitadas a uma tentativa por 24 horas, com início adiado até a câmera ociosa. O aviso é não modal durante uso normal, e um aviso validado pode sobreviver à recriação da atividade por até 24 horas. Não há instalação automática; o botão abre a página oficial de release para o usuário decidir.

## Metadados

Cada release de distribuição inclui o APK e o arquivo schema 1 correspondente:
- `kitsu-update-test.json`: pré-release de teste; pacote independente `io.github.feliperosa35_create.kitsu.paperlab.filme.updater`. A variante antiga de teste também é reconhecida por builds que usem seu pacote e certificado, mas nunca aceita o pacote novo.
- `kitsu-update-stable.json`: release não experimental; pacote definitivo `io.github.feliperosa35_create.kitsu`.

Campos: schema, applicationId, versionCode, versionName, apk, sha256, signerSha256. O cliente compara code numericamente, rejeita equal/downgrade, pacote/canal/certificado diferentes, draft, assets duplicados/não enviados, URLs fora do repositório e digest GitHub diferente do hash declarado; rejeita se o digest oficial estiver ausente. O certificado e hash são dados públicos, não chaves privadas. O Android verifica a identidade criptográfica do APK no instalador. O checker **não** baixa nem verifica localmente o binário do APK; não concede permissões de instalador ao Kitsu.

A chave usada pelo APK 1.7 Fix1 não estava no ambiente de compilação reiniciado. Por segurança o teste 1.8 é identificado por outro pacote, pode conviver com o Fix1 e não exige desinstalá-lo. A versão definitiva tem ID preservado e código 100; necessita a chave própria do mantenedor.

## Validação

- Seis testes JUnit puros do updater: aceitação de versão compatível, rejeição de versões iguais/menores/fora da faixa, canal/pacote/draft, assinatura/hash, URL/asset/destino, restauração de aviso em cache. Todos passaram.
- Três testes JUnit de tradução da versão anterior passaram.
- Variante Update Lab compilada com minSdk 29, targetSdk 36, versionCode 9, assinatura APK v2 e alinhamento 16 KiB verificados. JSON gerado diretamente do APK. Build de produção R8/assembleRelease bem-sucedido, minSdk 29, targetSdk 36, versionCode 100, APK alinhado e propositalmente sem assinatura.
- Sem aparelho físico/emulador Android neste ambiente; não se afirma validação de interface, rede dentro do Android ou sessão física da câmera. O código do script de assinatura Windows está preparado para execução local; não se afirma que uma chave de produção foi criada ou que o script foi executado no computador do usuário.
- Drive de produção: instruções em LEIA-ME_PUBLICAR.md e tools/release/Sign-Kitsu.ps1. A chave deve ser gerada pelo mantenedor no PC, fora do projeto, com senha interativa. Não publicar APK sem assinatura definitiva como release estável.

## Privacidade

A versão passou a declarar INTERNET, restrita a HTTPS no manifesto. Os textos e PRIVACY.md explicam a consulta de versões. O usuário pode desligar a busca automática; nenhum arquivo ou identificador do aparelho é enviado pelo verificador. A rede e o GitHub recebem metadados comuns de conexão.
