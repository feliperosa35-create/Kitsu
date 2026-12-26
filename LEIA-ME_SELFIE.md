> **Histórico** — Este texto descreve a versão anterior. Para o APK atual, consulte [Kitsu Selfie 3.0](Kitsu_Selfie_3_0_Tecnico.md).

# Kitsu Super Selfie 2.2

Edição de laboratório 1.0.0-selfie2.2, código 6. O APK usa outro identificador e assinatura de depuração para instalação independente. As preferências da 2.1 ficam na instalação anterior. Para compilar com os binários nativos incluídos, execute na pasta FoxyCam

```
gradlew.bat -Prust=false -PretinalLab=true -PparallelLab=true :app:assembleDebug
```

## Novidades

Em Selfie, Ruído de cor controla a limpeza dos canais V e U após a fusão. O padrão é 70. Zero desliga essa etapa. A estimativa de variação cromática evita filtragem em áreas uniformes da imagem inteira. O filtro usa diferenças de luminosidade e cor para reduzir a mistura entre bordas. O modo Rápido limita o raio a duas amostras. A rota Bayer usa esta etapa no lugar da suavização cromática anterior. A correção de sombras da 2.1 continua separada.

Em Vídeo, abra Cor para ver K-Log junto aos perfis Flat. A antiga aba Cinema foi removida. Ângulo e redução de cintilação ficam em Exposição e a lupa fica em Foco. Retinal é o primeiro filtro de filme no Analógico. Segure para editar.

## Uso

Selecione Foto e a câmera frontal. Na aba Selfie, escolha Automático ou Rápido para usar a fusão YUV. Máxima qualidade prioriza a captura Bayer RAW nas câmeras compatíveis, com até quatro quadros e processamento local para JPEG. Em exposição longa ou com movimento, a sequência pode ser mais curta. Confira a rota efetiva na aba. Para salvar o DNG individual, selecione o formato RAW em Foto. Isso suspende o processamento da Super Selfie. Se uma sessão RAW falhar, o app tenta retornar ao YUV e pode ser necessário repetir o disparo.

O padrão de uma instalação nova é Automático. Preferências existentes são preservadas. Em pouca luz, a opção Luz de tela usa um tom quente e eleva temporariamente o brilho da janela do aplicativo. Evite ativá-la se luz intensa causar desconforto. A opção fica desligada por padrão.

A referência em RAW é um JPEG revelado do primeiro quadro com metadados, sem a fusão e o tratamento final. Na rota YUV é o quadro selecionado. O peso dos extras é a fração média da mistura de luminância ou Bayer na área facial aproximada ou central. Uma contribuição de zero pode ocorrer mesmo com vários quadros recebidos. O ajuste de brilho e detalhe continua em quadro único.

## Testes locais

Compile NativeCore.kt, SelfieChroma.kt, SelfieFusion.kt, SelfieFinish.kt, BayerSelfie.kt, tools/SelfieCheck.kt e tools/SelfieReplay.kt juntos com Kotlin/JVM. Execute com.example.procam.SelfieCheckKt para os testes sintéticos e com.example.procam.SelfieReplayKt com a pasta das 13 entradas para o ensaio local. O segundo argumento opcional é a pasta de prévias de luminância. As fotos e prévias privadas não acompanham o projeto.

O ensaio do POCO C65 usa seis DNGs individuais de 3264 × 2448 com uma faixa sem compressão, BGGR e branco 1023, além dos sete JPEGs de referência da mesma resolução. O teste usa matriz identidade no lugar da matriz de cor dinâmica da captura e ignora a crominância dos JPEGs. O valor MAE mede a diferença frente à referência, sem determinar a qualidade perceptual. O teste não reproduz uma rajada real. Confira no aparelho cor da pele, áreas de sombra, movimento, aquecimento e tempo de salvamento. O K-Log e o Retinal de vídeo permanecem fora deste fluxo.

## Alterações da versão 2.1

O equilíbrio tonal preserva os pretos e reduz o clareamento uniforme das sombras. O modo Rápido evita uma etapa iterativa e prioriza contornos. Em RAW, a curva considera a distribuição da luz e mantém mais cor nas sombras.

Os arquivos indicam o modo e o formato efetivo, por exemplo MAX_RAW, MAX_YUV e RAPIDO_YUV. Para comparar, ative a referência e use a mesma iluminação e posição nos dois modos. O nome REF indica a imagem individual do próprio disparo, antes da fusão e do ajuste final.

Para simular a etapa final no segundo lote de JPEGs, compile também tools/PortraitReplay.kt e use com.example.procam.PortraitReplayKt com a pasta das duas referências. Esse teste específico associa o arquivo das 18h55 ao Máximo RAW e o das 20h12 ao Rápido YUV por hipótese. Produz prévias na pasta de entrada. As prévias e fotos do usuário ficam fora do projeto.

## Validação da versão 2.2

Para os testes JVM, compile com Kotlin 1.9.24 e android.jar no classpath, usando os fontes NativeCore, SelfieChroma, SelfieFinish, SelfieFusion, BayerSelfie, RetinalFilm, KLog, KBlue e FilmLut e os testes SelfieCheck, ChromaCheck e PortraitReplay da pasta tools. Execute as classes com.example.procam.SelfieCheckKt e com.example.procam.ChromaCheckKt sem argumentos para os testes sintéticos. ChromaCheckKt também aceita o diretório do ZIP de teste extraído, com originais e filtro_de_cor. PortraitReplayKt recebe a pasta originais.

Nos JPEGs de teste convertidos para NV21, a média das diferenças absolutas horizontais entre vizinhos U e V no recorte central do rosto caiu de 1,521 para 0,657 no primeiro par e de 0,210 para 0,143 no segundo. Nas referências com filtro de cor do ZIP foi 0,574 e 0,162. O plano Y ficou idêntico na etapa isolada. Essa medida inclui textura e compressão. Ela não mede qualidade global, exposição, velocidade no celular ou desempenho da captura completa.
