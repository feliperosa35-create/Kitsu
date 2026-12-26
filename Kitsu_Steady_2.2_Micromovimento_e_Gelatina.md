# Kitsu Steady 2.2 • micromovimento e gelatina

**Estado da verificação:** o núcleo em Rust foi testado aqui (26 testes de `steady.rs`, sem avisos). A função JNI nova só foi checada de tipos contra um stub. O Kotlin **não foi compilado com o SDK Android** e nada rodou no aparelho. A biblioteca precisa ser recompilada (versão nativa **4**); com a antiga o app roda e o "Ajuste fino" não faz nada.

## 1. Câmera parada "andando sozinha"

Mudanças em `native/foxycore/src/steady.rs`:

| Mudança | Antes | Agora |
|---|---|---|
| Zona morta suave na correção (`c³/(c²+d²)`) | Nenhuma: todo desvio era seguido | `d` = 0,10% (Natural), 0,18% (Cinema/Cinema+), 0,25% (Caminhada) do quadro; 0,7 a 1,4 mrad em rotação. Sem degrau, desvios grandes quase intactos |
| Confiança filtrada (sobe com τ 0,04 s, desce com τ 0,25 s) | O peso do movimento piscava perto do limiar 0,12–0,39 | Sem piscar |
| Relaxamento quando perde o rastreio | τ 0,15 s (repuxão para o centro) | τ 0,45 s |

Resultado nos testes (simulação, não aparelho):

- Tremor de 0,06%: movimento que o Steady **adicionava** caiu de 0,095 para 0,028 (Natural), 0,011 (Cinema) e 0,006 (Caminhada).
- Confiança oscilando a cada quadro: 0,033 → 0,006.
- Tremor de 0,6% (balanço de caminhada): continua estabilizado (2,34 → 1,45; antes 1,47).
- Os testes do Cinema+ com o movimento real (`mao_andando.csv`) continuam passando.
- Com `Tune::LEGACY` o seguidor continua **idêntico bit a bit** ao 2.2 anterior (teste mantido).

O `dark_recovery` agora exige voltar ao centro em 3 s (antes 1 s). É a troca deliberada do item 3.

**Limite:** tremor abaixo da zona morta passa sem correção (é o objetivo). Se parecer pouco estável, use "Zona morta: padrão". Se ainda houver deriva, "forte" (×2). Se achar que passou a tremer, "desligada".

## 2. Gelatina (rolling shutter) sem giroscópio

Cada linha do sensor é lida um pouco depois da anterior. Com velocidade `v` (fração do quadro por quadro, já medida pelo LK), a linha em `r` fica deslocada de `ρ · v · (r − 0,5)`. Isso é afim e entra na matriz do recorte, **sem passada nova de GPU**.

- **Cinema e demais:** `v` do quadro atual (com zona morta de 0,10% e limite de 3%).
- **Cinema+:** `v` no meio do quadro, média do movimento antes e depois (usa o quadro futuro).
- **Desligada por padrão.** O sinal e o eixo dependem do sensor e não deu para validar aqui.

### Calibração no aparelho (≈ 5 min)

1. Escolha uma cena com uma linha **vertical reta** (batente de porta, poste) e faça uma panorâmica horizontal rápida, gravando em 1080p/30.
2. Abra o seletor do Steady → **Ajuste fino**. Escolha "Gelatina: média (0,6)".
3. Reveja o vídeo. A linha deve ficar mais reta. Se ficou **mais inclinada**: "inverter sentido". Se nada mudou na horizontal mas mudou na vertical: "trocar eixo de leitura". Em retrato com sensor a 90° o esperado é eixo **x**.
4. Ajuste a intensidade (0,4 / 0,6 / 0,8). Se a linha passa de reta para inclinada ao outro lado, desça um degrau.
5. A linha `# inicio` do log traz `dead=… rs=… rsAxis=… rsSign=…`, para saber em qual ajuste cada gravação foi feita.

### Limites

- Corrige a gelatina de **panorâmica e deslocamento**. A de vibração rápida (caminhada, motor) oscila *dentro* do quadro e só diminui. Corrigir isso pede deslocamento por faixa de linhas ou giroscópio.
- `ρ` é fixo por escolha do usuário. A leitura de `CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW` (API 28+) ficou para depois: nem todo aparelho expõe, e o valor real dependeria de resolução e modo.
- A gelatina somada ao recorte pode pedir um pouco mais de margem em panorâmica muito rápida (até ~1% na borda com `ρ = 0,8`).

## 3. Arquivos alterados

- `native/foxycore/src/steady.rs`: `Tune`, `Fx`, `soft_dead`, `dead_zone`, `step_core`, JNI `steadyTune`, versão 4, 7 testes novos.
- `NativeCore.kt`: declaração `steadyTune`.
- `Steady.kt`: diálogo "Ajuste fino", `applySteadyTune`, `tuneSupported`, `tuneTag` no log.
