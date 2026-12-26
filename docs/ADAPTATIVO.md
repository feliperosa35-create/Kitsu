# Adaptativo (ajuste da LUT conforme a cena)

Botão **ADAPT** na linha da FORÇA (aba Analógico). Desligado por padrão.

## O que faz
A LUT não muda. O app mede a cena e ajusta COMO a LUT entra, pelos controles do `ApplyRecipe` (sombras, meios-tons, realces, saturação do look, proteção de pele), sempre multiplicando a receita que você já escolheu.

| Cena | Ajuste (força 80%) |
|---|---|
| Escura (mediana < 0,25) | LUT entra até -28% nas sombras (menos tinta e ruído) |
| Clara ou luz estourada | LUT entra até -48% nos realces (o branco segue branco) |
| Chapada / muito dura | meios-tons +12% / -10% |
| Já muito saturada / pálida | croma do look -18% / +12% |
| Pele na imagem | devolve até ~44% do tom de pele de antes da LUT |

## Estados de cena (do guia "cinema + detalhe" do C65)
Por cima das regras acima, 5 estados com histerese (entra com 2 medidas iguais, ~1 s; sai com 4, ~2 s; corte de cena troca na hora). O estado aparece no botão: `ADAPT · sol duro`.

| Estado | Condição | Empurrão extra |
|---|---|---|
| contraluz | >5% estourado e mediana < 0,45 | realces x0,85, pele +0,10 |
| sol duro | >3% estourado e mediana >= 0,45 | realces x0,85, pele +0,10 |
| neon | >2% de pixels claros, saturados e fora do laranja, em cena escura | pele +0,20 (ciano e magenta intactos) |
| interno quente | ganho azul/vermelho do AWB > 1,4 | pele +0,15, sat x0,95 |
| baixa luz | p90 < 0,55 e sem estouro | sombras x0,90, sat x0,95, pele +0,05 |

O interno quente vem do balanço de branco da câmera (`lastGains`), não dos pixels: parede laranja parece pele no teste de cor.

## Cine Safe (toque longo no botão ADAPT)
Aplica EV -0,3 e trava o balanço de branco. Não liga o bloqueio de AE (travar antes de a cena assentar congela exposição ruim) e não mexe em ISO, obturador, perfil nem beleza.

## Como mede
`FilmView.sampleFrame(input = true, 96)`: quadro de 96 px com a imagem que ENTRA na LUT, então o ajuste não realimenta. A cada 0,5 s. `SceneStats` tira percentis de luminância, estouro, croma e pele. `AdaptiveSmoother` suaviza: só publica mudança maior que 0,025, no máximo a cada 1,2 s, em passos de 0,06 (corte de cena pula direto). Cada publicação re-assa a tabela 33³ (mesmo custo de trocar de look).

## Limites
- Só no visor. Durante a gravação a sonda não roda (`!encoderAttached`), então a última receita fica fixa até o fim do take. Isso evita "respiração" no vídeo.
- A foto usa a receita vigente no momento do disparo.
- Regras heurísticas, ajustadas por simulação em 4 cenas. Falta teste no aparelho.
- Ainda não usa temperatura de cor nem detecção de rosto; "pele" é o mesmo teste de cor do shader (pode pegar madeira ou areia).

## Teste local (sem Android)
    kotlinc app/src/main/java/com/example/procam/SceneStats.kt app/src/main/java/com/example/procam/AdaptiveGrade.kt tools/adaptive/AdaptiveCheck.kt -include-runtime -d check.jar
    java -jar check.jar            # verificações internas
    java -jar check.jar cena.rgb 96 54 0.8   # medidas e receita de um quadro RGB cru
