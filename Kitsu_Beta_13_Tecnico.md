# Kitsu Beta 13

Pré-lançamento Android 1.8.4-beta.13 (123). O Kitsu Beta usa o pacote independente `io.github.feliperosa35_create.kitsu.beta`. Esta publicação contém o código-fonte. O canal estável permanece na versão 1.8.4.

## Motor Analógico

As três otimizações agora fazem parte do motor. Os seletores foram removidos e as escolhas salvas na Beta 12 deixam de ter efeito.

- O envio de LUTs FP16 reaproveita o buffer direto quando a capacidade é suficiente. O ADAPT reaproveita seu vetor de amostragem quando o tamanho coincide.
- Cada instância do DirectLut guarda até dois conjuntos ociosos de texturas e framebuffers para brilho e clareza. O reuso exige compatibilidade entre as passagens.
- A pré-compilação assíncrona prepara shaders fora da gravação em contexto EGL compartilhado. Quando o driver impede o compartilhamento, o motor mantém a compilação sob demanda.

O painel de diagnóstico identifica as gravações com B13. Para comparar as câmeras, mantenha iluminação, resolução, filme e FPS pedido iguais e confira as taxas do sensor, visor e arquivo.

## Compilação

Execute `bash tools/build/beta13.sh` com o SDK Android, o NDK e o Rust configurados. O script gera as 48 tabelas nativas de cor a partir das receitas do catálogo, verifica a equivalência em FP16 e RGBA8 e compila o APK em `app/build/outputs/apk/debug/app-debug.apk`. As tabelas geradas ficam fora do Git.

Uma compilação local usa o certificado de depuração da máquina. Para atualizar uma Beta instalada, é necessário assinar com a mesma chave. As atribuições de terceiros estão em THIRD_PARTY_NOTICES.md.
