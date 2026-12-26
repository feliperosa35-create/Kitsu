# Kitsu Steady Plus

Base do projeto — Kitsu EIS Lab, Steady 2.2 e Selfie 3.0. O APK de depuração usa o mesmo identificador do EIS Lab, `io.github.feliperosa35_create.kitsu.eislab`, com código de versão 6. A instalação atualiza o EIS Lab com a mesma chave e mantém o Selfie 3.0 separado.

## Onde encontrar

No modo **Vídeo**, mantenha o ícone de grade pressionado e toque em **Ajuste fino**. As quatro mudanças são opcionais. Em uma instalação sem preferências, o perfil Pós, o horizonte, a compensação de gelatina e a trava de FPS começam desligados. Uma atualização preserva os ajustes manuais já existentes.

## A. Perfil Pós

1. Desative HDR e K-Log, enquadre a cena e espere a câmera medir a exposição.
2. Toque em **Perfil Pós · ligar**. A lente precisa aceitar exposição manual de 1/120 s. O ISO é calculado uma vez e limitado ao intervalo da câmera. Se faltarem sensibilidade e luz, o app avisa.
3. Grave. O Kitsu pede EIS e OIS desligados, pausa o Steady e usa a lente escolhida sem zoom do usuário nem recorte de proporção. A saída é 16:9. Com um look ativo, o vídeo passa pela GPU. Sem look nem recorte, o Kitsu pode usar a saída direta para o gravador.
4. Procure o clipe em **DCIM/Camera** e o JSON de mesmo nome com sufixo `_post.json` em **Download/Kitsu**. Ele é gravado somente após o salvamento bem-sucedido do vídeo.
5. Desligue o perfil no mesmo menu para recuperar os ajustes anteriores. Ao reabrir a câmera com a preferência ligada, o Kitsu faz nova leitura da exposição.

A conta usa `ISO_alvo = arredondar(ISO_medido × exposição_medida_ns / 8.333.333)`. A escala do obturador encontrada no projeto vai de 1/24 a 1/1000 com 1.000 passos. Para 1/120, a posição calculada é 432. O pedido Camera2 recebe o tempo e o ISO diretamente. Isso impede que a compensação residual de EV ou o modo por ângulo mude o tempo solicitado. O balanço de branco usa o bloqueio atual e o antioscilação segue a rede selecionada de 50 ou 60 Hz.

O JSON guarda o nome real do arquivo, dimensões, FPS e bitrate configurados, codec, instantes de início e fim no relógio BOOTTIME, dados da lente, exposição e estabilização solicitadas. O campo `rolling_shutter` fica nulo até haver medição da lente. Quando disponível, `readout_ms = 1000 × rho / fps`. Mantenha a cadência de calibração para interpretar essa estimativa. Os tempos indicam o intervalo medido pelo aplicativo. A cadência real, a duração do contêiner e a sincronia do áudio devem ser verificadas no arquivo. O JSON não contém uma trilha de giroscópio.

## B. Calibrar gelatina

Com o perfil Pós desligado, use vídeo SDR e selecione **Calibrar gelatina (assistente)**. Enquadre uma borda vertical nítida com alguma textura, por exemplo, um batente de porta bem iluminado. Mantenha a borda visível na parte de cima e de baixo do quadro.

Toque em **Começar**, aguarde três segundos e deslize o telefone para a esquerda e de volta sem girar o pulso. Continue o movimento de forma semelhante durante as quatro verificações. O visor usa temporariamente Natural se o Steady estiver desligado. A preferência anterior é mantida. Para cancelar, mantenha a grade pressionada novamente.

A coleta usa a miniatura bruta de 90 × 160 reduzida a luminância de 45 × 80. Aceita intervalos de 20 a 50 ms, confiança acima de 0,6, velocidade entre 25 e 500 px/s e inclinação de até 12 px. O alvo é 60 amostras em até quatro segundos, com mínimo de 20. Um contorno isolado e perfeitamente uniforme pode não oferecer textura suficiente ao rastreador.

