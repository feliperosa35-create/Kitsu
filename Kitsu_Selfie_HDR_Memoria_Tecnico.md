# Kitsu Camera — HDR: orçamento de memória e captura nativa
**Revisão de teste privada:** 1.8.3-preview.3 (versionCode 107).
Base pública: commit c59ec711fa07027747cb6ded639df84b3939a104, sem publicação desta revisão.

## 1. Por que a versão anterior solicitava 12 e limitava a 3?

O código limitava a quantidade em dois lugares independentes caso o Android informasse carga térmica moderada (status 2). Também calculava a capacidade supondo que cada imagem NV21 estivesse duas vezes na memória: em ByteArray (Kotlin/JVM) e em Vec de Rust (JNI). O limite dependia ainda do sensor, flash, movimento e exposição longa. Sem o diagnóstico do aparelho, não é possível afirmar qual desses fatores produziu os três quadros no POCO C65.

## 2. Pipeline de captura revisado

1. Camera2 entrega os planos YUV_420_888 com seus strides e posições originais.
2. O empacotador usa scratch de linha reutilizável para produzir NV21 diretamente na memória nativa.
3. Rust calcula uma pequena imagem de luminância para alinhamento ainda durante a captura. A imagem Camera2 é fechada imediatamente após a cópia e o proxy.
4. O controlador associa imagens a timestamps de captura e mantém o filtro de exposição ISO × tempo (±15%); o motor mantém o teste de consistência de luminosidade e movimento.
5. JNI empresta as fontes nativas à fusão sem copiá-las para novos arrays. As etapas de referência, alinhamento local subpixel, fusão robusta, denoise e curva tonal continuam as mesmas. A fusão completa ainda ocorre após a rajada; não há fusão incremental dos pixels durante a captura.
6. Apenas a referência escolhida e o resultado precisam atravessar para ByteArray. Os buffers NV21 restantes são liberados antes da codificação JPEG, EXIF e ampliação.
7. A reserva nativa tem limite de 16 buffers e 256 MiB de fontes no registro. Cada buffer possui no máximo 18.750.000 bytes. Um pool guarda no máximo dois buffers de até 8 MiB quando o aparelho está frio e sem pressão de memória; cancelamento, mudança da câmera e falhas liberam os buffers. Não há arquivos temporários com os quadros HDR; a referência opcional mantém o fluxo de gravação existente.

## 3. Orçamento e matemática

Para uma imagem NV21 de W × H, F = 1,5 × W × H bytes. Para N imagens, as fontes completas antes ocupavam aproximadamente 2NF bytes (Java e Rust). A nova captura mantém NF bytes de fontes, além de referências, saída, proxies, estruturas de alinhamento e scratch. Para 5 MP, F ≈ 7,15 MiB; doze fontes: cerca de 172 MiB antes e 86 MiB agora. Estes números descrevem apenas as fontes, não o pico completo do processo ou a RAM total do Android.

Reserva estimada de heap Java: 24 MiB + 3F (ou 5F quando se solicita ampliação).
Reserva do sistema: máximo(128 MiB, limiar de pouca memória do Android + 32 MiB).
Trabalho: 16 MiB + 4F (ou 6F com ampliação).
Limite de origem: clamp(floor((RAM disponível − reserva − trabalho + cache reaproveitável)/F), 1, 12).
Limite nativo: clamp(floor((orçamento − trabalho)/F), 1, 12), com orçamento conservador de 144 MiB para perfis LITE/BASIC e 224 MiB para FULL.
Se não houver heap para as saídas, ou se o Android informar pouca memória, limita a um quadro. Falha de alocação preserva os quadros já aceitos; caso não exista nenhum, tenta a rota de referência única.

Exemplo sintético (não medição do POCO): F=5 MiB, heap livre=75 MiB, RAM disponível=700 MiB, limiar=128 MiB, perfil LITE. A política anterior tinha floor((75−48)/5)−2=3. A nova não cobra as 12 fontes do heap Java e permite 12 com esses valores.

