# Auditoria de maturidade do Kitsu para a Play Store

**Data:** 18/12/2026  
**Escopo:** código Android (88 arquivos Kotlin, 17.694 linhas), núcleo Rust (1.801 linhas), quatro bibliotecas `.so`, manifesto, recursos, Gradle e documentação.  
**Método:** leitura estática, compilação do release, lint, testes nativos e inspeção do AAB gerado. Não houve teste em aparelho físico, teste instrumentado nem acesso ao Play Console.

## Veredito

O Kitsu já tem uma base funcional incomum para um app independente de câmera: controles Camera2 avançados, modos de filme, tratamento de RAW, perfis por aparelho, fallback de GPU/CPU e núcleo Rust testado. O release compila e gera um AAB pequeno; as bibliotecas nativas estão alinhadas para páginas de 16 KB. Isso é um bom ponto de partida técnico.

O que separa o app de um produto **maduro** para a Play Store, hoje, não é falta de recursos de câmera. São cinco lacunas estruturais:

1. processo de build, versão e distribuição não reproduzível;
2. ausência de testes do app e de um gate de qualidade no CI;
3. dívida de ciclo de vida/arquitetura concentrada numa única Activity;
4. acessibilidade, internacionalização e adaptação a telas grandes insuficientes;
5. privacidade, permissões e ficha da loja ainda não formalizadas para publicação.

**Classificação sugerida:** pronto para desenvolvimento e testes internos; ainda não pronto para uma versão de produção madura sem fechar os itens P0 e P1 abaixo.

## O que já está bem encaminhado

- `minSdk 29` e `targetSdk 36` estão alinhados com uma base moderna de aparelhos e com a exigência de target recente da Play.
- Release com R8 e remoção de recursos; o AAB gerado nesta auditoria tem menos de 3 MB e não depende de bibliotecas de UI pesadas.
- O manifesto declara apenas `CAMERA` e `RECORD_AUDIO`; não há `INTERNET`, localização, armazenamento amplo, anúncios ou SDK de rastreamento. É uma excelente linha de base de privacidade.
- O app grava mídia via `MediaStore` em `DCIM/Camera` e usa o seletor de documentos do sistema para LUTs/presets, sem permissão de armazenamento.
- A gravação é encerrada quando a Activity vai para segundo plano, em vez de continuar câmera/microfone ocultos.
- Há preocupação real com desempenho e compatibilidade: perfis FULL/LITE/BASIC, modo seguro após falhas de inicialização, fallback de GPU para CPU e limite de pixels por perfil.
- O núcleo Rust tem testes de regressão para algoritmos de selfie, cor e K-Log; o teste diferencial contra o algoritmo Kotlin é uma boa prática.
- As quatro `.so` têm segmentos `LOAD` alinhados em `0x4000` (16 KB), como pede a Play para Android 15+.

## Evidências verificadas nesta auditoria

| Verificação | Resultado |
|---|---|
| Build com o JBR atual do Android Studio (OpenJDK 25.0.4) | **Falhou** no wrapper Gradle 8.11.1 com `IllegalArgumentException: 25.0.4` |
| `:app:testReleaseUnitTest -Prust=false` com JDK 21 | **BUILD SUCCESSFUL**, mas a tarefa foi `NO-SOURCE`: há zero testes unitários Android |
| `:app:lintRelease -Prust=false` com JDK 21 | **FALHOU**: 3 erros e 555 avisos |
| `:app:bundleRelease -Prust=false --offline` com JDK 21 | **BUILD SUCCESSFUL**; AAB de 2.863.160 bytes, sem assinatura porque não existe `keystore.properties` |
| `cargo test --release --locked` | **14 passaram, 0 falharam, 1 ignorado** |
| Manifesto mesclado do release | `versionCode=1`, `versionName=1.0.0`, `largeHeap=true`, orientação fixa em retrato |
| Compilador Kotlin do release | 26 avisos, incluindo 14 usos de receiver anulável sem checagem segura |

