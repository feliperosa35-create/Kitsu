# Kitsu Motion híbrido

Abra **Foto → Guias → Kitsu Motion**. O modo Econômica vem selecionado para reduzir o trabalho da câmera. Toque em **Econômica · ativar híbrida** para ver as dimensões previstas do JPEG. Se a opção estiver indisponível, toque em **motivo** para ver a limitação detectada.

Use **Adaptativa** para encerrar cedo em cenas estáveis ou quando a área com movimento recorrente deixa de crescer. Em uma cena quieta, a captura precisa de pelo menos cinco quadros aceitos no perfil Básico ou Lite e seis no Completo. Para aguardar alguém entrar no quadro ou captar o trajeto inteiro, use **Completa**. O intervalo **Longa** sempre usa a sequência completa. O editor informa os quadros aceitos, o número da referência e o tamanho de saída em retrato.

## Captura e processamento

- A referência é escolhida entre os três primeiros quadros por contraste em duas escalas, exposição e estabilidade entre amostras. No modo híbrido esses quadros vêm de três pedidos de JPEG. O editor conserva o JPEG escolhido. Essa etapa pode aumentar o intervalo inicial e o pico de memória.
- A captura híbrida depende de saídas YUV e JPEG de proporções compatíveis, sensor a 90° ou 270°, orientação natural da tela e memória livre. O teto antes do recorte é de 12,6 MP no perfil Completo e 6,5 MP no Lite. O perfil Básico e o modo seguro usam a captura econômica. Uma lente que recuse a sessão tripla pode voltar à captura YUV ou ao visor.
- A busca global estima translação e rotação e refina a posição em passos de até 1/8 de pixel. A correção local busca resíduos de 2 a 4 pixels, conforme o tamanho da imagem. Exige textura, redução do erro e concordância entre blocos vizinhos. Cenas sem textura, objetos muito próximos ou grandes deslocamentos ainda podem gerar erros.
- O compensador usa a mediana das diferenças de luminância para pequenas variações de exposição. A máscara combina os dois maiores valores de mudança por pixel com o suporte espacial. Assim, pontos isolados perdem peso e um rastro coerente pode aparecer mesmo passando por um pixel uma única vez.
- O Rust calcula o registro inicial, aplica a malha local, acumula as evidências da máscara e combina os cinco efeitos. O ARM64 usa NEON no acumulador de 16 pixels. O Kotlin calcula a malha e mantém uma implementação alternativa. Os quadros auxiliares compartilham a cor em blocos 2 × 2, o que pode suavizar detalhes coloridos.
- No JPEG híbrido, a máscara e o efeito são interpolados em faixas de 32 linhas com orientação pelas bordas de luminância. Regiões estáticas e totalmente protegidas conservam os pixels da foto base antes da recompressão JPEG. O detalhe do efeito depende dos quadros auxiliares. Acima de 960 pixels, a prévia do editor trabalha com metade da largura e da altura.
- Se a exportação híbrida falhar, a tela permite tentar novamente na resolução econômica. O app pede outro toque em Salvar.

## Compilação para Android

Na pasta FoxyCam, use o Android Studio ou o Gradle Wrapper. A configuração padrão usa o NDK, o cargo-ndk e o alvo Rust aarch64-linux-android. O ZIP inclui a biblioteca ARM64 em app/src/main/jniLibs. O diretório jniLibs está no .gitignore do projeto original.

```powershell
.\gradlew.bat :app:assembleDebug
```

Para usar a biblioteca já compilada do ZIP sem executar o Cargo, rode o comando abaixo. Se a biblioteca estiver ausente ou não expuser os métodos do Motion, o código Kotlin pode executar os cálculos.

```powershell
.\gradlew.bat :app:assembleDebug -Prust=false
```

## Testes no computador

Os comandos abaixo usam PowerShell, JDK 17 ou superior, Kotlin CLI 1.9.24 e a cadeia de compilação Rust do computador. Execute na pasta FoxyCam. Os testes ficam fora do APK. O primeiro teste de integração deve imprimir `Native library loaded: true` e o segundo, `false`.

```powershell
$manifest = 'native/foxycore/Cargo.toml'
cargo test --manifest-path $manifest --locked --release --lib
cargo build --manifest-path $manifest --locked --release
$src = 'app/src/main/java/com/example/procam'
$jar = Join-Path $env:TEMP 'kitsu-motion-checks.jar'
kotlinc "$src/NativeCore.kt" "$src/MotionEngine.kt" "$src/MotionYuv.kt" "$src/MotionAnalysis.kt" "$src/MotionFusion.kt" tools/motion/Check.kt tools/motion/HybridChecks.kt tools/motion/Bench.kt -jvm-target 17 -include-runtime -d $jar
$native = (Resolve-Path 'native/foxycore/target/release').Path
java "-Djava.library.path=$native" -cp $jar com.example.procam.CheckKt
java "-Djava.library.path=$env:TEMP/kitsu-sem-jni" -cp $jar com.example.procam.CheckKt
java "-Djava.library.path=$native" -cp $jar com.example.procam.HybridChecksKt
java "-Djava.library.path=$env:TEMP/kitsu-sem-jni" -cp $jar com.example.procam.HybridChecksKt
java -Xms64m -Xmx512m "-Djava.library.path=$native" -cp $jar com.example.procam.BenchKt
```

Se CARGO_TARGET_DIR estiver configurado, ajuste $native para a pasta release desse diretório. Para comparar com a edição Rust anterior, use o Bench.kt daquela versão e a biblioteca nativa correspondente. Execute três vezes por versão, alternando a ordem entre rodadas.

## Como interpretar as medições

Na comparação em Windows x64 com Java 21, as duas versões aceitaram os 12 quadros sintéticos de 1440 × 1440. A mediana de três rodadas da soma de add, mask e compose passou de 624 ms na edição Rust anterior para 666 ms nesta edição, cerca de 7% a mais. Esse ensaio fixa os 12 quadros e inclui a composição dos cinco efeitos. Ficam de fora a seleção inicial, a câmera, a conversão YUV, a prévia e a exportação em alta resolução.

A sequência reteve cerca de 56 MiB no heap da JVM nas duas versões após a coleta de lixo. Esse valor exclui a foto de alta resolução e as alocações nativas temporárias. Em dez transformações globais de 360 × 480, o erro médio de deslocamento ficou em 0,062 pixel nas duas versões. O teste separado com deslocamento local de dois pixels preservou a região de controle de 19.600 pixels. O teste estático encerrou a captura adaptativa em 6 de 12 quadros.

Os testes sintéticos cobrem também variação de luz, pico isolado, movimento transitório, seleção da referência, quatro rotações, espelhamento e fusão em faixas com dimensões de 3000 × 4000. A câmera física, a codificação JPEG pelo Android, o consumo de bateria e o tempo em ARM64 ainda dependem de medição no aparelho.

Para verificar em um celular, faça séries com o mesmo enquadramento e a mesma iluminação. Inclua fundo texturizado com uma pessoa andando, cena quase lisa, luzes coloridas em movimento e câmera frontal. Teste o pincel, a rotação do JPEG, o cancelamento durante a captura e a volta ao visor. Compare RAM, temperatura e bateria no mesmo aparelho antes de tirar conclusões sobre o consumo em uso real.
