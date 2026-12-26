# Retinal no Analógico

Selecione Analógico e abra a lista de filmes. Retinal fica antes de Meu LUT. Toque para ativar ou desativar. Segure para ajustar o estilo, alternar a entrada entre sRGB e Rec.709 ou comparar no visor. Diagnóstico aplica magenta apenas no visor. Fechar o painel encerra a comparação. A transformação usa uma LUT 3D de 17 pontos por eixo, recalculada ao mudar as regulagens. Corpo, lente e efeitos adicionais podem alterar o resultado. Para avaliar a cor, deixe esses controles neutros e a intensidade geral em 100%.

| Estilo | Intensidade | Contraste | Ganho de cor | Proteção | Sombras | Início do ombro | Força |
|---|---|---|---|---|---|---|---|
| Natural | 100% | 3% | 8% | 70% | 0,18 | 0,72 | 0,35 |
| Cinema | 100% | 14% | 18% | 70% | 0,28 | 0,65 | 0,50 |
| Expressivo | 100% | 25% | 30% | 70% | 0,35 | 0,58 | 0,65 |

Cada estilo guarda suas quatro regulagens. Restaurar redefine apenas o estilo atual. A curva de contraste antes do ombro é x + 4 c x (1 − x) (x − 0,5). Para c entre 0 e 0,35 ela é crescente com extremos fixos. A proteção modula o contraste e o ganho cromático por direção de matiz, claridade e croma Oklab. É uma aproximação de cor, sem detecção facial. Pode proteger superfícies quentes e não reconhece todas as peles. A intensidade interpola a entrada e o resultado codificado.

