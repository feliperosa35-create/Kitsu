package com.example.procam

import android.graphics.Rect
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.widget.TextView

internal data class HelpTip(val title: String, val body: String, val opensControls: Boolean = false)

internal fun View.setHelpTip(title: String, body: String, opensControls: Boolean = false) {
    setTag(R.id.controlHelp, HelpTip(title, body, opensControls))
}

object HelpTexts {
    private val map = HashMap<Int, Pair<String, String>>()
    private fun e(title: String, body: String, vararg ids: Int) { for (i in ids) map[i] = title to body }
    fun of(id: Int): Pair<String, String>? = map[id]

    private val navigation = setOf(
        R.id.btnOptions, R.id.btnGuides, R.id.btnAspect, R.id.btnAudio, R.id.btnLight,
        R.id.btnFocus, R.id.modeManual, R.id.modeAnalog, R.id.modeFoto, R.id.modeVideo,
        R.id.hdrVideo, R.id.hdrExp, R.id.hdrFoco, R.id.hdrCor, R.id.hdrAudio,
        R.id.btnKitsu, R.id.closeSheet, R.id.hdrFerr, R.id.hdrAdv, R.id.hdrInfo
    )

    internal fun forView(view: View): HelpTip? =
        view.getTag(R.id.controlHelp) as? HelpTip
            ?: of(view.id)?.let { HelpTip(it.first, it.second, view.id in navigation) }

    fun attachControl(view: View, id: Int, opensControls: Boolean = false) {
        of(id)?.let { view.setHelpTip(it.first, it.second, opensControls) }
    }

    internal fun floating(label: String): HelpTip? {
        val id = when (label) {
            "Vídeo", "Vídeo Pro" -> R.id.hdrVideo
            "Exposição" -> R.id.hdrExp
            "Foco" -> R.id.hdrFoco
            "Cor" -> R.id.hdrCor
            "Áudio" -> R.id.hdrAudio
            "Guias" -> R.id.btnGuides
            "Abrir Avançado" -> R.id.hdrAdv
            "ISO" -> R.id.sbIso
            "Obturador" -> R.id.sbShutter
            "EV", "Compensação EV" -> R.id.sbEv
            "Bitrate" -> R.id.sbBitrate
            "Distância de foco", "Manual" -> R.id.sbFocus
            "Balanço de branco" -> R.id.spWb
            "Ganho de entrada" -> R.id.sbAudGain
            "Automático" -> return HelpTip(label, "Devolve ao aparelho o controle da distância de foco.")
            "Auto" -> return HelpTip(label, "Devolve ao aparelho o controle de ISO e obturador.")
            "4:3", "16:9", "1:1" -> return HelpTip("Proporção $label", "Ajusta o visor e o enquadramento do JPEG ou do vídeo SDR. O DNG usa o quadro do sensor.")
            "Resolução e FPS" -> return HelpTip(label, "Abre a escolha do tamanho da imagem e da taxa de quadros do vídeo.")
            "Painel" -> return HelpTip(label, "Mostra ou esconde os dados ao vivo da gravação: FPS, bitrate, tamanho e o caminho usado.")
            "20 Mbps" -> return HelpTip(label, "Arquivo menor e menos exigente para gravar. Bom para o dia a dia.")
            "100 Mbps" -> return HelpTip(label, "Mais qualidade e arquivo cerca de 5 vezes maior. Exige codificador e armazenamento rápidos.")
            "Voltar" -> return HelpTip(label, "Fecha o painel e volta ao visor.", true)
            else -> return null
        }
        return of(id)?.let { HelpTip(it.first, it.second, id in navigation) }
    }

