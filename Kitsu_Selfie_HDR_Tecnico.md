# Kitsu Selfie — HDR adaptativo

**Candidata de teste do Kitsu Camera**. Base: a candidata anterior 1.8.3 (107), não publicada. A versão de produção continua planejada como 1.8.3 (107); a prévia tem versão 1.8.3-preview.2. Os nomes do aplicativo e do recurso permanecem Kitsu Camera e Kitsu Selfie; a marca interna permanece K I T S U.

## Controle de captura

- No painel K I T S U > Kitsu Selfie > HDR adaptativo, o seletor **Quadros HDR** oferece Automático e cada valor de 2 a 12. A seleção é persistida localmente e não muda durante um disparo.
- Automático preserva o comportamento conservador: três quadros de dia, cinco em contraluz, seis em baixa luz e até oito em Máxima qualidade. A escolha manual define um alvo, inclusive em modo Rápido se a cena permitir.
- Movimento percebido ou exposição longa limitam a rajada a 1–2 quadros; calor moderado limita a três; calor severo, flash, modo seguro, memória crítica ou câmera LEGACY resultam em um. Os limites realmente disponíveis prevalecem sobre o alvo.
- Orçamento para HDR: reserva Java de 48 MiB e dois quadros de margem; orçamento do sistema desconta pelo menos 128 MiB (ou limiar do sistema mais 32 MiB), considera duas cópias de cada quadro e três quadros de margem para processamento. O antigo teto fixo de quatro quadros em LITE não se aplica ao HDR; continuam ativos os limites de sensor, heap, sistema e temperatura. Isto **não garante** 12 quadros numa câmera específica.
- O resultado mostra a quantidade de quadros úteis, recebidos, pedidos reais e, quando reduzido, o alvo e limite.
- Mantidos YUV_420_888/NV21, rajada de exposição igual, trava AE/AWB quando suportada, compensação temporária em contraluz (~−1 EV quando disponível) e comparação opcional de referência. Não há bracketing HDR de exposições diferentes nesta cadeia.
- O HDR evita forçar o modo MINIMAL do ISP; em ISO alto ou rajada curta usa NOISE_REDUCTION_MODE_FAST quando disponível, respeitando o hardware.
- A resolução Automática segue o stream YUV original configurado. A seleção de doze quadros não reduz a resolução automaticamente. O modo de luz de tela conserva a iluminação durante uma rajada mais longa e restaura a luminosidade depois da captura ou por limite de segurança.

## Processamento

Arquivos relevantes: SelfieController.kt, SelfieHdrPolicy.kt, SelfieFusion.kt, NativeCore.kt, native/foxycore/src/selfie_hdr.rs e selfie_hdr_jni.rs. A tarefa de processamento continua no executor após a aquisição, fora da thread do visor. O motor continua Rust; usa NEON explicitamente no SAD grosseiro em AArch64, com implementação escalar nos demais ABIs.

### Alinhamento e fusão

1. Seleção da referência nítida entre os três primeiros quadros de média de luminância compatível; rejeição de disparidades de exposição verificáveis por metadados e teste de média até no Rust.
2. Estimativa rígida inicial no proxy, seguida de busca local em blocos de 64×64. Custo SAD e teste de ida/volta descartam deslocamentos incompatíveis.
3. Refino do deslocamento inteiro pela parábola ajustada ao custo nos vizinhos imediatos. Sendo C0 o mínimo e C−/C+ os custos vizinhos, deslocamento ≈ (C− − C+)/(2(C− + C+ − 2C0)), limitado a ±0,5 pixel, quantizado em quartos de pixel. Mínimos ambíguos mantêm o inteiro. A luminância e a crominância VU usam interpolação bilinear coerente com a geometria NV21. Isso não equivale a super-resolução.
4. As diferenças diagonais estimam ruído robustamente em quatro faixas de luminância: σ ≈ 0,7413 × mediana de |Y00 + Y11 − Y01 − Y10|. Gradientes coerentes fortes são excluídos. Uma estimativa comum serve quando a faixa não tem amostras suficientes. É uma aproximação, não um perfil calibrado do sensor.
5. Limiar de diferença T depende do ruído e de ISO; a faixa até T/3 não é penalizada como movimento. Para diferença d acima do platô, o peso cai como (T−d)²/(T−T/3)², até zero. Confiança local também favorece correspondências de resíduo compatível com o ruído. O peso fixo da referência é 160; o peso de cada camada confiável pode chegar a 256. Atenuação de borda de bloco ocorre apenas onde o fluxo dos vizinhos difere ou não é confiável.
6. A saída é uma média ponderada dos quadros alinhados. O relatório conta quadros com contribuição útil suficiente e área com fusão; não informa N efetivo por pixel. A redução ideal de desvio padrão em média independente de 12 quadros é 1/√12, aproximadamente 71%; a redução real não é garantida porque as observações têm ruído correlacionado, movimento, diferenças de ISP e pesos desiguais.

### Redução residual em duas escalas e cor

