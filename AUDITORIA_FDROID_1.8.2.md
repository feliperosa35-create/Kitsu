# Kitsu Camera — revisão técnica de licença e procedência
**27/12/2026 · candidata à versão 1.8.2 (versionCode 106)**

## Resultado executivo

O mantenedor Felipe Rosa confirmou que desenvolveu o Kitsu com auxílio de IA,
inspirando-se em ideias disponíveis na internet; confirmou a criação exclusiva
do logotipo/ícones e LUTs para Kitsu e autorizou reconstrução dos materiais
incertos. A declaração está registrada em LICENSE_STATUS.md e CONTRIBUTORS.md.

A licença GPL-3.0-only está aplicada à versão combinada 1.8.2, e aos materiais
próprios, conforme autorização do mantenedor. A concessão MIT original das
versões anteriores permanece válida (licenses/KITSU_MIT_THROUGH_1.8.1.txt).
Avisos e condições de terceiros são mantidos, inclusive no APK.

O uso de ideias e conceitos matemáticos, como tais, é distinto da reprodução
de expressão protegida: ver art. 8º, I, da Lei 9.610/1998. O uso de IA ou de
ideias conhecidas não é prova de titularidade de cada linha. Se houver código
ou material de terceiros que não tenha sido identificado, sua licença ainda
deve ser verificada. Não foi realizada busca exaustiva de patentes e marcas,
nem emitido parecer jurídico.

## O que foi comprovado nesta revisão

| Componente | Evidência e resultado |
|---|---|
| Código próprio | Declaração de Felipe Rosa, único contribuinte humano direto identificado; assistência de IA registrada; histórico Git original completo indisponível. |
| Marca, logo, ícones | Declaração de criação exclusiva. Preservados sem alteração visual. Busca de anterioridade da marca não realizada. |
| LUTs | Todas as nove tabelas .cube foram reconstruídas das fórmulas do próprio projeto (Kotlin, JDK 21). 9/9 arquivos byte a byte idênticos; nenhum perfil mudou. |
| KNCS | tools/kncs/natural.py, NumPy 2.3.5, produziu exatamente a tabela de 143.748 bytes já utilizada. |
| SR32 | Pesos reconstruídos duas vezes do treino de cenas sintéticas próprio em Rust 1.91.1 Linux x86_64. As duas saídas foram idênticas; substituído o arquivo anterior por pesos rastreáveis. |
| Selfie (comparação) | Motor Rust de produção executado com os dois arquivos de pesos em 30 saídas sintéticas (5 padrões × 3 ISOs × 2 formatos: NV21 e RGBA). Todos os 3.801.600 bytes de saída coincidiram. Não garante igualdade para todas as fotos reais. |
| Testes nativos | 61 testes Rust passaram, quatro benchmarks/experimentos ignorados conforme testes originais; nenhuma falha. |
| Testes JVM | 20 testes selecionados passaram, inclusive reprodução das nove LUTs, política de atualização, gravação, fluxo do visor e traduções. |
| Licenças externas | AndroidX/Kotlin/Guava principalmente Apache 2.0; Rust MIT/Apache-2.0/Unicode-3.0 e Unlicense conforme crate; Oklab atribuído a Björn Ottosson; fontes OFL. Não identificada incompatibilidade evidente com GPLv3 nas licenças examinadas. |
| Gradle | Distribuição 8.11.1 e wrapper JAR agora correspondem ao SHA-256 oficial. |
| Build nativo | Quatro ABIs construídas de Cargo.lock, sem .so pré-compiladas no ZIP. Cargo já elimina símbolos; configurado AGP para não alterar os binários com uma segunda etapa de strip dependente do host. |

## Origem das LUTs e pesos

O teste app/src/test/java/com/example/procam/LutSourceTest.kt usa as funções
de produção Obsidiana.pixel/develop, Toned.pixel, KLog.display/decode,
Kncs.decode2 e curva de visualização K-Log 2:

| Arquivo | Resultado |
|---|---|
| Kitsu_Asfalto_33.cube | Idêntico |
| Kitsu_Penumbra_33.cube | Idêntico |
| Kitsu_Obsidiana_33.cube | Idêntico |
| Kitsu_Obsidiana_Flat_33.cube | Idêntico |
| Kitsu_Obsidiana_Flat_para_Rec709_65.cube | Idêntico |
| Kitsu_KLog_Rec709.cube | Idêntico |
| Kitsu_KLog_Rec709_33.cube | Idêntico |
| Kitsu_KLog_Linear.cube | Idêntico |
| Kitsu_KLog2_Rec709_33.cube | Idêntico |

As constantes de espaço de cor da Obsidiana referem-se a parâmetros publicados
de curva e primárias; a implementação não usa uma LUT comercial fornecida por
fabricante. Os comentários de interoperabilidade não são logotipos nem
alegação de endosso. Oklab conserva a licença e atribuição originais.

O SR32 tem 633 float32 little-endian (2.532 bytes). O treinamento de
tools/selfie/train_sr.rs sintetiza amostras e não depende de fotografias, pesos
ou datasets externos. O arquivo antigo não era reproduzido bit a bit. Hashes:
- Antigo: da546370e81a4543d419ae627a064ddf2513acd33263e4fd2bdd59abc210bf3b
- Novo (duas execuções): 4773f3ba03494c033a7d0f17e47e6982ad45961184363b31f492153b6e8d3aac
- Diferença absoluta média dos coeficientes: 0,0001430021; máxima: 0,001178756.
- MSE residual relativo do modelo novo em holdout sintético: 0,5614.
- A comparação de renderização real do motor Rust em dados sintéticos reportou
  MAE e máximo da diferença iguais a zero. O código/arquitetura de produção
  não mudou, somente os pesos. Em fotos reais, resultados podem divergir.

Os hashes exatos de todos os 11 recursos de dados são publicados no inventário
licenses/GENERATED_DATA_SHA256.tsv. O inventário de ativos preexistente foi
atualizado; não há peso antigo na árvore de distribuição.

### Regerar ou verificar

1. Rust 1.91.1, host Linux x86_64: python3 tools/selfie/regenerate_sr.py.
   O script não modifica o projeto; compila o treinador, confere hash e bytes.
   --output grava uma cópia nova em um caminho que ainda não exista.
   A matemática de ponto flutuante pode variar entre plataformas/libm; se
   houver divergência, a verificação falha em vez de trocar silenciosamente.
2. Com SDK/JDK 21 e toolchains instalados:
   ./gradlew -PrustOffline=true -PsignExternally=true :app:testReleaseUnitTest --tests '*LutSourceTest'
   Sem variável, gera em diretório temporário e confere conteúdo integral.
   KITSU_LUT_OUTPUT=/caminho/novo reconstrói as nove LUTs no destino indicado.
3. KNCS: tools/kncs/natural.py (NumPy 2.3.5); executar numa cópia descartável
   do projeto para não sobrescrever inadvertidamente. Verificar SHA-256.
4. Comparação SR32: teste sr::tests::sr_model_replay (Cargo test release). O
   opcional KITSU_SR_REPLAY_OUTPUT aponta para um arquivo de saída de replay.
   Para comparar pesos históricos, executar em dois checkouts e comparar os
   bytes. O modelo velho não é distribuído na candidata.

## Dependências e avisos

Veja THIRD_PARTY_NOTICES.md, licenses/ANDROID_RUNTIME.md,
licenses/RUST_DEPENDENCIES.md, licenses/ASSET_INVENTORY.tsv e o relatório
histórico AUDITORIA_LICENCAS.md. Inventário anterior: 48 entradas runtime
Android (inclusive metadados), 30 entradas Rust de terceiros (inclusive
dependências de build e Windows). Componentes do sistema (Camera2, codecs)
conservam seus termos aplicáveis. Cormorant Garamond, JetBrains Mono e Plus
Jakarta Sans têm descritores de fontes baixáveis OFL; não há arquivos de fonte
binários incorporados. O uso de provedor GMS é opcional, mas ainda precisa de
teste em aparelho sem GMS. Não há SDK de tracking/ads identificado no grafo
examinado. O verificador GitHub consulta releases, pode ser desabilitado e não
baixa nem instala APK automaticamente. F-Droid decidirá sobre AntiFeatures.
A licença não resolve questões de patentes, marca ou políticas dos sistemas.

## Antes da submissão F-Droid