A razão entre inclinação e velocidade conserva o sinal do movimento horizontal na ida e na volta. O módulo da mediana fornece o tempo de leitura. O assistente descarta valores fora de 5 a 45 ms e frações de quadro fora de 0,15 a 1,35. Com a biblioteca v4, cada combinação de eixo e sentido é aplicada por cerca de 1,2 s. O menor valor médio de `hypot(state[14], state[15])` determina a escolha. Essa medida acompanha o deslocamento da matriz de recorte. Ela é um indicador indireto da gelatina e depende de repetir o movimento com regularidade. Um empate total ou uma coleta inválida preserva o ajuste anterior.

Os resultados usam as preferências `steady/rs`, `rs_axis` e `rs_sign`. A medição para o JSON é guardada separadamente do controle manual. A opção **Gelatina desligada** zera a correção aplicada e deixa disponível a última medição para o perfil Pós.

## C. Horizonte

Com a tela em retrato, apoie a base do aparelho em uma superfície nivelada e mantenha-o em pé, imóvel. Selecione **Calibrar horizonte** e aguarde um segundo. Depois, ligue **Horizonte** e escolha um modo Steady. Com o aparelho deitado de costas, a projeção da gravidade na tela pode ser insuficiente para medir a inclinação.

O portão abre abaixo de 0,45 m/s² e fecha acima de 0,80 m/s². A transição tem constante de tempo de 0,4 s. A correção usa sinal negativo, limite de ±8° e a referência gravada em `horizon_off`. O cálculo respeita a proporção da imagem e ajusta a escala se a rotação levar um canto para fora da textura. Nessa situação há recorte adicional. O Cinema+ usa a inclinação correspondente ao quadro atrasado. A função depende do acelerômetro e do Steady v2 ou superior.

## D. Trava de 30 fps

Em **Ajuste fino**, ligue **Trava de 30 fps (BASIC/LITE)**. Com o Steady ativo, o limite reduz apenas seleções acima de 30 fps nos perfis BASIC e LITE. O perfil FULL, as seleções de 24, 25 e 30 fps e o funcionamento sem Steady permanecem inalterados. A classificação vem do perfil detectado pelo Kitsu. Um POCO C65 classificado como FULL não recebe o limite. A faixa fixa de 30 fps é solicitada quando a câmera a anuncia. A taxa entregue ainda depende do aparelho.

## Verificações

A compilação ARM64 usa a biblioteca Rust v4. As demais arquiteturas preservam os binários do EIS Lab. O teste local de Kotlin e JNI verifica exposição, cadência, portão, transição, 2.268 combinações de recorte, leitura bidirecional sintética e os quatro pedidos de ajuste. No exemplo de deslocamento de quatro pixels e inclinação de três pixels a 30 fps, a medição sintética deu 25 ms e ρ de 0,75. A suíte Rust executou 57 testes com sucesso e deixou três ignorados por padrão.

Para compilar no PowerShell a partir da pasta FoxyCam, com JDK 21 e SDK Android 36, use os binários incluídos.

```powershell
.\gradlew.bat -PeisLab=true -Prust=false :app:assembleDebug
```

O ensaio de computador está em `tools/SteadyPlusCheck.kt`. Com Rust, Kotlin e Java disponíveis, execute

```powershell
Set-Location native/foxycore
cargo test --locked
cargo build --release --locked
Set-Location ../..
$src = "app/src/main/java/com/example/procam"
kotlinc "$src/NativeCore.kt" "$src/SteadyPlusMath.kt" tools/SteadyPlusCheck.kt -include-runtime -d plus-check.jar
java "-Djava.library.path=native/foxycore/target/release" -jar plus-check.jar
```

## Pendências no POCO C65

O celular não estava conectado por ADB. Os itens abaixo requerem o aparelho.

- Grave 10 s no perfil Pós em 1080p30, alternando sombra e luz. Confira os valores registrados sob a etiqueta `KitsuPost`, o arquivo JSON, o áudio e a duração com ffprobe.
- Repita a calibração três vezes na mesma lente e cadência. Verifique a meta de variação inferior a 15% e compare o pan antes e depois. Acompanhe também o Δ do painel.
- Incline o aparelho 5° em repouso, caminhe 10 s e confira a transição. Verifique os cantos com Natural e Cinema.
- Compare Cinema e Caminhada em um percurso fixo a 1080p30, sem LUT. Confira a cadência do arquivo e o p95 por etapa do SteadyProbe.