Após a fusão, o ruído residual é medido novamente. A filtragem espacial de Y usa vizinhos de raio 1 e 2, pesos dependentes da diferença e da faixa luminosa e atenuação em gradientes coerentes. Em áreas limpas, a força cai; em bordas de contraste preserva-se mais informação. Um detalhe residual seletivo limitado a 2 códigos só é aplicado em bordas coerentes de baixo ruído. Não há reconstrução neural de rosto nem uniformização do tom de pele.

A VU é filtrada separadamente em meia resolução, com pesos dependentes da cor e da luminância adjacente para limitar vazamento entre superfícies diferentes. Não se força uma crominância neutra nem uma cor de pele fixa.

### Realce das sombras condicionado ao ruído

A estrutura guiada anterior continua gerando um mapa de iluminação de baixa resolução. Para luminância normalizada c, aproxima-se L = c^2,2. A curva de ganho g é:

M = gL / (1 + (g−1)L)
c' = M^(1/2,2)

A inclinação máxima da curva para ganho fixo é g^(1/2,2). A estimativa de ruído residual limita a inclinação desejada por faixa: alvo = clamp(0,90 × σoriginal, 1,8, 4,5); inclinação = clamp(alvo/σresidual, 1,02, 1,75); g_max = min(inclinação^2,2, 3,5). O teto é interpolado continuamente entre os centros das faixas de luminância, no mapa guiado, para não introduzir degraus artificiais no ganho por pixel. O limite é uma heurística local: a mudança espacial de ganho e a resposta do ISP podem modificar o comportamento.

Regiões com pouco sinal pode receber pouca elevação, protegendo o preto e evitando que a granulação aumente simplesmente por exposição digital. O usuário ainda dispõe dos controles opcionais existentes; com o HDR, o realce facial adicional tem limite conservador. O JPEG continua SDR de 8 bits; não se recupera informação saturada e não se anuncia RAW ou HDR de 10 bits.

## Validação automatizada

- Suíte Rust: 68 aprovados; 5 ignorados (benchmarks/experimentos marcados como ignorados). Os sete testes específicos do HDR cobrem rajada de 12 quadros, guarda de 13 quadros, ruído de luma e média de crominância, rejeição de movimento/exposição, caso de um quadro, alinhamento e interpolação fracionária.
- Simulação sintética de 12 quadros ruidosos: 12 úteis, cobertura 100% na cena sintética, média de uma região 56,14 → 77,98, desvio padrão 10,51 → 3,29, redução de aproximadamente 68,7%. É teste controlado, não desempenho medido no POCO.
- Teste de uma única imagem sintética ruidosa: média 56,20 → 70,72, desvio 10,56 → 4,98; sem alegar contribuição temporal (zero cobertura).
- Testes Android JVM selecionados: 4 da política de captura (incluindo 2–12, memória, movimento e calor) e 3 de traduções. Não se afirma que a suíte inteira de Robolectric foi executada.

## Protocolo no POCO C65

1. Instalar a prévia isolada, abrir Kitsu Camera e ativar Kitsu Selfie pelo nome K I T S U.
2. Frontal, Foto, HDR adaptativo ligado, resolução Automática. Deixar controles extras de nitidez, luz no rosto e ruído em seus valores padrão inicialmente.
3. Ativar Salvar também a referência para obter o quadro selecionado sem o HDR.
4. Repetir a mesma cena em Automático, 6, 8 e 12 quadros. Observar tempo de captura/salvamento e comparar quantos quadros realmente chegaram e contribuíram.
5. Inspecionar parede, cabelo, barba, olhos, pele, contraluz e luz natural. Verificar gradações, halos, fantasmas e cores; não avaliar só mais brilho.
6. Repetir com movimento, sequência de disparos, EN/PT, frontal/traseira e HDR desligado. Em condições de limite, o número real precisa cair sem travar e sem modificar as preferências.

A chave de produção do mantenedor permanece fora do projeto. O identificador de produção io.github.feliperosa35_create.kitsu e versionCode 107 seguem inalterados. A prévia isolada usa io.github.feliperosa35_create.kitsu.selfiehdrrefined e versionName 1.8.3-preview.2, assinada com uma chave descartável. Pode coexistir com a estável e a prévia anterior; não é uma atualização de produção. O mantenedor aprovou a publicação do código-fonte no GitHub. A release estável depende da assinatura original e de um teste de atualização sobre a versão 1.8.2. Não se mudou a licença GPL-3.0-only nem se acrescentou dependência externa.

Build local: ./gradlew -PsignExternally=true -PselfieHdrPreview :app:assembleRelease

## Compilação e desempenho aproximado

- Build release/R8 final concluído com sucesso e sete testes JVM selecionados aprovados.
- Benchmark no host com uma cena sintética de 3264 × 2448 pixels e três threads: cinco quadros em 362 ms, doze quadros em 713 ms. Apenas processamento Rust; não inclui captura, JNI, JPEG, gravação ou desempenho no POCO.
- APK de teste verificado por apksigner (v3 verificado; minSdk 29), zipalign 16 KiB e aapt, com símbolos nativos da selfie em arm64-v8a, armeabi-v7a, x86_64 e x86.
- SHA-256 do APK: `10409cbea91aad3ca01ec0211e0304b357582004f5d60e39588947daa7573c2c`.