## 4. Temperatura e outras proteções

| Estado térmico Android | Teto inicial |
|---|---:|
| NONE (0) / LIGHT (1) | 12 |
| MODERATE (2) com exposição abaixo de 50 ms | 8 |
| MODERATE (2) com exposição de 50 ms ou mais | 6 |
| SEVERE (3) ou superior | 1 |

O teto efetivo é o menor entre alvo, temperatura, memória, capacidade da câmera, flash e movimento. Movimento detectado / exposição ≥100 ms: 2 nos modos Automático e Máxima qualidade; 1 no Rápido. Flash ligado, câmera LEGACY, ou perfil sem empilhamento: 1. No meio da rajada, calor severo e pouca memória interrompem a acumulação de fontes adicionais; não se força toda a captura a continuar. A câmera pode ainda entregar menos pedidos. Captura em rajada não garante que todos os quadros serão úteis; o HDR rejeita incompatibilidades de exposição e movimento como antes.

Na interface, o alvo selecionado (2–12 ou Automático), limite, pedidos, recebidos e úteis têm significados diferentes. O painel inclui motivo do limite, estado térmico numérico inicial, heap livre estimado, RAM do sistema e resolução. O número de quadros úteis pode ser menor do que o limite sem que exista uma falha.

## 5. Validação e teste físico

- Testes Rust de regressão: **60 passaram, 0 falharam, 4 ignorados**.
- Fixture JNI em Java (`tools/selfie/test-host-jni.sh --offline` com Rust/Java configurados): compara saída e estatísticas do caminho direto com o original em três rajadas sintéticas de 12 imagens; uma delas omite um proxy para verificar recomputação. Testa também entradas duplicadas, estrangeiras, tamanho inválido e teto de buffers.
- Testes JVM de política térmica/memória, packing NV21 com offsets/strides e traduções: **9 passaram, 0 falharam**.
- Fixture JNI executado com sucesso: os 12 quadros foram úteis no exemplo sintético e a cobertura foi 99%; igualdade exata da saída e estatísticas nos três testes.
- Compilação Android release e lint vital concluídos com sucesso. APK assinado para teste, assinatura v3 e alinhamento ZIP verificados. Bibliotecas arm64-v8a, armeabi-v7a, x86_64 e x86: os quatro novos símbolos JNI foram verificados em cada ABI.
- SHA-256 do APK de teste: `1a4d01f94fd079784f45209cd4d80cb976c5c1d49ce4ce493f86c8b4c5f95e23`.
- Necessária validação física no POCO C65: abra a frontal no modo Foto, habilite Kitsu Selfie, selecione Máxima qualidade, HDR ligado, 12 quadros e resolução automática/original. Faça uma foto em luz natural com o aparelho frio e uma em baixa luz. Compare referência e resultado. Repita algumas vezes e informe alvo, limite, recebidos, úteis, motivo, temperatura, memória e resolução.
- Não benchmarkamos latência ou pico de memória no aparelho. O teste de host comprova equivalência da fusão numa entrada sintética, não uma melhora perceptual garantida nem compatibilidade física de câmera.
- O APK de teste usa io.github.feliperosa35_create.kitsu.selfiehdrmemory, assinatura descartável e nome Kitsu Camera. Não substitui o pacote estável. A versão publicada permanece intacta; após aprovação, a produção deve ser assinada com a chave original e validada em atualização sobre a última estável.

## English summary

The 3-frame limit was previously imposed both by moderate thermal load and a Java/native two-copy memory model. The preview packs YUV planes into one explicitly owned native NV21 buffer per frame, prepares small luma proxies during capture, and borrows inputs in Rust. The full fusion runs after capture with the original algorithms. Moderate heat permits 8 or 6 frames, severe heat 1; camera, motion and memory safety limits remain. The status distinguishes target, cap, requests, delivered and useful frames and identifies the limiting factor. Physical validation is still necessary. The preview uses an isolated package and disposable signing certificate; no release was published.