Os erros do lint completo são dois `MissingPermission` em `AudioRecord.Builder` ([AudioTools.kt](../app/src/main/java/com/example/procam/AudioTools.kt#L181), [EncoderModule.kt](../app/src/main/java/com/example/procam/EncoderModule.kt#L354)) e um `HalfFloat` em [KLogGl.kt](../app/src/main/java/com/example/procam/KLogGl.kt#L59). Os caminhos de áudio parecem protegidos por checagem do chamador e `try/catch`, e o `HalfFloat` é provavelmente falso positivo; ainda assim, o lint completo falha e não existe supressão justificada nem CI para decidir isso. O `lintVitalRelease`, executado pelo bundle, passou — ou seja, hoje não há um gate consistente.

Os 555 avisos se concentram em: 127 `HardcodedText`, 124 `SetTextI18n`, 112 `UnusedResources`, 65 avisos de `Switch` do AppCompat, 43 `UseKtx`, 7 `DrawAllocation`, 5 `SmallSp`, 3 `ClickableViewAccessibility`, 2 `SourceLockedOrientationActivity` e 1 `LockedOrientationActivity`, 2 `MonochromeLauncherIcon` e 4 `GradleDependency`. Não são todos bugs, mas o volume e a natureza mostram que acessibilidade, i18n e manutenção de UI não passaram por uma etapa de polimento.

## Achados prioritários

### P0 — bloqueiam uma esteira de release confiável

#### 1. Build e release não são reproduzíveis; versão não evolui

- [app/build.gradle.kts](../app/build.gradle.kts#L15-L16) fixa `versionCode = 1` e `versionName = "1.0.0"` para toda release normal. O segundo envio à Play falha ou exige alteração manual. As propriedades de laboratório (`retinalLab`, `klogLab`) também alteram o `versionCode` da release, o que mistura variantes de teste com a esteira de produção.
- [.gitignore](../.gitignore#L2) ignora `app/src/main/jniLibs/`. Seguindo o [guia de publicação](../LEIA-ME_PUBLICAR.md#L22-L31), um clone ou CI com `-Prust=false` perde as quatro `.so` pré-compiladas. O app continuaria funcionando só com o fallback Kotlin e sem aviso no build, criando uma release diferente da testada.
- O projeto usa AGP 8.9.1, Kotlin 1.9.24 e Gradle 8.11.1 (linha de 2024) e **não compila com o JBR 25 atual do Android Studio**. Funcionou com JDK 21 nesta auditoria, mas isso não está fixado no projeto.
- Não há repositório Git, CI, versionamento por tag, catálogo de versões nem publicação automatizada. A assinatura só existe se o arquivo local `keystore.properties` estiver presente; o AAB gerado aqui saiu sem assinatura.

**Ação:** fixar toolchain (JDK 17/21 via Gradle toolchain e documentação), atualizar Gradle/AGP em passo controlado, criar CI que rode lint + testes + bundle e publique artefato assinado usando segredos, derivar `versionCode` de tag/ambiente, separar variantes de teste em flavors e remover `jniLibs` do ignore ou compilar Rust de forma obrigatória e verificável no CI. Ativar Play App Signing.

#### 2. Não existe rede de segurança automatizada do app

O `testReleaseUnitTest` é `NO-SOURCE`: não há `app/src/test` nem `app/src/androidTest`. Os testes Rust cobrem apenas os núcleos nativos; toda a lógica de câmera, estado, permissões, salvamento, LUT e UI está sem teste executável. Os arquivos em `tools/` são verificações manuais, não integradas ao Gradle/CI. O lint completo falha com 3 erros e 555 avisos.

**Ação:** antes de ampliar a base, criar testes JVM para lógica pura (políticas de K-Log, `DeviceProfile`, parser/montagem de LUT, `KLogMp4`, mapeamento de orientação/EXIF, limites de bitrate, formatos) e testes instrumentados/Robolectric para ciclo de vida, permissões, fluxo de captura e MediaStore. Corrigir os erros de lint (ou suprimir com justificativa) e transformar `lintRelease` + testes em check obrigatório no CI. Adicionar um smoke test de inicialização em aparelho/emulador com câmera virtual e um teste de release assinado.

#### 3. Publicação e conformidade com a Play ainda não têm artefatos

Não há política de privacidade, URL de suporte, texto de ficha, capturas de tela, gráfico de destaque ou checklist de Data Safety no projeto. Existem apenas ícones em `play_store/`. A ausência de `INTERNET` e de SDKs de terceiros facilita a declaração de “sem coleta”, mas isso precisa ser coerente com dois pontos:

- o `SpeechRecognizer` usado pelo comando de voz delega o reconhecimento ao serviço do aparelho; `EXTRA_PREFER_OFFLINE` é preferência, não garantia. O microfone só deve ser usado com ação clara do usuário e a política/Data Safety precisam explicar o provedor de reconhecimento;
- relatórios técnicos de câmera incluem fabricante, modelo, versão do Android, chaves do fabricante, temperaturas e diagnóstico, e podem ser exportados para `Download/Kitsu` ([MainReports.kt](../app/src/main/java/com/example/procam/MainReports.kt#L52-L61)). São dados técnicos, não pessoais, mas devem ser descritos como diagnóstico e só sair por ação explícita (hoje é o caso).

**Ação:** preparar política de privacidade e URL de suporte, declarar Data Safety após revisar o comando de voz, preencher classificação de conteúdo/ads/acesso ao app, separar capturas de telefone e tablet, e definir processo de release (notas, faixa de teste, rollout escalonado).

### P1 — necessários para robustez e experiência de produto maduro

#### 4. `MainActivity` é um “God object” e o ciclo de vida deixa recursos vivos

[MainActivity.kt](../app/src/main/java/com/example/procam/MainActivity.kt) concentra estado de câmera, UI, processamento, áudio, K-Log, selfie e gravação; são cerca de 234 declarações `val/var` internas e 111 views `lateinit`, além de 29 arquivos de extensão que dependem dela. Isso torna cada mudança arriscada e explica a ausência de testes de comportamento.

Há também um vazamento concreto: `ioExec` e `procExec` são `Executors.newSingleThreadExecutor()` criados por instância ([MainActivity.kt](../app/src/main/java/com/example/procam/MainActivity.kt#L70-L72)) e nunca recebem `shutdown()` em `onDestroy()` ([MainActivity.kt](../app/src/main/java/com/example/procam/MainActivity.kt#L453-L456)). As threads continuam vivas e podem reter a Activity, views, bitmaps e jobs enfileirados. Tarefas longas de selfie/RAW continuam depois de `onPause`/`onDestroy`.

**Ação:** extrair estado e regras para um modelo testável (ViewModel/StateFlow ou equivalentes), separar um `CameraSessionController`, `MediaRepository` e `ProcessingQueue`; escopar corrotinas/executores ao lifecycle e cancelar jobs; adicionar LeakCanary/StrictMode em debug e testes de recriação/destruição.

#### 5. Importação de LUT aceita arquivo hostil e pode estourar memória

[FilmLut.kt](../app/src/main/java/com/example/procam/FilmLut.kt#L35-L38) aceita `LUT_3D_SIZE` de 2 até **256** e aloca `FloatArray(n³ × 3)` antes de reduzir o resultado para 33. Um `.cube` 256³ tenta alocar cerca de 201 MB só em floats; [LutStore.import](../app/src/main/java/com/example/procam/FilmLut.kt#L113-L120) ainda lê o arquivo inteiro com `readText()` sem limite de tamanho. A importação roda em uma `Thread` comum ([FilmUi.kt](../app/src/main/java/com/example/procam/FilmUi.kt#L200-L223)), capturando `Exception` mas não `OutOfMemoryError`. Um arquivo grande ou malformado escolhido pelo usuário pode derrubar o app.

**Ação:** limitar tamanho do arquivo e `n` ao suportado (não faz sentido aceitar 256³ para reduzir a 33), validar `DOMAIN_MIN/MAX`, `NaN`, infinito e contagem de linhas; ler em streaming e limitar a quantidade de caracteres; gravar em temporário + rename atômico; tratar colisão de nomes e cancelamento/lifecycle; adicionar fuzz/unit tests para o parser.

#### 6. Permissões, privacidade e recuperação de recusa estão pouco maduras

[MainCamera.kt](../app/src/main/java/com/example/procam/MainCamera.kt#L21-L28) pede `CAMERA` e `RECORD_AUDIO` juntas na primeira abertura, sem explicar por que o microfone é necessário. Se a câmera for negada, [MainActivity.kt](../app/src/main/java/com/example/procam/MainActivity.kt#L610-L615) só mostra um Toast; não há tela de justificativa, botão “tentar novamente” nem atalho para as configurações após “não perguntar mais”. O microfone deveria ser pedido no contexto em que é usado (vídeo com áudio, medidor ou comando de voz), com opção clara de seguir sem áudio.

**Ação:** onboarding de permissões com divulgação clara, pedido contextual de microfone, botão para configurações quando a recusa for permanente, estados vazios com ação de recuperação e testes de todas as combinações de concessão/recusa. O comando de voz contínuo deve ter explicação explícita e um canal de desligamento evidente.

#### 7. Faltam i18n, acessibilidade e adaptação a telas grandes

- Não existe `res/values/strings.xml`: há 127 `HardcodedText` e 124 `SetTextI18n` no lint, com toda a interface em português no código. Isso inviabiliza tradução e consistência de revisão.
- A interface usa muitos `TextView` clicáveis, textos de 9–10 sp, alvos de 44 dp (recomendado ≥48 dp) e um layout de 100+ views; há 22 `contentDescription` nos layouts e apenas 3 chamadas a `performClick` para 5 `OnTouchListener`. O lint aponta dois problemas de acessibilidade de toque e 2 ícones adaptativos sem camada `monochrome`.
- O manifesto fixa retrato e há só `res/layout` e `res/values`, sem `layout-land`, `values-en`, `values-es` ou `layout-sw600dp`. O próprio código tem lógica de paisagem/side pane que fica inacessível no telefone e pode ser ignorada pelo Android 16 em telas grandes (≥600 dp). O sistema força retrato inclusive durante a gravação ([MainRecording.kt](../app/src/main/java/com/example/procam/MainRecording.kt#L152)).

**Ação:** extrair todas as strings para recursos e começar por `pt-BR` + `en-US`; revisar contraste, tamanho de fonte, descrições, estado selecionado/anunciado e áreas de toque ≥48 dp; suportar fonte ampliada e TalkBack; remover a orientação fixa onde possível e criar layouts responsivos para tablet/dobrável/paisagem, com testes visuais e no Pre-launch Report.

#### 8. Desempenho e memória estão bem cuidados no núcleo, mas faltam orçamento e perfil de release

- O splash é mantido artificialmente por pelo menos **1 segundo** em todo cold start ([MainActivity.kt](../app/src/main/java/com/example/procam/MainActivity.kt#L380-L384)). Isso atrasa a abertura sem necessidade.
- `android:largeHeap="true"` ([AndroidManifest.xml](../app/src/main/AndroidManifest.xml#L10-L15)) mascara pressão de memória. O processamento de filme pode manter bitmap de até ~20 MP, destino GL, buffer de leitura e JPEG simultâneos; o limite por perfil ajuda, mas não há medição no aparelho nem estratégia de tile/streaming.
- Não há Baseline Profile nem Macrobenchmark; `ioExec` acumula thumbnail, histograma, salvamento RAW e verificações; `controls.xml` tem mais de 80 views e o layout é inflado no início.
- O bloco de acessibilidade/idioma e esta seção não significam que o app seja lento em todos os aparelhos — significam que não há evidência automatizada e orçamento objetivo de cold start, tempo até o primeiro frame, jank, memória e temperatura por perfil.

**Ação:** remover o atraso artificial do splash, medir startup e memória por perfil, criar Baseline Profile/Macrobenchmark, separar filas de processamento pesado das de UI, reduzir `largeHeap` se a arquitetura de memória permitir e estabelecer limites de regressão no CI/dispositivos.

#### 9. Dependências e ferramentas estão defasadas

O lint já indica versões mais novas: `exifinterface 1.4.2`, `core-ktx 1.20.0`, `appcompat 1.8.0` e `core-splashscreen 1.2.0`; AGP/Kotlin/Gradle são de 2024. Não há version catalog, Renovate/Dependabot, ktlint/detekt. Os 26 avisos do compilador Kotlin incluem 14 acessos a receiver anulável, dois trechos inalcançáveis (por exemplo [NouveauViews.kt](../app/src/main/java/com/example/procam/NouveauViews.kt#L49-L55)) e APIs depreciadas.

**Ação:** migrar para `libs.versions.toml`, atualizar em lotes com testes, ativar detekt/ktlint e tratar warnings novos como erro; remover código morto e substituir APIs depreciadas.

#### 10. O produto ainda se comporta como ferramenta de especialista, não como app de consumo maduro

O [LEIA-ME_DESEMPENHO.md](../LEIA-ME_DESEMPENHO.md#L63-L66) registra que todos os ajustes de câmera voltam ao automático a cada partida fria; só alguns subsistemas persistem preferências. Para um app “Pro” isso surpreende quem montou um setup. A galeria só abre o último arquivo próprio ou um seletor genérico, sem revisar/exportar/compartilhar de forma integrada. Os erros de câmera/encoder são majoritariamente Toasts transitórios, e a recuperação em alguns casos exige sair e voltar.

**Ação:** oferecer perfis/presets nomeados e “lembrar último setup” com botão de reset, galeria interna leve (revisar, compartilhar, excluir), telas de erro recuperáveis com ação “tentar de novo”, onboarding curto centrado em Foto/Vídeo e um modo Pro progressivo. Não é necessário adicionar nuvem, conta ou recursos de câmera novos antes de fechar o básico.

## O que evitar

- Não adicionar anúncios, analytics ou SDK de crash sem antes atualizar manifesto, política de privacidade, Data Safety e consentimento. Hoje a ausência de `INTERNET` é uma vantagem competitiva de privacidade.
- Não mascarar lint com baseline abrangente nem desligar R8 para “resolver” falhas; isso esconde regressões.
- Não continuar empilhando recursos novos no `MainActivity`; a dívida já é o maior freio de qualidade.
- Não publicar primeiro em produção aberta. Use teste interno → fechado → aberto com rollout escalonado e monitore Android vitals.

## Roteiro sugerido

### Fase 0 — base confiável (1–2 semanas)

- [ ] Fixar JDK 17/21 e atualizar a compatibilidade Gradle/AGP com o Android Studio atual.
- [ ] Criar CI: lintRelease, testes JVM, `cargo test`, bundle assinado e artefato versionado por tag.
- [ ] Corrigir ou justificar os 3 erros de lint e reduzir os avisos de i18n/acessibilidade.
- [ ] Versionar as `.so` ou torná-las reproduzíveis no CI; remover a regra que ignora `jniLibs`.
- [ ] Adicionar testes unitários para parser de LUT, `DeviceProfile`, K-Log/KLogMp4, EXIF/orientação e limites de encoder.
- [ ] Limitar entrada de LUT e corrigir leitura/escrita atômica.
- [ ] Remover o atraso de 1 s do splash.
- [ ] Escrever política de privacidade, texto de ficha, Data Safety e checklist de lançamento.

### Fase 1 — beta fechado (2–4 semanas)

- [ ] Fluxo de permissões com justificativa, pedido contextual de microfone e recuperação de recusa.
- [ ] Strings em recursos + inglês; revisão de TalkBack, contraste, fontes e alvos de toque.
- [ ] Layouts responsivos para paisagem/tablet/dobrável e validação no Pre-launch Report.
- [ ] Começar a quebrar o `MainActivity`: estado, sessão de câmera, fila de processamento e repositório de mídia; encerrar executores no lifecycle.
- [ ] Testes instrumentados dos fluxos críticos e LeakCanary/StrictMode em debug.
- [ ] Baseline Profile e orçamentos de startup/memória por perfil de aparelho.
- [ ] Teste em matriz de aparelhos (pelo menos um BASIC, um LITE, um FULL; Android 10, 13, 15/16; câmera LEGACY/LIMITED/FULL, frontal/traseira, sem microfone, armazenamento baixo, interrupção por chamada).

### Fase 2 — lançamento e operação contínua (4–8 semanas)

- [ ] Perfis/presets persistidos e reset explícito; galeria interna leve; erros acionáveis.
- [ ] Monitoramento de estabilidade (crash-free e ANR) com escolha consciente entre telemetria opt-in, crash reporting ou sinais do Play Console.
- [ ] Atualização trimestral de dependências e política de segurança; changelog e processo de suporte.
- [ ] Rollout faseado com critérios de parada e revisão pós-lançamento.

## Critérios de saída para produção

- CI verde com lint, testes Kotlin/JVM, testes Rust e bundle assinado; zero P0 aberto.
- `versionCode` maior que o da versão anterior e `applicationId` estável com Play App Signing.
- Taxas de crash/ANR dentro das metas definidas e sem regressão nos perfis BASIC/LITE/FULL.
- Permissões, recusa permanente, segundo plano, chamadas, armazenamento cheio, rotação/tela grande e sensores ausentes testados.
- TalkBack e fonte ampliada utilizáveis; revisão ortográfica em `pt-BR` e `en-US`; Pre-launch Report sem bloqueadores.
- Ficha, política de privacidade, Data Safety e declaração de anúncios revisadas e coerentes com o binário.

## Limites desta auditoria

Não foram executados testes em hardware real, câmera virtual instrumentada, medição de FPS/memória/temperatura, revisão dinâmica de acessibilidade nem verificação no Play Console. O AAB e os diretórios de build gerados para as verificações são artefatos temporários e não fazem parte da entrega.
