# Kitsu Selfie 3.0

Esta versão de teste parte de `Kitsu_LUT_Live_2_1_Projeto_v3(1).zip`. A alteração se concentra na câmera frontal em Foto. O código de gravação, os LUTs de vídeo e o Steady vieram da base, sem ajustes nesta entrega.

## Como experimentar no POCO C65

1. Escolha **Foto**, mude para a câmera frontal e escolha JPEG ou YUV. O formato RAW para salvar DNG não usa a ampliação.
2. Abra **Selfie**, selecione **Máxima qualidade** e procure **Resolução e acabamento**.
3. Comece com **Multiquadro 1,5×**, **Reamostrar em luz linear** ligado e **Richardson–Lucy leve**. Deixe a nitidez local no valor inicial para a primeira comparação.
4. Ative **Salvar também a referência** no tratamento de selfie. A foto com sufixo `_REF` permite comparar o quadro de referência da mesma sequência com a foto final `_SELFIE`. A referência passa pela conversão para JPEG.
5. Prefira luz constante. Segure o telefone normalmente, sem balançá-lo de propósito. Mantenha a expressão por um instante. Reabra o painel depois da gravação da foto e procure o método, as dimensões e o número de quadros. A descrição do JPEG também recebe os dados de processamento. O corte de proporção no salvamento pode alterar as dimensões finais.

O painel pode indicar **Lanczos · sem deslocamentos úteis** mesmo com Multiquadro selecionado. Isso ocorre quando faltam observações independentes ou alinhamento confiável. O total de quadros úteis do painel considera a fusão para luz e ruído. A etapa de ampliação seleciona um subconjunto mais restrito.

## Opções de resolução

| Opção | Quando usar | Comportamento |
|---|---|---|
| Automática | Uso cotidiano | Em Automático e Rápido preserva o tamanho. Em Máxima qualidade tenta Multiquadro via YUV ou Lanczos após a fusão Bayer. Na captura clássica respeita a barra de resolução. |
| Tamanho original | Prioridade ao tempo de processamento | Mantém o tratamento da selfie e desliga a ampliação e seu acabamento extra. |
| Lanczos 1,5× | Expressões rápidas ou um só quadro | Interpola a imagem já tratada. Pode receber nitidez extra. |
| Multiquadro 1,5× | Rosto relativamente imóvel e luz constante | Aproveita pequenos deslocamentos da mão para reconstruir detalhe de luminância. Prioriza YUV mesmo quando a frontal aceita Bayer. Há suporte também à pilha JPEG clássica. |
| Neural 1,5× · experimental | Comparação opcional | Usa um modelo local de luminância de escala fixa. Pode criar textura artificial em barba, pele e cabelo. A nitidez final extra fica desativada. |

As preferências ficam salvas. A opção Neural exige seleção explícita. Para saber se a nitidez ajuda, compare primeiro Richardson–Lucy com **Sem nitidez extra** mantendo o mesmo tipo de ampliação. Há também **Unsharp suave**. O controle de nitidez local da selfie atua em uma etapa anterior.

## O que o algoritmo faz

### 1. Detalhe multiquadro

A fusão original continua responsável por cor, exposição e redução de ruído. Antes de perder a posição das amostras, o código preserva a luminância do quadro de referência e de até três quadros adicionais. A fusão YUV exclui exposições escuras de HDR da reconstrução de detalhe. Na captura clássica, `stackMerge` recolhe os planos durante a leitura das faixas JPEG.

O Rust refina o movimento em blocos de 32 ou 64 pixels. Parte do deslocamento inicial, busca em uma janela de ±2 pixels e aplica duas iterações de mínimos quadrados com pesos robustos. O ajuste admite pequenas diferenças de exposição. O bloco precisa de duas fases adicionais a pelo menos 0,14 pixel da grade inteira e com separação de pelo menos 0,17 pixel em um dos eixos. Pelo menos 1% dos blocos deve passar na seleção.

Cada amostra válida é projetada na posição fracionária da grade ampliada. A contribuição é a diferença entre a observação e o valor previsto pela referência. Para um ponto de saída, a correção é

```text
e_i = observação_i − previsão_i
ΔY = limitar(Σ(w_i × limitar(e_i, −18, 18)) / (0,28 + Σw_i), −11, 11)
Y_final = Y_base + ΔY
```

