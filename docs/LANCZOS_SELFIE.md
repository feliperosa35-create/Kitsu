> **Histórico** — Este texto descreve a versão anterior. Para o APK atual, consulte [Kitsu Selfie 3.0](../Kitsu_Selfie_3_0_Tecnico.md).

# Resolução da selfie (Lanczos-3 em Rust)

Controle **Resolução da selfie** na seção Selfie clássica (0 = original; 100 = 1,5x). Padrão: desligado.

Ordem: empilhar -> denoise -> grão -> **Lanczos-3 -> unsharp de luminância** -> JPEG 95. Não cria detalhe: melhora a nitidez aparente.

## Como é feito
- `native/foxycore/src/lanczos.rs`: filtro separável com pesos pré-calculados; threads por `std::thread::scope` (mesmo padrão do resto do foxycore, sem rayon), faixas de 32 linhas de saída com uma janela pequena de linhas já reamostradas na horizontal (sem imagem intermediária).
- Unsharp só na luminância: limiar (ruído e poros abaixo de 3/255 não são realçados), realce máximo de 32 por pixel (sem halo forte), raio 1,0 px, quantidade 0,35.
- Ponte JNI com buffers diretos (`Bitmap.copyPixelsToBuffer`): sem cópia para o heap do Java.
- Sem a `.so` (ou com uma antiga): a selfie sai no tamanho original. Não há caminho em Kotlin (seria lento demais).

## Limites
- Teto de 20 MP na saída (8 MP a 1,5x = 18 MP). Pico de ~150 MB de memória nativa nessa conta.
- A `.so` precisa ser recompilada (`-Prust=true`, como no resto do projeto).
- Resultado conferido só por testes no PC (identidade em 1x, cor constante, rampa, overshoot de borda, thread-invariância, limiar). No PC, 8 MP -> 18 MP leva ~0,8 s em 1 thread. No C65 mede-se no log `FoxyCam` (`filtro+grao ... JPEG ... total`) e a descrição EXIF da foto traz `Lanczos 1.50x (WxH)`.
- Cobre o caminho `SelfieDenoise.process` (selfie clássica). O Super Selfie (SelfieController/Bayer) não passa por aqui.
- A conta é em sRGB (gama), não em luz linear.
