# Kitsu Obsidiana: espaço de cor inspirado no Blackmagic Film Gen 5

Obsidiana usa as primárias **Blackmagic Wide Gamut Gen 5** e a curva **Blackmagic Film Gen 5**.
É uma aproximação própria, feita a partir do sinal SDR do celular. Não é um produto, um perfil de sensor nem uma LUT oficial da Blackmagic Design.

## 1. O que há no app

Os visuais ficam na aba **Analógico → Filme**, no começo da lista: **Obsidiana**, **Asfalto**, **Penumbra** e **Obsidiana Flat** (log para editar). São LUTs geradas no próprio app (`Obsidiana.kt` e `Toned.kt`), com cópias `.cube` em `luts/`. Os motores de cor, o seletor e o log de análise foram retirados.

## 2. Arquitetura

- `Obsidiana.kt` gera uma LUT 33³ em RGBA8 e em meia precisão (RGBA16F).
- `FilmGrades.build` delega para ela quando `Grade.space` não é nulo.
- Layout da textura: faixa 2D de (33·33) × 33, pixel `(b*33 + r, g)`.

Não há Rust nem JNI novos. A tabela tem 35.937 pontos, é gerada uma vez e fica em cache.

## 3. Matemática

### 3.1 Entrada

sRGB codificado `c` para linear `L`: `c/12.92` se `c ≤ 0.04045`, senão `((c+0.055)/1.055)^2.4`.

### 3.2 Gamut

Primárias BMD Wide Gamut Gen 5 (xy): R (0.7177215, 0.3171181), G (0.2280410, 0.8615690), B (0.1005841, −0.0820452). Branco D65.

Rec.709 linear para BMD Wide Gamut (adaptação Bradford):

```
0.6549603  0.2686890  0.0764465
0.0488243  0.7920479  0.1590912
0.0355288  0.1624180  0.8020050
```

O código normaliza cada linha para somar 1 (cinza continua cinza) e calcula a inversa em vez de copiá-la.

### 3.3 Curva Film Gen 5

`A = 0.08692876065491224`, `B = 0.005494072432257808`, `C = 0.5300133392291939`,
`D = 8.283605932402494`, `E = 0.09246575342465753`, `LIN_CUT = 0.005`

```
y = D·x + E              se x < LIN_CUT
y = A·ln(x + B) + C      caso contrário
```

Cinza 18% vira 0.38356. O branco de um sinal SDR (x = 1) vira só 0.5305: o celular não entrega as altas luzes que uma câmera de cinema entrega.

**Obsidiana Flat** termina aqui.

### 3.4 Visual Obsidiana

1. Curva de exibição **por canal**, ainda no gamut amplo (spline monotônica sobre o valor log):

| Luz linear | 0 | 0.01 | 0.045 | 0.18 | 0.45 | 0.75 | 1 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Saída sRGB | 0 | 0.080 | 0.218 | 0.461 | 0.722 | 0.897 | 1 |

2. Volta para linear e para Rec.709.
3. Saturação 0.96.
4. Compressão suave de gamut quando a distância de um canal ao maior canal passa de 95%.
5. Codificação sRGB.

A matriz de ida e volta sozinha se cancela. O efeito do gamut amplo vem de a curva ser aplicada **entre** as duas matrizes.
Os pontos da curva e os valores 0.96 e 0.95 são escolhas de ajuste deste projeto, não números da Blackmagic.

## 4. LUTs exportadas (`luts/`)

- `Kitsu_Obsidiana_33.cube`: Rec.709 para Obsidiana.
- `Kitsu_Obsidiana_Flat_33.cube`: Rec.709 para Flat.
- `Kitsu_Obsidiana_Flat_para_Rec709_65.cube`: desenvolve no editor o que foi gravado em Flat.

No DaVinci Resolve, o material Flat pode ser tratado como *Blackmagic Design Film Gen 5*. Grão, moldura ou outros efeitos ligados na gravação ficam fora dessa conta.

## 5. Erros do documento anterior

| Erro | Efeito | Correção |
| --- | --- | --- |
| Matriz 709→BMD errada: a 1ª linha misturava valores da matriz BMD→XYZ | gamut que não era o da Blackmagic | matriz recalculada das primárias |
| Matriz inversa correspondente também errada | cores erradas na volta | inversa calculada no código |
| "Extended Video" decodificava a curva S pelo log | tudo acima de ~86% do sinal estourava em branco | curva de exibição que leva branco a branco |
| `(1.0 - 0.55).max(1e-5)` | o Rust não compilava (tipo ambíguo) | código substituído |
| JNI retornava o array sem converter para o ponteiro | o Rust não compilava | JNI removido |
| LUT em floats RGB, "um `texture()` 3D por pixel" | formato incompatível com o app, que usa faixa 2D RGBA | gerador no formato do app |
| "Aquecimento de pele" aplicado a todos os pixels | tingia brancos e cinzas | removido |
| "2 a 4 ms" sem medição | número sem base | medir no aparelho |

## 6. Testes

`bash tools/cine/Test-Obsidiana.sh` (Kotlin CLI e JDK 17+). Verifica curva, matriz, cinzas neutros e crescentes e o layout da LUT.

Erro da LUT 33³ contra a conta exata (20 mil cores, interpolação trilinear, níveis de 8 bits): Obsidiana médio 0.18 e máximo 1.9; Flat médio 0.14 e máximo 0.5.

**Não verificado:** compilação Android, aparência no aparelho e comparação com a LUT oficial da Blackmagic.

`tools/lut/LutChecks.kt` já falhava antes desta mudança ("Ardósia ficou perto demais da entrada") e continua parando nesse ponto.

## Fontes

- Constantes da curva: biblioteca colour-science, módulo `blackmagic_design`, que cita o documento *Blackmagic Generation 5 Color Science*.
- Primárias e matriz: colour-science (`RGB_COLOURSPACES['Blackmagic Wide Gamut']`).
