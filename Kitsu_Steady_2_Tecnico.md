# Kitsu Steady 2.0 • vídeo SDR

Versão experimental de 18/12/2026. Base Kitsu Selfie v3 Cinema Clipes com Steady 1. O APK de teste tem versionName 1.0.0-steady2. O projeto completo inclui o documento original `Kitsu_Steady_Tecnico.md` como referência histórica do Steady 1. Para o filtro, a implementação e os testes atuais prevalece este documento.

## Uso e diagnóstico

No modo Vídeo, segure o ícone de grade à esquerda de Foto/Vídeo antes de gravar. Um toque abre Guias com os mesmos modos. Outra opção é Controles → Vídeo → Kitsu Steady 2. A preferência antiga é mantida. Em instalação limpa o padrão é Desligado.

Use SDR a 30 fps. Foto, HDR, K-Log RAW exclusivo e modo seguro suspendem a estabilização. O modo completo ARM64 mostra LK. As demais bibliotecas empacotadas usam o registro por translação do motor leve e um novo filtro Kotlin de segunda ordem. O giroscópio é opcional. Nenhuma entrada inercial é exigida.

Em Guias, reabra o painel depois de alguns segundos para obter uma nova leitura. A linha Steady na telemetria também é atualizada durante o uso. O percentual após LK é confiança visual. O zoom é o recorte aplicado. FPS mede cadência das imagens processadas pelo Steady a partir dos timestamps da câmera. Leitura inclui preparação da miniatura, desenho e espera da GPU. Total inclui também o rastreador e a matriz até esse ponto. Δ é a norma da translação em coordenadas normalizadas multiplicada por 100. FBO indica alvo dedicado e tela indica o caminho de compatibilidade. Esses tempos não incluem as passagens finais de visor e codificador. FPS aqui não certifica a cadência do MP4.

## O que mudou no motor

Mantive a miniatura de 90 × 160 com quatro amostras, FAST-9, Lucas–Kanade piramidal, conferência reversa e ajuste robusto de translação e rotação. O ensaio isolado não encontrou confiança abaixo do antigo limiar em nenhum dos 185 pares. A principal intervenção foi alterar a trajetória virtual. O rastreador continua sujeito a desfoque, paralaxe, cenas sem textura e objetos que ocupam a imagem.

| Modo ARM64 | Zoom inicial | Teto | Frequência angular base em rad/s | Limite de estado angular em rad |
|---|---:|---:|---:|---:|
| Natural | 1,060 | 1,11 | 10,0 | 0,026 |
| Cinema | 1,110 | 1,21 | 5,4 | 0,050 |
| Caminhada | 1,160 | 1,30 | 3,6 | 0,073 |

O recorte inicial de Caminhada preserva 86,2% da largura. O custo de amortecer mais os passos é perder campo de visão. O modo leve usa zoom fixo 1,06, 1,11 ou 1,17 e dispensa o eixo angular.

### Equações do filtro ARM64

Defina $S(x)=\max(0,\min(1,x))$ e $H(x)=S(x)^2(3-2S(x))$. Para a confiança visual $q$ e a intensidade de aceleração residual $a$, usamos $c=q\max(0.78,\min(1,1-0.022a))$. O peso é $w=H((c-0.12)/0.27)$. Para $c\le 0.12$ as correções e velocidades decaem exponencialmente com constantes de 150 e 55 ms.

O intervalo $h$ é limitado a 8–100 ms. Uma troca de modo, proporção, reinício ou intervalo superior a 180 ms recomeça o estado. Para razão largura/altura $r$, o incremento por eixo é dado por $d=(t_x/(160r),t_y/160,\theta)$. A velocidade média assinada nos eixos de translação segue $U\gets U+(1-\exp(-h/0.18))(wd/h-U)$. Isso reduz a influência dos passos que alternam de direção. Na rotação usamos 0,2 vezes a velocidade angular do sensor quando disponível.

Seja $C$ a correção anterior, $V$ a velocidade da câmera virtual, $E=C+wd$ e $B$ o limite do eixo, igual a $(1-1/z_{\max})/2$ nas translações. Em cada eixo usamos

$$
p=H((|U|-0.14)/0.20),\quad b=S(2|E|/B-1),\quad \omega=\omega_0+24p+17b^2.
$$

Assim, a resposta acelera em panorâmicas persistentes e ao se aproximar do limite de recorte. Entre medições resolvemos o sistema criticamente amortecido $E''+2\omega E'+\omega^2 E=0$ com $E'(0)=-V$.

$$
D=\omega E-V,\quad C'=(E+hD)e^{-\omega h},\qquad V'=(V+h\omega D)e^{-\omega h}.
$$

Limitamos $C'$ a $\pm B$ e $V'$ a ±2. O ângulo de leitura é $\phi=L\tanh(C_\theta/L)$. As extensões são $e_x=|\cos\phi|+|\sin\phi|/r$ e $e_y=|\cos\phi|+r|\sin\phi|$. O zoom necessário é $\max_i e_i/(1-2|C_i|)$, limitado à faixa do modo e com retorno gradual à base. A margem $m_i=\max(0,0.4995-e_i/(2z))$ limita a translação. Até $k=0.65m_i$ preservamos a correção integral. Acima disso aplicamos

$$
T_i=\operatorname{sgn}(C_i)\,[k+(m_i-k)\tanh((|C_i|-k)/(m_i-k))].
$$

Margem inferior a $10^{-6}$ zera a translação. A matriz de leitura centrada é compartilhada por visor e gravação. A transformação compensa movimento global e não corrige rolling shutter ou borrão de exposição.

## Visor e desempenho

