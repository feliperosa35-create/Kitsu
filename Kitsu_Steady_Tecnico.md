# Kitsu Steady • Estabilização visual de vídeo

**Versão experimental 1.0 — FoxyCam / Kitsu Selfie v3 Cinema com correção de clipes curtos**  
**Data** 18 de dezembro de 2026 • **Alvo inicial** POCO C65, Android, vídeo SDR a 30 quadros/s

## 1. O que foi entregue

Este motor estima o movimento global entre quadros consecutivos, amortece oscilações e corrige a região da imagem lida pela GPU. A estimativa principal vem da própria imagem. O acelerômetro ajuda a reconhecer sacudidas e o giroscópio é opcional. Não há dependência de bússola. O [FAQ oficial do POCO C65](https://www.mi.com/global/support/faq/details/KA-47283/) informa que o aparelho não tem giroscópio.

A variante ARM64 contém o novo rastreador Rust. As demais arquiteturas incluídas no APK usam o registro rígido Rust anterior e um filtro simplificado em Kotlin. A escolha usa a função JNI disponível no processo, inclusive quando o aparelho físico tem CPU de 64 bits e o Android executa apps de 32 bits.

### Ativação

1. Selecione **Vídeo** ou **Analógico → Vídeo**. Comece em 1080p, 30 fps, SDR. Se o aparelho não sustentar a captura, compare com 720p.
2. No painel de vídeo, toque em **Kitsu Steady** junto ao controle de OIS. Há também atalhos no painel de guias. A seleção começa desligada e é salva entre sessões.
3. Experimente **Natural** com as mãos paradas, **Cinema** em panorâmicas e **Caminhada** ao andar. Troque o modo antes de gravar. A escolha de LUT continua independente.
4. Ative o painel ao vivo durante a gravação para ver o algoritmo, a confiança instantânea, o zoom e o custo recente do processamento. **LK** identifica o caminho completo. **Leve** identifica o alternativo.
5. Compare com **Desligado** usando a mesma lente, exposição, resolução, iluminação e trajetória. O recorte por si só não demonstra redução de tremor.

| Modo completo | Zoom base | Limite de zoom | Largura preservada na base | Limite angular assintótico | Q |
|---|---:|---:|---:|---:|---:|
| Natural | 1,055× | 1,10× | 94,8% | 1,32° | 0,190 |
| Cinema | 1,095× | 1,18× | 91,3% | 2,58° | 0,052 |
| Caminhada | 1,15× | 1,29× | 87,0% | 4,13° | 0,017 |

A largura preservada é $100/z$ por cento, antes do recorte de proporção e da lente simulada. Como o estado angular também é limitado antes da tangente hiperbólica, o máximo efetivo chega a $\tanh(1)\simeq0,762$ vezes o limite assintótico. O modo Caminhada tem maior margem e também pode tornar mais evidente a variação de enquadramento.

### Compatibilidade

| Caminho | Comportamento |
|---|---|
| Vídeo SDR normal | A câmera usa a superfície OpenGL mesmo com Filme desligado. |
| Analógico e vídeo com LUT | O visor e a passagem que alimenta o codificador recebem a mesma transformação por quadro. |
| K-Log híbrido SDR | A seleção do Steady desvia o caminho direto para a GPU. Conferir a calibração do K-Log nesse caminho. |
| K-Log somente RAW, HDR, foto e modo seguro | Steady fica suspenso. O valor salvo é preservado. |
| OIS | Continua sob o controle óptico já existente. O EIS nativo da Camera2 permanece desligado. |
| Sem giroscópio ou acelerômetro | O rastreador continua visual. Entradas inerciais ausentes têm peso neutro. |
| Sem biblioteca nativa | O controle fica indisponível. |

A versão não faz nivelamento absoluto do horizonte, cálculo de profundidade, correção geométrica por linha de rolling shutter nem recuperação de detalhes perdidos por desfoque. A estabilização não elimina a paralaxe entre planos de profundidades diferentes.

## 2. Percurso de um quadro

1. **Camera2 → SurfaceTexture**. A thread EGL adquire a textura externa OES, a matriz de orientação $T$ e o timestamp de câmera. A imagem é analisada antes de LUT, grão, moldura, distorção e demais efeitos criativos.
2. **Redução na GPU**. Uma passagem no visor desenha 90 × 160 pixels em orientação natural do app, equivalentes a 160 × 90 em paisagem. Em cada célula, quatro amostras afastadas em ±0,25 pixel nos dois eixos são combinadas pela média. Caso o programa auxiliar não compile, usa-se a cópia simples. A passagem normal redesenha o visor inteiro antes da apresentação.
3. **Leitura e JNI**. A leitura RGBA8 movimenta 57.600 bytes por quadro, ou 1,728 MB/s a 30 fps. Dois buffers diretos alternados somam 115.200 bytes. A leitura síncrona com `glReadPixels` pode esperar pela GPU, mesmo com poucos bytes. Não há nova saída Camera2 nem cópia de um quadro 1080p para Rust.
4. **Rust**. O núcleo lê os dois buffers sem reter ponteiros, constrói duas escalas de luminância, estima o movimento e atualiza um vetor de estado com 16 floats. As matrizes temporárias do caminho completo são locais, com tamanho fixo. A primeira execução cria recursos Kotlin e OpenGL sob demanda.
5. **OpenGL**. O app compõe $T$ com a matriz $M$ de estabilização. O visor usa $TM$ e o arquivo usa $TMC$, sendo $C$ o recorte de proporção do codificador. A orientação do arquivo continua sob a lógica original. O resultado é aplicado antes da codificação e já integra o vídeo salvo.
6. **Ciclo de vida**. Nova superfície de câmera, mudança de modo, mudança de proporção de entrada, timestamps regressivos ou intervalo superior a 180 ms reiniciam a estimativa. Os sensores são liberados ao pausar. A trava de gravação e a finalização dos clipes curtos foram mantidas.

Não há fila de quadros futuros para suavização. A correção é causal. A latência real inclui a câmera, a espera da GPU e o codificador.

## 3. Matemática do rastreador ARM64

### 3.1 Luminância e pontos

Aproximamos a luminância do sinal codificado com aritmética inteira.

$$
Y=\left\lfloor\frac{54R+183G+19B+128}{256}\right\rfloor
$$

A segunda escala, 45 × 80, vem da média de blocos 2 × 2. Na escala maior, uma grade de 6 × 8 células fornece até 48 cantos. O FAST-9 exige nove vizinhos consecutivos no anel de raio 3 acima ou abaixo do pixel central por mais de 11 níveis. Em cada célula, escolhemos o canto de maior soma de diferenças absolutas. A distribuição espacial reduz a concentração das medições em um único objeto.

### 3.2 Lucas–Kanade piramidal

Para um ponto $p$, uma janela $W$ de 7 × 7 e um deslocamento estimado $d$, minimizamos o erro fotométrico local

$$
E(d)=\sum_{p\in W}\big[I_{t-1}(p)-I_t(p+d)\big]^2 .
$$

Com gradientes centrais $g_p=\nabla I_{t-1}(p)$ e interpolação bilinear na imagem atual, cada iteração calcula

$$
G=\sum g_pg_p^T,\quad b=\sum g_p[I_{t-1}(p)-I_t(p+d)],\quad
d\leftarrow d+G^{-1}b .
$$

São usadas até seis iterações por escala. O passo por eixo é limitado a 1,6 pixel. A busca começa na escala menor e duplica o deslocamento para refinar na maior. Rejeitamos janelas fora da imagem ou com $\det(G)<200\,\mathrm{tr}(G)+1$. O teste de ida e volta exige $\|d_{ida}+d_{volta}\|^2\le0,65$. Ele ajuda a rejeitar correspondências ambíguas e oclusões.

### 3.3 Movimento global robusto

Para compensar a proporção real $r$ da entrada orientada, centralizamos a grade e multiplicamos a coordenada horizontal e o deslocamento horizontal por $160r/90$. No modelo linearizado de rotação pequena,

$$
d_{x,i}=t_x-\theta y_i,\qquad d_{y,i}=t_y+\theta x_i .
$$

O RANSAC amostra 64 hipóteses de pares com separação de ao menos 20 unidades. Para dois pontos com diferença espacial $(u,v)$ e diferença de fluxo $(a,b)$,

$$
\theta=\frac{ub-va}{u^2+v^2}.
$$

Rejeitamos hipóteses com $|\theta|>0,10$ rad. O consenso usa erro euclidiano menor que 1,15. São necessários seis pontos coerentes em pelo menos dois quadrantes e dispersão espacial média quadrática de pelo menos 150. O refinamento usa os pontos aceitos, subtraindo as médias de posição e fluxo.

$$
\hat\theta=\frac{\sum (x'_i d'_{y,i}-y'_i d'_{x,i})}{\sum (x_i'^2+y_i'^2)},\qquad
\hat t_x=\overline{d_x}+\hat\theta\bar y,\quad
\hat t_y=\overline{d_y}-\hat\theta\bar x .
$$

Se uma pessoa ocupar a maior parte do quadro, o consenso pode acompanhar a pessoa. A distribuição por células reduz esse risco sem eliminá-lo.

### 3.4 Confiança e sensores

Com $n$ pontos coerentes, $D$ cantos detectados, $B$ quadrantes e $e$ erro absoluto médio combinado da hipótese vencedora,

$$
q=\frac{n}{\max(1,D)}\min(1,n/14)\min(1,B/3)\frac1{1+0,35e}.
$$

O acelerômetro estima a tendência lenta $g$ com $\alpha=1-\exp(-\Delta t/0,22)$ e $g\leftarrow g+\alpha(a-g)$. A magnitude $h=\|a-g\|$ modula a confiança $c=q\,\mathrm{clamp}(1-0,035h,0,70,1)$. Leituras com mais de 200 ms são ignoradas. Usamos o giroscópio opcional apenas para estimar intensidade de giro rápido. Não integramos ângulos sem calibração de eixos e sincronismo. A bússola foi dispensada.

Se $c\le0,24$, reduzimos a correção acumulada pelo fator $\exp(-\Delta t/0,16)$ e zeramos a covariância. Acima do limiar, o peso visual é $w=\mathrm{clamp}((c-0,24)/0,30,0,1)$. A recuperação é gradual.


### 3.5 Suavização temporal

Seja $r$ a razão largura/altura da imagem. Usamos $\Delta t$ em segundos, limitado a [0,008, 0,10], $N=30\Delta t$ e $d=(t_x/(160r),t_y/160,\theta)$. A velocidade em frações de quadro por segundo é filtrada por

$$
\alpha=1-e^{-\Delta t/0.115},\qquad
v\gets(1-\alpha)v+\alpha w d_{xy}/\Delta t.
$$

Com $S(x)=\min(1,\max(0,x))$, definimos $p=S(3.4(\|v\|-0.075))$ e $g=S(0.42(\mathrm{spin}-0.75))$. Na ausência do giroscópio, $g=0$. A média vetorial reduz o efeito de movimentos alternados. Um deslocamento persistente aumenta $p$ e deixa o enquadramento acompanhar a panorâmica.

Para confiança suficiente, cada componente da correção $C$ usa um ganho inspirado no filtro de Kalman escalar, com variância de medida unitária e $Q$ da tabela inicial.

$$
P^-=P+QN,\quad k=P^-/(1+P^-),\quad P\gets P^-(1-k)
$$
$$
C_i\gets\mathrm{clamp}\left((C_i+wd_i)(1-k)^N(1-0.67\max(p,g)),-b_i,b_i\right).
$$

A adaptação por velocidade e os limites são heurísticos. O modelo não estima uma trajetória 3D. Nas translações $b=0.55(1-1/z_{\max})$. Para a rotação $b=L$ e o ângulo aplicado é $a=L\tanh(C_\theta/L)$. Como a entrada já está limitada a $L$, o ângulo efetivo máximo é $0.762L$, aproximadamente 1,00°, 1,96° e 3,14° nos três modos.

### 3.6 Recorte e matriz de leitura

As extensões do retângulo rotacionado, em unidades normalizadas, são $e_x=|\cos a|+|\sin a|/r$ e $e_y=|\cos a|+r|\sin a|$. Para que a meia extensão mais a translação caiba em meio quadro, precisamos de $e_i/(2z)+|C_i|\le 0.5$. Daí vêm o zoom necessário e a volta gradual à base.

$$
z_*=\max_i\frac{e_i}{1-2|C_i|},\quad
z=\max(z_0,\min(z_*,z_{\max}),z_{ant}-0.40\alpha(z_{ant}-z_0)).
$$

Se a margem $m_i=\max(0,0.4995-e_i/(2z))$ for inferior a $10^{-6}$, a translação aplicada é zero. Caso contrário, $T_i=m_i\tanh(C_i/m_i)$. Assim, quando a margem acaba, parte do tremor permanece visível. Para o centro $o=(0.5,0.5)$, a coordenada de amostragem é

$$
u'=o+T+\frac1z
\begin{bmatrix}
\cos a & -\sin a/r\\
r\sin a & \cos a
\end{bmatrix}(u-o).
$$

A matriz mapeia destino para origem. Quando um detalhe se move para a direita, a amostra acompanha esse deslocamento para manter o detalhe no mesmo lugar da saída. O recorte custa campo de visão e detalhe. Em Cinema, na base, a área preservada é $1/1.095^2\approx83.4\%$.

## 4. Caminho simplificado

As bibliotecas pré-compiladas das outras três ABIs usam `motionEstimate` com luminância de 45 × 80, tomando uma amostra a cada dois pixels em cada eixo. A confiança é $S(1-\mathrm{pose}[3]/40)$. Acima de 0,32 aproveitamos a translação. A retenção é $\exp[-\Delta t(14-2\ell)]$ para nível $\ell=1,2,3$. O zoom fixo é 1,06×, 1,11× ou 1,17×. Esse caminho dispensa rotação, RANSAC e sensores. Os números abaixo se referem ao motor completo.

## 5. Evidências e limites

- A suíte Rust em modo release no Windows teve 20 testes aprovados e um benchmark de selfie ignorado. Os seis novos testes abrangem deslocamento subpixel, pouca informação visual, movimento de primeiro plano, panorâmica, tremor e limites geométricos. Foram verificadas as quinas em 27 mil transformações, com seis proporções e três níveis.
- No teste de tremor alternado com movimento conhecido fornecido diretamente ao filtro, a razão RMS foi 0,1514. Em 300 chamadas de bancada o tempo médio observado foi 0,890 ms. Esses resultados não medem a câmera nem o custo da GPU móvel.
- O programa `tools/steady/SteadyCheck.java` exercitou a ponte JNI no computador. Aplicamos $x_i=1.25\sin(0.93i)$ e $y_i=0.92\cos(1.23i)$ em pixels da miniatura por 100 quadros a 30 fps, em Cinema sem sensores. Descartamos os dez primeiros quadros. A razão de tremor residual translacional foi

$$
R=\sqrt{\frac{\sum_{i=10}^{99}[(x_i-90T_{x,i})^2+(y_i-160T_{y,i})^2]}{\sum_{i=10}^{99}(x_i^2+y_i^2)}}.
$$

| Cena | R com 1 amostra | R com 4 amostras | Confiança média com 4 | JNI médio com 4 |
|---|---:|---:|---:|---:|
| Sintética | — | 0,298 | 0,995 | 1,137 ms |
| city-360.jpg | 0,499 | 0,296 | 0,735 | 0,704 ms |
| forest-360.jpg | 0,320 | 0,304 | 0,868 | 0,897 ms |
| kitchen-360.jpg | 0,330 | 0,304 | 0,815 | 0,555 ms |
| study-360.jpg | 0,343 | 0,299 | 0,812 | 0,658 ms |

O menor valor indica menor resíduo. A média de quatro amostras melhorou as quatro cenas e foi adotada no shader. Os panoramas de teste do Android Studio não são redistribuídos. A simulação mede translação em imagens estáticas com movimento imposto. Exclui o efeito visual do zoom, rotação residual, compressão, exposição e atrasos reais. O shader passou por compilação e ligação em SwiftShader. O APK debug compilou e a assinatura foi verificada. Não houve teste físico no C65.

## 6. Projeto e reprodução

O ZIP Projeto contém o aplicativo, o wrapper Gradle, os binários nativos, o código Rust e os testes. O ZIP Motor reúne o núcleo e os arquivos de integração para revisão sobre a base v3 Cinema Clipes. Para compilar o aplicativo use o Projeto. Preserve alterações próprias ao comparar arquivos.

Ambiente utilizado com JDK 21, Gradle 8.11.1, SDK Android 36, mínimo 29, NDK 30.0.16248370, Rust 1.100.1 e cargo-ndk 4.1.2. Configure o SDK local. Na raiz FoxyCam, com as dependências disponíveis, a compilação padrão usa as bibliotecas incluídas.

```powershell
.\gradlew.bat :app:assembleDebug
```

Para reconstruir o motor ARM64 com o alvo Rust instalado, use o comando Gradle abaixo ou execute o bloco manual. O APK fica em `app/build/outputs/apk/debug/app-debug.apk`. A assinatura local depende da chave debug da máquina.

```powershell
.\gradlew.bat -Prust=true -PrustAbis=arm64-v8a :app:assembleDebug
```

```powershell
Set-Location native/foxycore
cargo test --release --locked --lib
$env:RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
cargo ndk --platform 29 -t arm64-v8a -o ../../app/src/main/jniLibs build --release --locked
Set-Location ../..
.\gradlew.bat :app:assembleDebug
```

Para repetir o ensaio JNI no Windows com o diretório de saída padrão do Cargo, use os comandos abaixo. Acrescente caminhos de fotos ao fim do comando Java para comparar cenas.

```powershell
Set-Location native/foxycore
cargo build --release --locked
Set-Location ../..
javac -encoding UTF-8 -d tools/steady tools/steady/SteadyCheck.java
java "-Djava.library.path=native/foxycore/target/release" -cp tools/steady com.example.procam.SteadyCheck
```

## 7. Validação no POCO C65

1. Use a mesma lente em SDR 1080p30. Faça tomadas com Steady desligado e depois em Cinema. Repita com um LUT ativo e compare visor e arquivo no mesmo trecho. Confira a redução de campo de visão.
2. Filme uma fachada por dez segundos, faça uma panorâmica lenta e pare. Observe se o enquadramento volta bruscamente. Repita andando em Caminhada e compare o recorte.
3. Passe uma pessoa perto da lente com fundo fixo. Repita à noite e em uma parede lisa. Poucos pontos, desfoque, paralaxe ou um objeto que ocupa quase toda a cena podem confundir o modelo. Ele não corrige distorção por leitura linha a linha nem recupera detalhe borrado pela exposição.
4. Grave clipes de menos de um segundo nos modos SDR normal e Analógico, com e sem LUT. Confira na galeria se cada arquivo abre e contém quadros. Teste também pausa, retomada, troca de câmera e retorno de HDR para SDR.
5. Grave por cinco minutos e compare cadência, temperatura, áudio e quadros perdidos com Steady desligado. A 30 fps o orçamento total é 33,3 ms por quadro. A leitura síncrona da GPU pode bloquear a renderização mesmo com estimativa Rust rápida. Se houver engasgos, repita em 720p para isolar o custo da resolução. Registre modelo, versão Android, modo, lente, luz e tempos observados antes de ajustar parâmetros.