- A receita de tools/fdroid continua desabilitada: é uma minuta não submetida.
  Não há nova release pública nem tag criada nesta revisão.
- APK mantém applicationId io.github.feliperosa35_create.kitsu. Nome externo
  KITSU CAMERA; KITSU no interior. Android minSdk 29, targetSdk 36. Assinatura original
  necessária para atualização da 1.8.1. Fingerprint SHA-256:
  f1c95bedbea23693ba017247ae43a55a5bb2a96e38a6e9c2446c64d088694c38.
- Mantenedor deve assinar e testar em cima da instalação existente, sem
  desinstalar, e comparar Selfie Rápido/Máximo e os efeitos analógicos.
- É necessária equivalência do APK upstream assinado e do APK recompilado
  pelo buildserver F-Droid. A verificação local não prova essa equivalência.
- Após aprovação, sincronizar código completo no GitHub, criar tag v1.8.2,
  release intitulada Kitsu e publicar Kitsu.apk + metadata de atualização.
  Nunca enviar chave de assinatura, senhas ou tokens.
- Validar metadata com fdroidserver, confirmar estratégia Binaries + AllowedAPKSigningKeys,
  testar ausência de GMS obrigatório, remover disable depois das verificações
  e abrir MR em fdroiddata. A inclusão depende do mantenedor do F-Droid.
- A versão pública 1.8.1 permanece MIT, intacta.

## Referências

- https://www.planalto.gov.br/ccivil_03/leis/l9610.htm — art. 8º, I.
- https://f-droid.org/docs/Inclusion_Policy/
- https://f-droid.org/docs/Reproducible_Builds/
- https://f-droid.org/docs/Build_Metadata_Reference/
- https://gradle.org/release-checksums/ — Gradle 8.11.1, distribuição bin e wrapper.
- https://www.gnu.org/licenses/gpl-3.0.html
- https://www.gnu.org/licenses/license-list.html
- https://opensource.org/license/mit

## Resultado final de compilação local

- Release: compilada com sucesso em duas árvores distintas de código-fonte,
  sendo a segunda uma extração limpa sem produtos Gradle ou Cargo anteriores.
  As entradas relevantes de build tinham hashes idênticos.
- **APK inteiro idêntico byte a byte:** dois APKs de 4.786.280 bytes, ambos
  com 560 entradas ZIP, nenhum conteúdo diferente.
  SHA-256 de ambos: 785c82c38f84d5a33df9bea4165e7c96e50ab7fc843f90ae543f65dcafc407e5.
- Quatro bibliotecas Rust idênticas nas duas compilações (arm64-v8a,
  armeabi-v7a, x86, x86_64). Verificado que cada .so embute os novos pesos e
  não os antigos; cada biblioteca empacotada é igual à compilada pelo Cargo.
- aapt confirmou package io.github.feliperosa35_create.kitsu, versionName 1.8.2,
  versionCode 106, launcher KITSU CAMERA, minSdk 29, targetSdk 36.
- zipalign -c -P 16 4: OK; reaplicar o alinhamento resultou nos mesmos bytes.
- APK ainda **sem assinatura**. Assinatura de produção é exclusivamente local,
  com a chave do mantenedor, usando o kit entregue.
- O build limpo usou o mesmo host, mesmas ferramentas e caches de dependências.
  Isso demonstra reprodutibilidade local do APK unsigned, não substitui
  reconstrução independente oficial do F-Droid nem teste em dispositivo.

## Verificação do APK de produção e documentação pública

Após a reconstrução local descrita acima, o mantenedor forneceu o APK assinado
e autorizou prosseguir com a publicação. O certificado de produção coincide
com o da versão 1.8.1, a integridade corresponde ao JSON de atualização e
todas as 560 entradas de conteúdo do APK unsigned coincidem com as do APK
assinado, que contém as entradas adicionais de assinatura. SHA-256 do APK
assinado: 012710f81215e98b79dcbf0ce76e3eb854ae34cd646a6ae1c8015b543983a830.
Os guias públicos e o utilitário de assinatura foram ajustados para não
incluir caminhos privados padrão; nenhum insumo da compilação foi alterado.
O inventário dentro do APK continua refletindo a situação na data de build.
Não foi realizado teste físico nesta sessão nem validação oficial F-Droid.