    init {
        // ---- navegação ----
        e("Áudio rápido", "Abre o ganho do microfone e mostra quando esse ajuste entra no vídeo.", R.id.btnAudio)
        e("Luz", "Abre ISO, obturador e compensação de exposição.", R.id.btnLight)
        e("Foco rápido", "Alterna entre foco automático e manual e abre a régua de distância.", R.id.btnFocus)
        e("Manual", "Abre os ajustes completos. Começa em Exposição para fotos e em Vídeo para gravações.", R.id.modeManual)
        e("Ajuste durante a gravação", "Muda o parâmetro indicado acima da barra na captura atual.", R.id.sbFloat)
        e("Vídeo", "Resolução, taxa de quadros, codec, estabilização e HDR.", R.id.hdrVideo)
        e("Exposição", "ISO, obturador, compensação EV e trava de exposição.", R.id.hdrExp)
        e("Foco", "Distância de foco, toque no visor e transição A/B.", R.id.hdrFoco)
        e("Cor", "Balanço de branco, perfil de imagem e formato da foto.", R.id.hdrCor)
        e("Áudio", "Seleção e teste do microfone, ganho e processamento do som.", R.id.hdrAudio)
        e("Ferramentas", "Histograma, zebra e focus peaking no visor.", R.id.hdrFerr)
        e("Avançado", "Ativa e configura o codificador MediaCodec, com ajustes de compressão.", R.id.hdrAdv)
        e("Info", "Mostra capacidades, diagnósticos e resultados da câmera ativa.", R.id.hdrInfo)

        // ---- visor ----
        e("Visor da câmera", "Toque para focar ou faça uma pinça para ajustar o zoom. Com Toque trava o foco ligado, mantenha o dedo pressionado para voltar ao foco automático.", R.id.texture, R.id.film)
        e("Flash / lanterna", "Alterna entre desligado, automático e ligado. No vídeo, ligado acende a luz durante toda a gravação (útil no escuro, mas gasta bateria e esquenta). Na foto, o flash dispara junto com o clique.", R.id.btnFlash)
        e("Grade de composição", "Escolhe as linhas que ajudam a compor a imagem. Elas só aparecem no visor.", R.id.helpCompositionGrid)
        e("Proporção", "Escolhe 4:3, 16:9 ou 1:1 para o modo atual. A proporção muda o enquadramento e o arquivo salvo em JPEG ou em vídeo SDR.", R.id.btnAspect)
        e("Guias", "Abre as grades de composição.", R.id.btnGuides)
        e("Fechar ajustes", "Volta ao visor.", R.id.closeSheet)
        e("Opções", "Abre o temporizador, o visor limpo, o realce de foco, o histograma, a trava.", R.id.btnOptions)
        e("Bateria e espaço", "Mostra a bateria e o espaço livre no aparelho. Vídeo em alta resolução ocupa muito espaço: confira antes de gravar.", R.id.hudPill, R.id.tvBattery, R.id.tvStorage)
        e("Temporizador", "Atrasa o início da foto ou da gravação para você entrar no quadro. Cada toque alterna: desligado, 3 s ou 10 s.", R.id.btnTimer)
        e("Focus peaking", "Pinta de cor as bordas que estão nítidas, para você conferir o foco antes e durante a gravação. Só aparece na tela, não vai para o arquivo.", R.id.toolPeak)
        e("Histograma", "Gráfico da luz da imagem: esquerda = sombras, direita = luzes. Se o gráfico encosta na direita, partes da cena estão estouradas (brancas demais).", R.id.toolHist)
        e("Atualizações", "Verifica versões compatíveis no GitHub. O download é opcional e abre a página oficial.", R.id.btnUpdate)
        e("Travar controles", "Trava os campos do painel de ajustes para você não mudar nada sem querer durante a gravação. Toque de novo para liberar.", R.id.btnLock)
        e("Galeria", "Toque para rever as capturas do Kitsu. Em Recentes, filtre fotos ou vídeos. Segure uma miniatura para selecionar e compartilhar.", R.id.btnGallery)
        e("Obturador", "Tira uma foto ou inicia e encerra a gravação, conforme a opção escolhida no topo.", R.id.btnRec)
        e("Virar câmera", "Troca entre a câmera de trás e a frontal (selfie). Para virar durante o vídeo, ligue \"Virar gravando\" em Ferramentas antes do REC.", R.id.btnFlip)
        e("Lentes e zoom", "Troca de lente: 0.6x é a ultra grande-angular, 1x a principal e 2x o zoom. Só aparecem as lentes que o seu aparelho tem. Gravando, a troca só funciona quando a câmera aberta alcança a outra lente pelo zoom.", R.id.zoom06, R.id.zoom1x, R.id.zoom2x, R.id.zoomBar)
        e("Filtros analógicos", "Abra Filme para escolher o visual. Meu LUT desliga o Analógico e dá acesso ao K-Log.", R.id.modeAnalog)
        e("Desativar", "Voltar à imagem original sem trocar entre foto e vídeo.", R.id.btnFilmOff)
        e("Esconder controles", "Limpa o visor. Toque na imagem ou no mesmo botão para restaurar os controles.", R.id.btnClean)
        e("Foto ou vídeo", "Define se o obturador tira uma foto ou grava um vídeo, inclusive com o Analógico ligado.", R.id.modeBar, R.id.modeFoto, R.id.modeVideo)
        e("Força do filme", "Intensidade do visual de filme: 100% é o efeito completo e 0% deixa a imagem original.", R.id.analogIntensity, R.id.analogIntensityLabel)
        e("Painel ao vivo", "Dados técnicos em tempo real (tempo, foco, temperatura do aparelho). Ajuda a notar se o celular está esquentando durante o vídeo.", R.id.tvLive)
        e("Tempo de gravação", "O cronômetro mostra o FPS do visor após cerca de dois segundos. Confira a média do arquivo em Ferramentas após salvar o vídeo.", R.id.tvRecTimer)
        e("Nível do áudio", "Medidor do som que está sendo captado. Se chegar à parte vermelha, o áudio está estourando e vai distorcer.", R.id.audioOverlay)
        e("Modo sol", "Muda para um conjunto de ajustes para luz forte: exposição um pouco menor, balanço de branco luz do dia e vídeo de alta qualidade. Trava os controles no final.", R.id.btnSun)
        e("Executar foco A/B", "Move o foco suavemente até o ponto marcado mais distante da posição atual. Prepare A e B antes de gravar.", R.id.btnPull)
        e("Foco manual", "Toque para abrir o slider de foco acima do REC. Toque novamente para voltar ao foco automático.", R.id.fabFocus, R.id.recFocusSeek)
        e("Virar câmera", "Troca frontal e traseira em gravações compatíveis, sem encerrar o arquivo.", R.id.fabFlip)
        e("ISO (atalho)", "Toque para ligar a exposição manual e ajustar o ISO durante a gravação.", R.id.fabIso)
        e("Obturador (atalho)", "Atalho para ajustar o tempo de exposição sem abrir o painel.", R.id.fabShutter)
        e("EV (atalho)", "Atalho para clarear ou escurecer a imagem.", R.id.fabEv)
        e("Travar exposição (atalho)", "Congela o brilho atual para a imagem não clarear nem escurecer sozinha quando a luz muda durante o vídeo.", R.id.fabAe)
        e("Travar controles durante a gravação", "Bloqueia ajustes acidentais. Toque de novo para desbloquear.", R.id.fabLock)

        // ---- painel: Vídeo ----
        e("Lente", "Escolhe qual câmera do aparelho grava. Cada lente tem ângulo de visão e qualidade próprios; a principal costuma ser a melhor com pouca luz.", R.id.spLens)
        e("Resolução", "Tamanho da imagem do vídeo. 4K tem mais detalhe, mas gera arquivos enormes e aquece o aparelho; 1080p é o melhor equilíbrio para a maioria dos celulares.", R.id.spRes)
        e("Quadros por segundo", "Escolhe quantos quadros são gravados por segundo. Taxas maiores deixam o movimento mais fluido e exigem mais do aparelho.", R.id.spFps)
        e("Codec", "Formato de compressão do vídeo. HEVC (H.265) faz arquivos menores com a mesma qualidade; H.264 abre em mais aparelhos e programas.", R.id.spCodec)
        e("Outros codecs", "Mostra AV1, VP9 e APV quando o aparelho suporta. São para uso avançado e podem não abrir em todos os players.", R.id.swMoreCodecs, R.id.tvMoreCodecs)
        e("OIS para fotos", "Esta chave controla a lente nas fotos. Para o vídeo, abra Kitsu e ligue o Steady. O painel mostra o pedido e os modos informados pela câmera durante a gravação.", R.id.swOis)
        e("Bitrate", "Quantidade de dados por segundo do vídeo. Mais alto = mais qualidade e arquivo maior; muito baixo deixa a imagem com blocos.", R.id.sbBitrate, R.id.tvBitrate)
        e("Faixa dinâmica (HDR)", "SDR é o padrão e funciona em qualquer tela. HLG e HDR10 gravam em 10 bits, com mais cor e detalhe nas luzes, mas pedem tela e player compatíveis.", R.id.spHdr, R.id.tvHdr)
        e("Painel ao vivo", "Escolhe se a telemetria fica desligada, aparece no primeiro segundo ou durante toda a gravação. O cronômetro fica visível em todos os modos.", R.id.spLive)
        e("Forçar resolução", "Testa uma resolução que o aparelho não anuncia oficialmente (por exemplo 4K). Pode falhar; se a câmera recusar, o app volta ao normal. Só use se souber o que está fazendo.", R.id.spForceRes, R.id.tvForceInfo)
        e("Forçar fps", "Testa uma taxa de quadros que o aparelho não anuncia. Pode falhar; se a câmera recusar, o app volta ao normal.", R.id.spForceFps)

        // ---- painel: Exposição ----
        e("Modo manual", "Libera ISO e obturador para você escolher à mão, em vez de a câmera decidir. Dá controle total, mas exige atenção para não escurecer ou estourar a imagem.", R.id.swManual)
        e("ISO (manual)", "Sensibilidade do sensor. Mais alto clareia, mas aumenta o ruído.", R.id.sbIso, R.id.tvIso)
        e("Obturador (manual)", "Tempo de exposição de cada quadro. No vídeo não pode ser mais lento que a duração de um quadro (1/fps).", R.id.sbShutter, R.id.tvShutter)
        e("EV", "Compensação de exposição: clareia ou escurece a imagem no modo automático.", R.id.sbEv, R.id.tvEv)
        e("Travar exposição (AE)", "Congela o brilho atual. Evita que a imagem clareie ou escureça sozinha quando algo claro ou escuro entra no quadro.", R.id.swAeLock)

        // ---- painel: Foco ----
        e("Foco manual", "Você controla a distância do foco no controle deslizante. Evita o foco automático ficar ‘pulsando’ durante o vídeo.", R.id.swManualFocus, R.id.sbFocus, R.id.tvFocus)
        e("Toque trava o foco", "Ao tocar na imagem, a câmera foca e mantém o foco travado até o próximo toque. Toque longo volta ao automático.", R.id.swTapLock)
        e("Marcar A / B", "Guarda a posição de foco atual como ponto A (início) ou ponto B (fim) do focus pull.", R.id.btnMarkA, R.id.btnMarkB, R.id.tvPull)
        e("Duração do focus pull", "Tempo que o foco leva para ir de A até B. Mais longo = transição mais suave.", R.id.sbPullDur, R.id.tvPullDur)
        e("Aceleração suave", "Faz o focus pull começar e terminar devagar, em vez de andar sempre na mesma velocidade. Fica mais natural.", R.id.swEase)

        // ---- painel: Cor ----
        e("Balanço de branco", "Automático ou predefinido para o tipo de luz (sol, nublado, lâmpada...). Fixar um valor evita a cor mudar durante o vídeo quando a cena muda.", R.id.spWb)
        e("Ajuste fino da cor", "Puxa a cor da imagem para o quente (amarelo) ou para o frio (azul) a partir do balanço de branco escolhido.", R.id.sbWbShift, R.id.tvWbShift)
        e("Perfil de imagem", "Define o contraste e a cor do vídeo. O padrão já sai pronto; perfis mais planos guardam mais detalhe nas luzes e sombras para corrigir depois.", R.id.spProfile)
        e("Redução de ruído", "Suaviza o granulado, principalmente com pouca luz. Em excesso, deixa a imagem borrada e sem detalhe.", R.id.spNr)
        e("Nitidez", "Realça os contornos. Em excesso cria bordas artificiais e acentua o ruído.", R.id.spEdge)
        e("Kitsu", "Abra aqui os seletores de Selfie e Steady. Ligue um recurso para ver seus ajustes. Fechar o painel mantém sua escolha nesta sessão.", R.id.btnKitsu)
        e("Kitsu Steady", "Ligue para estabilizar o vídeo em SDR. Escolha o modo ou ajuste a estabilização nativa. Desligue para interromper o processamento.", R.id.switchSteady, R.id.steadyCard)
        e("Kitsu Selfie", "Use a câmera frontal em Foto. Automático adapta a sequência à cena. Rápido prioriza o instante. Máxima qualidade usa mais quadros quando há memória e o aparelho está frio. Para comparar o resultado, ative Salvar também a referência.", R.id.switchSelfie, R.id.selfieCard)
        e("Selfie em baixa luz", "Empilhar combina 6 fotos para reduzir ruído. O modo noturno usa a extensão da câmera frontal no modo Foto com JPEG, flash desligado e exposição automática. O zoom depende do aparelho. Os dois demoram mais: segure firme.", R.id.spLowLight)
        e("Filtro de ruído (selfie)", "Força do filtro que limpa o granulado das selfies. Mais forte = pele mais lisa, com risco de perder detalhe.", R.id.sbDenoise, R.id.tvDenoise)
        e("Força automática", "O app mede o ruído da foto e escolhe sozinho a intensidade do filtro.", R.id.swAutoNr)
        e("Textura (selfie)", "Devolve detalhe fino à pele depois do filtro, para não ficar com aspecto de plástico.", R.id.sbTexture, R.id.tvTexture)
        e("Resolução (selfie)", "Na resolução automática, esta barra controla a selfie clássica. Escolha Multiquadro para combinar amostras de até quatro imagens ou Neural para testar a rede local.", R.id.sbUpscale, R.id.tvUpscale)
        e("Grão", "Adiciona um granulado fino, parecido com filme, que disfarça a suavização e dá um acabamento mais natural.", R.id.sbGrain, R.id.tvGrain)
        e("Formato da foto", "JPEG usa o processamento da câmera. YUV é convertido em JPEG. RAW salva um DNG com os dados do sensor na frontal ou traseira, quando compatível.", R.id.spStillFmt, R.id.tvFmtHint)

        // ---- painel: Cinema ----
        e("Ângulo do obturador", "Define o tempo de exposição do jeito do cinema, em graus. 180° (padrão) dá o desfoque de movimento mais natural: obturador de 1/(2 × fps).", R.id.swAngle, R.id.sbAngle, R.id.tvAngle)
        e("Anti-flicker", "Evita faixas escuras e piscadas em luz de lâmpada, LED e fluorescente, ajustando o obturador à frequência da rede elétrica.", R.id.swFlicker)
        e("Frequência da rede", "Frequência da rede elétrica do seu local: 60 Hz no Brasil e nas Américas, 50 Hz na maior parte da Europa e Ásia. Usada pelo anti-flicker.", R.id.spMains)
        e("Correção da prévia", "No K-Log, mostra Rec.709 no visor. No Flat, recupera contraste e saturação. A correção fica fora do arquivo.", R.id.swMonLut)
        e("K-Log", "Use Vídeo SDR sem Analógico. O automático testa RAW antes de gravar e passa para híbrido se necessário. Somente RAW recusa câmeras incompatíveis. A saída é vídeo K-Log de 8 bits para edição.", R.id.spKLog)
        e("Ajuste por lente", "Trave a exposição e ocupe o centro do visor com um cartão cinza 18%. O ajuste é calculado pela prévia e salvo para a lente atual. Zerar restaura a curva original.", R.id.kLogGray, R.id.kLogReset)
        e("Lupa de foco", "Amplia o preview para conferir o foco com precisão. Só na tela, não altera o vídeo.", R.id.swLupa)
        e("Ampliação da lupa", "Escolhe quantas vezes a lupa amplia a imagem.", R.id.spLupa)

        // ---- painel: Áudio ----
        e("Medidor de nível", "Mostra o pico do microfone em dBFS. Deixe margem abaixo de 0 dBFS para evitar que os picos saturem.", R.id.audioMeter, R.id.tvAudMeter)
        e("Microfone", "Escolhe qual microfone grava: o do aparelho, de fone ou USB, quando disponíveis.", R.id.spAudMic)
        e("Fonte do sinal", "Modo de captação do áudio. O padrão otimiza para vídeo; ‘bruto’ desliga o controle automático de volume do aparelho.", R.id.spAudSource)
        e("Canais", "Mono usa um canal; estéreo grava esquerda e direita, dando sensação de espaço.", R.id.spAudChannels)
        e("Taxa de amostragem", "Quantas vezes por segundo o som é medido. 48 kHz é o padrão para vídeo.", R.id.spAudRate)
        e("Bitrate do áudio", "Qualidade do som compactado (AAC). Mais alto = som melhor e arquivo um pouco maior.", R.id.spAudBitrate)
        e("Ganho de entrada", "Amplifica ou reduz o sinal do microfone. Afeta o medidor de teste e o arquivo quando a gravação usa o codificador avançado.", R.id.sbAudGain, R.id.tvAudGain)
        e("Corte de graves", "Reduz graves de vento e manuseio. Pode ser ouvido no teste e entra no arquivo na gravação avançada.", R.id.spAudLowCut)
        e("Limitador", "Segura os picos de som para o áudio não estourar acima de −1 dBFS. Funciona na gravação avançada.", R.id.swAudLimiter)
        e("Monitoramento pelo fone", "Reproduz o sinal captado em fones compatíveis durante o teste do microfone ou na gravação avançada.", R.id.swAudMonitor)

        // ---- painel: Ferramentas ----
        e("Histograma", "Mostra o gráfico de luz da imagem na tela. Só serve de apoio, não altera o vídeo.", R.id.swHist)
        e("Zebra", "Marca com listras as áreas muito claras, que estão estourando. O controle define a partir de qual brilho a marcação aparece.", R.id.swZebra, R.id.sbZebra, R.id.tvZebra)
        e("Focus peaking", "Pinta de cor as bordas nítidas para conferir o foco. Escolha a cor que mais contrasta com a cena e ajuste a sensibilidade.", R.id.swPeaking, R.id.spPeakColor, R.id.sbPeak, R.id.tvPeak)


        // ---- painel: Avançado ----
        e("Codificador avançado", "Usa o codificador de vídeo do aparelho (MediaCodec) com controle fino de qualidade. Necessário para HDR e para os codecs extras.", R.id.swAdv)
        e("Preset", "Conjunto pronto de ajustes do codificador, para quem não quer configurar tudo à mão.", R.id.spPreset)
        e("Encoder", "Escolhe qual codificador do aparelho faz a compressão. Os de hardware são rápidos e gastam menos bateria.", R.id.spEncoder)
        e("Modo de bitrate", "VBR varia o bitrate conforme a cena (melhor qualidade por tamanho); CBR mantém constante (mais previsível); CQ prioriza a qualidade.", R.id.spBrMode)
        e("Qualidade", "Nível de qualidade do vídeo nos modos que usam esse controle. Mais alto = imagem melhor e arquivo maior.", R.id.sbQuality, R.id.tvQuality)
        e("Intervalo de quadros I (GOP)", "De quanto em quanto tempo o vídeo guarda um quadro completo. Intervalos menores facilitam a edição, mas aumentam o arquivo.", R.id.spGop)
        e("B-frames", "Quadros extras que ajudam a comprimir mais. Melhoram a eficiência, mas nem todo aparelho ou editor lida bem com eles.", R.id.spBFrames)
        e("Perfil do codec (8 bits)", "Nível de recursos do codec. Perfis mais altos comprimem melhor, mas nem todo player toca.", R.id.spEncProfile)
        e("Faixa de cor", "Limitada (padrão de TV) ou total (usa todos os níveis). Total aproveita mais tons, mas alguns players mostram errado.", R.id.spRange)
        e("Padrão de cor", "Define o padrão de cores do vídeo: BT.709 para HD, BT.2020 para HDR.", R.id.spStd)
        e("Áudio sem processamento", "Grava o áudio sem os filtros do aparelho (cancelamento de ruído e ganho automático). Dá mais controle, mas capta mais ruído.", R.id.swUnproc)
        e("Codificador", "Resumo do codificador selecionado.", R.id.tvAdv)

        // ---- painel: Info ----
        e("Informações da câmera", "Mostra o que a câmera do aparelho informa: nível de hardware, ISO, foco, estabilização e o perfil de desempenho detectado pelo app.", R.id.tvInfo)
        e("Detectar rostos", "Pede à câmera para localizar rostos. Só funciona se o aparelho declarar o recurso.", R.id.swFace)
        e("Reservar 1 EV (K-Log)", "Na exposição automática, escurece 1 EV para proteger as altas luzes. Clareie depois na edição.", R.id.kLogReserve)
        e("Medir cartão 18%", "Aponte para um cartão cinza 18% com a mesma luz da cena. O app ajusta a exposição para o cinza chegar ao alvo de 42% no K-Log.", R.id.kLogMeter)
        e("Medir resposta da lente", "Faz 5 exposições para medir como a câmera responde à luz. Mantenha o aparelho e a cena parados.", R.id.kLogProfile)
        e("KNCS", "Liga o processamento de cor do Kitsu em foto e vídeo. Usa a GPU, o que pesa mais que a câmera direta.", R.id.switchKncs)
        e("Comparar no visor", "Mostra a comparação do KNCS apenas na tela, para avaliar o efeito.", R.id.kncsCompare)
        e("Curva SDR", "Escolhe o contraste e o caráter de cor aplicados em foto e vídeo SDR.", R.id.kncsTone)
        e("Curva Log", "Escolhe a codificação usada ao ativar o K-Log. A K-Log 2 é experimental.", R.id.kncsLog)
        e("Entrada da LUT", "Informa qual entrada e saída a sua LUT importada espera. A opção errada altera cor e contraste.", R.id.kncsInput)
        e("Fidelidade à LUT", "Procura manter o resultado da LUT importada como ela foi criada, com menos ajustes do app.", R.id.kncsFaith)
        e("Kitsu Steady", "Escolhe o modo de estabilização do Kitsu e o ajuste fino. Recorta um pouco a imagem.", R.id.btnSteady)
        e("Estabilização do aparelho", "Alterna a estabilização nativa da câmera. As opções dependem do que o celular oferece.", R.id.btnNativeStab)
    }
}