O peso considera a posição, a concordância fotométrica nos dois sentidos, o contraste local e a proximidade à borda do bloco. Regiões inconsistentes, como uma piscada ou uma oclusão, tendem a permanecer na base Lanczos. Sem contribuições aceitas, a imagem inteira usa Lanczos. Essa estratégia híbrida preserva tons e cores do processamento anterior e restringe o risco de duplicar contornos. Pode haver erros em movimento complexo.

### 2. Reamostragem em luz linear

O Lanczos-3 usa pesos separáveis pré-calculados nos dois eixos. Com a opção ligada, cada canal RGB é convertido de sRGB para luz linear antes da soma e reconvertido na saída. As tabelas têm 256 entradas de decodificação e 16.385 de codificação. Para conter halos dos lóbulos negativos, cada canal fica dentro do intervalo observado nos quatro vizinhos da posição de origem.

Na entrada NV21, o RGB de exibição é aproximado a partir de YUV. A crominância é interpolada separadamente na saída. A projeção multiquadro e a rede trabalham no sinal de luminância de 8 bits. A opção linear refere-se à reamostragem da base. O cálculo não recupera informação já perdida pelo processamento da câmera.

### 3. Richardson–Lucy leve

A deconvolução é aplicada à luminância linearizada. O modelo de desfoque H usa o vetor [0,16 / 0,68 / 0,16] nos dois eixos. Em cada uma de duas iterações, a estimativa E é atualizada por

```text
E ← E × Hᵀ(limitar(Y / máx(H(E), 0,0005), 0,55, 1,65))
```

A correção tem ganho 0,64 ponderado pelo contraste e por uma estimativa de ruído baseada no ISO. O resultado respeita os extremos locais e uma variação máxima de seis níveis. O modelo de desfoque é genérico. Ele não foi medido na lente do POCO.

### 4. Rede opcional

Uma janela 4 × 4 de luminância alimenta 24 unidades ReLU e nove saídas para as fases da grade 3 × 3 correspondente a um passo de 2 × 2 na entrada. O modelo prevê uma correção de detalhe sobre Lanczos. Há 633 parâmetros FP32, totalizando 2.532 bytes, incorporados à biblioteca Rust. O telefone executa a inferência localmente, sem serviço externo ou download de pesos.

O treino local usa 576 mil amostras sintéticas de contornos, curvas e linhas, com 8 mil amostras separadas para verificação. Nenhuma selfie pessoal foi utilizada. É um modelo pequeno desenvolvido para este projeto. Não houve validação com retratos reais. Para preservar traços e textura natural, prefira Multiquadro como ponto de partida.

## Limites de captura

O fator 1,5× se aplica aos dois eixos. Uma entrada de 3.264 × 2.448 pode gerar 4.896 × 3.672, aproximadamente 18 MP. Essa contagem é o tamanho do arquivo em pixels. O detalhe recuperado depende da óptica, do foco, da luz e dos deslocamentos. A resolução de entrada é negociada com a câmera e depende do perfil do dispositivo e da memória.

- Limite de saída de 20 MP. Lanczos e Multiquadro reduzem a escala quando necessário. Neural exige a proporção fixa de 3 para 2 e dimensões de saída válidas. Se isso for inviável, mantém o tamanho original.
- Até quatro threads processam faixas de 48 linhas com sobreposição para o acabamento. A imagem de saída e os planos auxiliares ainda exigem memória. A verificação de espaço é uma estimativa.
- Em carga térmica moderada, a seleção explícita de Multiquadro pode pedir uma sequência curta de até três quadros YUV, com até 8,89 MP, exposição de até 50 ms, sem movimento detectado, sem flash e com recursos suficientes. Em estado severo, o tratamento evita iniciar a ampliação. O modo clássico também verifica a temperatura no disparo.
- Se a ampliação falhar de forma recuperável ou faltar margem para a saída, o app tenta salvar a imagem processada no tamanho original. Isso não garante recuperação de uma falha do driver ou de encerramento pelo Android.

## Verificação efetuada