O OpenGL ES 2 agora desenha a miniatura em um renderbuffer privado RGBA8 de 90 × 160, com fallback para a janela se o formato não estiver disponível. A leitura ainda é síncrona. Um buffer assíncrono de um quadro anterior exigiria casar a estimativa com o quadro correto ou prever o movimento. Nesta versão priorizei preservar o sincronismo. Não usei PBO, análise de periodicidade explícita, quadros futuros nem exportação pós-gravação no celular.

Com o Steady ligado e entrada acima de 921.600 pixels, o aplicativo solicita ao TextureView um buffer de exibição de até cerca de 518.400 pixels, mantendo a proporção. O visor pode perder nitidez. A resolução solicitada ao codificador é mantida. O resultado efetivo depende da implementação Android. Chamadas repetidas com o mesmo timestamp positivo deixam de processar novamente o mesmo quadro e reiniciar o rastreador.

## Comparação sobre o mesmo movimento

Amostras do vídeo 1000401552.mp4 com o motor desligado. Os trechos próximos de 3, 6 e 12 segundos contêm 75, 48 e 65 imagens. O segundo foi reservado até depois dos ajustes. Obtive amostras em grade solicitada de 30 fps usando os tempos entregues pelo extrator. Usei o canal verde como aproximação de luminância a 90 × 160. O ensaio em computador não reproduz a leitura OES, os sensores, o encoder nem a textura final em 720p. Os 188 quadros foram processados por ambas as versões do código Rust em condições iguais. Cada trecho recomeça sem histórico.

Após reamostrar cada saída com interpolação bilinear, um segundo algoritmo independente procura blocos de 11 × 11 por soma de diferenças absolutas e refina os mínimos por parábola. A mediana dos deslocamentos por eixo fornece $d_i$. A métrica abaixo mede oscilação na velocidade aparente em pixels da miniatura por intervalo nominal de 1/30 s. Valores menores indicam menos variações bruscas. Não mede diretamente suavidade percebida, preservação de detalhes ou atraso.

$$
u_i=\frac{d_i}{30(t_i-t_{i-1})},\qquad J=\sqrt{\frac1{n-2}\sum_{i=2}^{n-1}\|u_i-u_{i-1}\|^2}.
$$

| Trecho | Desligado | Natural 1 → 2 | Cinema 1 → 2 | Caminhada 1 → 2 |
|---|---:|---:|---:|---:|
| Ida | 0,820 | 0,622 → 0,332 | 0,595 → 0,227 | 0,584 → 0,224 |
| Perto da cozinha, reservado | 1,030 | 0,737 → 0,366 | 0,660 → 0,420 | 0,672 → 0,484 |
| Volta | 0,912 | 0,603 → 0,338 | 0,541 → 0,291 | 0,516 → 0,272 |

No trecho reservado, o componente horizontal de Caminhada passou de 0,384 para 0,406 e o vertical de 0,551 para 0,264. Natural teve o melhor resultado combinado ali. O ganho de cada modo varia com a cena. A apresentação em MP4 usa os três trechos nessa ordem, primeiro Cinema e depois Caminhada. O vídeo de demonstração repete a imagem mais próxima na grade de 30 fps. A métrica usa os tempos originais das amostras antes dessa conversão.

## Construção e testes

O ZIP Projeto contém o aplicativo e as bibliotecas. Motor contém somente o núcleo, arquivos de integração e testes para comparação com o projeto anterior. Os vídeos pessoais e as amostras de entrada ficaram fora dos ZIPs. Use a raiz FoxyCam com SDK Android 36, JDK 21, Gradle 8.11.1 e SDK mínimo 29. A compilação normal usa as bibliotecas empacotadas. Para recompilar ARM64 use Rust com aarch64-linux-android, NDK 30.0.16248370 e cargo-ndk 4.1.2.

```powershell
.\gradlew.bat :app:assembleDebug
Set-Location native/foxycore
cargo test --release --locked --lib
$env:RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
cargo ndk --platform 29 -t arm64-v8a -o ../../app/src/main/jniLibs build --release --locked
Set-Location ../..
.\gradlew.bat :app:assembleDebug
```

Para o ensaio comparativo, defina STEADY_INPUT com o diretório de dados externos. Cada prefixo near, check e far precisa de um arquivo .txt com tempos em segundos separados por espaço e imagens gray8 de 14.400 bytes numeradas a partir de zero, como near0.y. STEADY_DUMP opcional define o prefixo para guardar sequências raw no mesmo diretório.

```powershell
Get-Content native/foxycore/src/steady.rs,tools/steady/replay.rs -Encoding utf8 | Set-Content replay_test.rs -Encoding utf8
rustc --edition 2021 --test -O replay_test.rs -o replay.exe
.\replay.exe replay::compare --nocapture
```

Validação feita em computador com 22 testes Rust aprovados e um benchmark de selfie ignorado. O teste JNI validou a versão 2 e rejeitou buffers curtos. O shader e a leitura do renderbuffer RGBA8 passaram no SwiftShader. O build debug e a assinatura foram verificados. Sem validação física no C65.

## Teste de campo

1. Comece com 720p30 SDR e sem LUT. Repita o percurso em Cinema e Caminhada. Observe se uma parada brusca provoca retorno excessivo.
2. Repita em 1080p30 nas mesmas condições. Compare o visor com o arquivo da galeria. Anote LK ou leve, fps, leitura e tempo total. O orçamento completo é de 33,3 ms por quadro a 30 fps.
3. Se o visor engasgar, compare Steady desligado e ligado, com e sem LUT. Verifique se o som acompanha a imagem, os clipes curtos são salvos e se o problema aumenta após alguns minutos. Uma leitura baixa com fps baixo também pode indicar gargalo fora do rastreador.