/**
 * Controla o modo ajuda: o botão "?" liga e desliga. Ligado, um toque num botão mapeado mostra o texto dele em vez de
 * executar a ação. A navegação continua disponível para acessar as outras explicações.
 */
class HelpController(private val act: MainActivity) {
    var on = false
        private set
    private var downView: View? = null
    private var lastX = 0f
    private var lastY = 0f
    private var scrolling = false
    private var scrollTarget: View? = null
    private val slop = ViewConfiguration.get(act).scaledTouchSlop
    private val hide = Runnable { hideNow() }

    fun attach() {
        act.findViewById<View>(R.id.btnHelp)?.setOnClickListener { setOn(!on) }
        act.findViewById<View>(R.id.tvHelp)?.setOnClickListener { hideNow() }
    }

    fun setOn(v: Boolean) {
        on = v
        clearPendingDown()
        act.findViewById<View>(R.id.btnHelp)?.isSelected = v
        if (v) show("Ajuda", "Toque em um controle para ver a dica. Para sair, toque novamente no ponto de interrogação.", 4200L)
        else hideNow()
    }

    private fun clearPendingDown() {
        scrolling = false
        scrollTarget = null
        downView = null
    }

    /** Retarda o toque para distinguir uma explicação de um gesto de rolagem. */
    fun handleTouch(ev: MotionEvent): Boolean {
        if (!on) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clearPendingDown()
                val x = ev.x.toInt()
                val y = ev.y.toInt()
                if (inside(act.findViewById(R.id.btnHelp), x, y) || inside(act.findViewById(R.id.btnLanguage), x, y)) return false
                val box = act.findViewById<View>(R.id.tvHelp)
                val target = find(act.window.decorView, x, y)
                val outside = target == null || target.id == R.id.texture || target.id == R.id.film
                downView = if (box.visibility == View.VISIBLE && (outside || inside(box, x, y))) box else target
                if (downView == null) return false
                lastX = ev.x
                lastY = ev.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val view = downView ?: return false
                val dx = lastX - ev.x
                val dy = lastY - ev.y
                if (!scrolling) {
                    if (kotlin.math.abs(dx) <= slop && kotlin.math.abs(dy) <= slop) return true
                    scrolling = true
                    val horizontal = kotlin.math.abs(dx) > kotlin.math.abs(dy)
                    scrollTarget = generateSequence(view.parent as? View) { it.parent as? View }
                        .firstOrNull { if (horizontal) it is android.widget.HorizontalScrollView else it is android.widget.ScrollView }
                }
                scrollTarget?.scrollBy(dx.toInt(), dy.toInt())
                lastX = ev.x
                lastY = ev.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val v = downView ?: return false
                val wasScrolling = scrolling
                clearPendingDown()
                if (wasScrolling) return true
                if (v.id == R.id.tvHelp) { hideNow(); return true }
                val tip = HelpTexts.forView(v) ?: return true
                if (tip.opensControls && v.isEnabled) v.performClick()
                val body = if (v.isEnabled) tip.body else tip.body + "\nIndisponível nas configurações atuais."
                show(tip.title, body, (3500L + body.length * 45L).coerceAtMost(12000L))
                return true
            }
            MotionEvent.ACTION_CANCEL -> { val had = downView != null; clearPendingDown(); return had }
            else -> return downView != null
        }
    }

    private fun inside(v: View, x: Int, y: Int): Boolean {
        val r = Rect()
        return v.visibility == View.VISIBLE && v.getGlobalVisibleRect(r) && r.contains(x, y)
    }

    // procura, de cima para baixo, a view com texto de ajuda sob o dedo
    private fun find(v: View, x: Int, y: Int): View? {
        if (v.visibility != View.VISIBLE) return null
        val r = Rect()
        if (!v.getGlobalVisibleRect(r) || !r.contains(x, y)) return null
        if (v is ViewGroup) {
            for (i in v.childCount - 1 downTo 0) {
                val f = find(v.getChildAt(i), x, y)
                if (f != null) return f
            }
        }
        return if (HelpTexts.forView(v) != null) v else null
    }

    private fun show(title: String, body: String, ms: Long) {
        val tv = act.findViewById<TextView>(R.id.tvHelp) ?: return
        val localizedTitle = uiText(title)
        val sb = SpannableStringBuilder(localizedTitle)
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, localizedTitle.length, 0)
        sb.setSpan(ForegroundColorSpan(act.getColor(R.color.accent)), 0, localizedTitle.length, 0)
        sb.append("\n").append(uiText(body))
        tv.removeCallbacks(hide)
        tv.animate().cancel()
        tv.displayText = sb
        tv.visibility = View.VISIBLE
        tv.alpha = 0f
        tv.animate().alpha(1f).setDuration(120).start()
        tv.postDelayed(hide, ms)
    }

    private fun hideNow() {
        val tv = act.findViewById<TextView>(R.id.tvHelp) ?: return
        tv.removeCallbacks(hide)
        tv.animate().cancel()
        tv.visibility = View.GONE
    }
}