| Ensaio | Resultado |
|---|---|
| Rust no computador | 57 testes passaram, zero falhas e três ignorados por padrão. O ensaio de 8 MP foi executado à parte. |
| Kotlin → JNI → Rust no Windows | Passaram fusão, Lanczos, retorno sem fases úteis, rede, opção sRGB, dimensionamento, preservação das entradas e rejeição de dados inválidos. |
| Grade sintética 192 × 128 → 288 × 192 | Erro quadrático médio de luminância de 40,8326 com Lanczos e 22,6314 com Multiquadro. Ambos usaram luz linear, sem nitidez extra. A referência analítica tinha quatro fases, excluída a margem de cinco pixels da medição. |
| Casos adversos | Quadros idênticos, fases duplicadas e deslocamentos inteiros produziram a base Lanczos. A região interna da oclusão artificial também permaneceu na base. Os testes incluem bordas, campos uniformes e continuidade entre faixas. |
| APK Android | Compilação de depuração concluída. Assinatura v2, alinhamento do APK e segmentos ELF de 16 KiB verificados. As quatro bibliotecas são idênticas às incluídas no projeto e contêm o ponto de entrada JNI e os pesos. |

### Ensaio de tamanho real no computador

O teste sintético em Rust otimizado processou NV21 de 3.264 × 2.448 para 4.896 × 3.672, com quatro threads. Uma execução por método produziu os seguintes tempos.

| Processamento | Tempo |
|---|---:|
| Lanczos linear e Richardson–Lucy | 657 ms |
| Multiquadro linear e Richardson–Lucy | 835 ms |
| Neural linear, sem nitidez adicional | 503 ms |

Os tempos abrangem o renderizador nativo. Ficam de fora a captura, a fusão anterior, as cópias JNI, a compressão JPEG e a escrita na galeria. Não há previsão de tempo para o Helio G85 a partir desses números. O POCO C65 não estava disponível por ADB. Ainda faltam medições térmicas, avaliação de rostos reais e validação da câmera, da interface e do caminho Android Bitmap no aparelho.

Para comparar retratos, use a mesma distância e luz e iguale o tamanho de exibição dos arquivos. Observe cílios, barba, fios contra o céu e transições de pele. Repita com pouca luz e em uma sequência com movimento. Procure bordas duplicadas, pele encerada, halos e detalhes artificiais. Se o rosto estiver em movimento, experimente Lanczos. Para reduzir o tempo, escolha Tamanho original.

## Arquivos e reprodução

O APK de teste usa o pacote `io.github.feliperosa35_create.kitsu.livelutlab2` e o código de versão 4. O APK do LUT Live 2.1 conferido localmente tem o mesmo pacote e certificado, com código 2. O Android deve oferecê-lo como atualização dessa instalação. Uma cópia instalada com outra chave pode recusar a atualização. A chave privada não acompanha o ZIP.

SHA-256 de `Kitsu_Selfie_3_0.apk`

```text
01e3ea52a5d4fdeac1c5c16fc439298dd8a92da0ccf2f5098dbde839f5c70327
```

Para compilar com as bibliotecas incluídas, abra a pasta `FoxyCam` no PowerShell com JDK 21 e SDK Android 36 configurados. O projeto usa Gradle 8.11.1. Na primeira execução, o Gradle pode precisar obter dependências.

```powershell
.\gradlew.bat -PliveLutLab=true -Prust=false :app:assembleDebug
```

Para testar o núcleo Rust a partir da mesma pasta, use

```powershell
Set-Location native/foxycore
cargo test --locked
cargo test --locked sr::tests -- --nocapture
cargo test --release --locked sr::tests::bench_8mp -- --ignored --nocapture
Set-Location ../..
```

A integração JVM usa `tools/SelfieCheck.kt` e `tools/selfie/ResolutionCheck.kt` com a biblioteca do computador gerada por `cargo build --release --locked` em `native/foxycore`. Compile os testes junto de SelfieUpscale, NativeCore, SelfieFusion, SelfieFinish, SelfieChroma e BayerSelfie. Inclua android.jar da API 36 no classpath e a pasta target/release em java.library.path.

Os módulos `burst.rs`, `lanczos.rs`, `sr.rs` e `sr_jni.rs` ficam em `native/foxycore/src`. Para treinar de novo e inspecionar os pesos sem substituir os incluídos, execute na raiz do projeto

```powershell
rustc -O --edition=2021 tools/selfie/train_sr.rs -o train_sr.exe
.\train_sr.exe sr32_teste.bin
```

Para incorporar alterações nos pesos ou no Rust, atualize as fontes e recompile as bibliotecas antes de montar o APK. Use `-Prust=true` com cargo-ndk, Android NDK e os destinos Rust arm64-v8a, armeabi-v7a, x86 e x86_64 configurados. Esta entrega usou o NDK 30.0.16248370 e bibliotecas Rust em release.
