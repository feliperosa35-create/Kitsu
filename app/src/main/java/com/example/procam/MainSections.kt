package com.example.procam

import android.hardware.camera2.*
import android.graphics.Bitmap
import android.media.MediaCodecList
import android.view.View
import android.os.Bundle
import android.widget.*
import java.util.*

internal fun MainActivity.sectionMask(): Int {
    var m = 0
    sectionDefs.forEachIndexed { i, d -> if (findViewById<View>(d.second).visibility == View.VISIBLE) m = m or (1 shl i) }
    return m
}

internal fun MainActivity.applySheet() {
    val sc = findViewById<ScrollView>(R.id.contentScroll)
    val kitsu = sheetOpen && dockShortcut == R.id.secKitsu
    findViewById<View>(R.id.tabScroll).visibility = if (kitsu) View.GONE else View.VISIBLE
    findViewById<TextView>(R.id.sheetHeading).displayText = if (kitsu) "Kitsu" else "Ajustes"
    findViewById<View>(R.id.secKitsu).visibility = if (kitsu) View.VISIBLE else View.GONE
    sectionDefs.forEachIndexed { index, (_, id) ->
        findViewById<View>(id).visibility = if (!kitsu && index == selectedSection) View.VISIBLE else View.GONE
    }
    refreshKitsuPanel()
    val show = !sheetMode || sheetOpen
    if (show && sheetMode) {
        val lp = sc.layoutParams
        val height = resources.displayMetrics.heightPixels - navInset
        // A folha substitui a barra de captura. Preservar o topo do visor para voltar por toque.
        val maximum = ((height * 0.58f).toInt() - dpPx(if (kitsu) 62 else 120)).coerceAtLeast(dpPx(112))
        lp.height = if (kitsu && !selfie.enabled && !steadyEnabled) {
            val body = findViewById<View>(R.id.secKitsu)
            body.measure(View.MeasureSpec.makeMeasureSpec((resources.displayMetrics.widthPixels - dpPx(60)).coerceAtLeast(1),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
            minOf(maximum,body.measuredHeight + sc.paddingTop + sc.paddingBottom)
        } else maximum
        sc.layoutParams = lp
    }
    sc.visibility = if (show) View.VISIBLE else View.GONE
    if (show && findViewById<View>(R.id.secFerr).visibility == View.VISIBLE) refreshCaptureTools()
    sectionDefs.forEachIndexed { i, (h, _) -> findViewById<View>(h).isSelected = i == selectedSection }
    // com a folha fechada, o resumo ocupa o lugar dela
    findViewById<View>(R.id.tvStatus)?.visibility = if (sheetMode && !sheetOpen) View.VISIBLE else View.GONE
    updateStatus()
    refreshAudioMeter()
}

// fromTap: toque do usuário. Tocar na aba ativa fecha a folha; tocar em outra abre/troca.
internal fun MainActivity.selectSection(index: Int, fromTap: Boolean) {
    if (sheetMode && fromTap && index == selectedSection && sheetOpen) {
        closeProPanel() // tocar na aba ativa fecha o painel inteiro (abas + folha)
        return
    } else {
        selectedSection = index
        if (sheetMode && fromTap) sheetOpen = true
    }
    if (fromTap) dockShortcut = View.NO_ID
    applySheet()
    if (sectionDefs[selectedSection].second == R.id.secAudio && isSpAudMicReady) refreshMicList()
    if (fromTap) {
        dockShortcut = when (sectionDefs[selectedSection].second) {
            R.id.secAudio -> R.id.secAudio
            R.id.secFoco -> R.id.secFoco
            R.id.secExp -> R.id.secExp
            else -> View.NO_ID
        }
        findViewById<ScrollView>(R.id.contentScroll).scrollTo(0, 0)
        refreshChrome()
    }
    // mantém a aba escolhida visível na barra de abas
    val bar = findViewById<HorizontalScrollView>(R.id.tabScroll)
    val tab = findViewById<View>(sectionDefs[selectedSection].first)
    bar.post { bar.smoothScrollTo((tab.left - (bar.width - tab.width) / 2).coerceAtLeast(0), 0) }
}

/** Fecha a folha e as abas do Pro. */
internal fun MainActivity.closeProPanel() {
    sheetOpen = false
    dockShortcut = View.NO_ID
    findViewById<View>(R.id.dock).visibility = View.GONE
    applySheet()
    refreshChrome()
}

internal fun MainActivity.setupSections(saved: Bundle?) {
    selfie.bind()
    findViewById<View>(R.id.closeSheet).setOnClickListener { closeProPanel() }
    val mask = saved?.getInt("sections", 1) ?: 1 // padrão: aba VÍDEO
    val first = Integer.numberOfTrailingZeros(mask).takeIf { it < sectionDefs.size } ?: 0
    sheetOpen = saved?.getBoolean("sheetOpen") ?: false
    findViewById<View>(R.id.dock).visibility = if (sheetOpen) View.VISIBLE else View.GONE
    sectionDefs.forEachIndexed { i, (h, _) -> findViewById<View>(h).setOnClickListener { selectSection(i, true) } }
    selectedSection = first
    selectSection(first, false)
    refreshChrome()
}

internal fun MainActivity.zebraPercent() = 60 + sbZebra.progress

internal fun MainActivity.scheduleAnalysis() {
    if (meterEnabled || swHist.isChecked || swZebra.isChecked || swPeaking.isChecked || pro.falseColor || pro.waveform) {
        val interval = if (meterEnabled && DeviceProfile.tier == DeviceProfile.Tier.FULL) 200L else DeviceProfile.analysisMs
        ui.postDelayed(analysisRunnable, interval)
    }
}

internal fun MainActivity.startAnalysis() {
    analysisGeneration++
    ui.removeCallbacks(analysisRunnable)
    histView.visibility = if (swHist.isChecked) android.view.View.VISIBLE else android.view.View.GONE
    zebraView.visibility = if (swZebra.isChecked) android.view.View.VISIBLE else android.view.View.GONE
    peakView.visibility = if (swPeaking.isChecked) android.view.View.VISIBLE else android.view.View.GONE
    meterEnabled = meterActive()
    meterSmoother.reset()
    portraitGuide.visibility = if (meterEnabled) View.VISIBLE else View.GONE
    portraitLabel.visibility = portraitGuide.visibility
    if (!meterEnabled) meterTarget = null
    showMeter(null, null)
    scheduleAnalysis()
    refreshToolsUi()
}

// Lê um quadro reduzido do preview (a imagem que será gravada, com o perfil aplicado)
internal fun MainActivity.peakColor(): Int = when (spPeakColor.selectedItemPosition) {
    0 -> 0xFFFF1744.toInt()
    1 -> 0xFF00E676.toInt()
    2 -> 0xFFFFEA00.toInt()
    else -> 0xFFFFFFFF.toInt()
}

// Sobel sobre a luminância; ignora regiões quase pretas para o ruído não virar peaking
internal fun MainActivity.computePeaking(lum: IntArray, w: Int, h: Int, th: Int): BooleanArray {
    val edge = BooleanArray(w * h)
    for (y in 1 until h - 1) {
        var i = y * w + 1
        for (x in 1 until w - 1) {
            if (lum[i] > 16) {
                val a = lum[i - w - 1]; val b = lum[i - w]; val c = lum[i - w + 1]
                val d = lum[i - 1]; val f = lum[i + 1]
                val g = lum[i + w - 1]; val hh = lum[i + w]; val k = lum[i + w + 1]
                val gx = (c + 2 * f + k) - (a + 2 * d + g)
                val gy = (g + 2 * hh + k) - (a + 2 * b + c)
                if (Math.abs(gx) + Math.abs(gy) > th) edge[i] = true
            }
            i++
        }
    }
    return edge
}

// Lê um quadro reduzido do preview (a imagem que será gravada, com o perfil aplicado)
internal fun MainActivity.analyzeFrame() {
    if (analysisBusy) return
    val source = if (film.cameraAttached && film.isShown) film else texture
    if (!source.isAvailable || source.width == 0 || source.height == 0) return
    val epoch = analysisGeneration
    val meterSession = if (meterEnabled && deviceOri == 0 && isPreviewSizeReady &&
        previewImgW > 0f && previewImgH > 0f) session else null
    if (meterEnabled && meterSession == null) {
        showMeter(null, null)
        meterSmoother.reset()
        if (!swHist.isChecked && !swPeaking.isChecked && !swZebra.isChecked && !pro.falseColor && !pro.waveform) return
    }
    val hardware = if (meterSession != null) meterArea() else null
    val manual = if (meterSession != null && faceMode < 0) centerGuide(source.width, source.height) else null
    val sx = if (meterSession != null) source.width / previewImgW else 1f
    val sy = if (meterSession != null) source.height / previewImgH else 1f
    val portrait = source.height > source.width
    val peak = swPeaking.isChecked
    val sc = DeviceProfile.analysisScale
    // O detector auxiliar exige largura par. Manter a proporção da câmera evita esticar o rosto.
    val short = ((if (peak) 216 else 144) * sc).toInt().coerceAtLeast(32)
    val long = ((if (peak) 384 else 256) * sc).toInt().coerceAtLeast(32)
    val bw = if (meterSession != null) maxOf(short, if (sc < 1f) 144 else 192) / 2 * 2
        else if (portrait) short else long
    val bh = if (meterSession != null) (bw * previewSize.width / previewSize.height).coerceIn(32, 432)
        else if (portrait) long else short
    // Bound the number of outstanding requests, including PixelCopy and CPU work.
    analysisBusy = true
    val requestId = ++analysisRequestId
    var awaiting = true
    fun clearStaleTools() {
        if (epoch != analysisGeneration || isDestroyed ||
            android.os.SystemClock.uptimeMillis() - analysisLastGoodAt < 1500L) return
        if (swHist.isChecked) histView.clearSample()
        if (swPeaking.isChecked) peakView.clearSample()
        if (swZebra.isChecked) zebraView.clearSample()
        if (meterEnabled) { showMeter(null,null); meterSmoother.reset() }
        showProImages(null to null)
    }
    fun current() = requestId == analysisRequestId && awaiting
    ui.postDelayed({
        if (current()) {
            awaiting = false
            analysisBusy = false
            clearStaleTools()
        }
    }, 1500L)
    val th = zebraPercent() * 255 / 100
    val doHist = swHist.isChecked; val doZebra = swZebra.isChecked
    val pkTh = 420 - sbPeak.progress * 4; val pkColor = if (peak) peakColor() else 0
    fun consume(bmp:Bitmap?) {
        if (!current()) { bmp?.recycle(); return }
        awaiting = false
        if (bmp == null || epoch != analysisGeneration || isDestroyed ||
            (if (film.cameraAttached && film.isShown) film else texture) !== source) {
            bmp?.recycle()
            analysisBusy = false
            clearStaleTools()
            return
        }
        analysisLastGoodAt = android.os.SystemClock.uptimeMillis()
        try { ioExec.execute {
        try {
            if (analysisPixels.size != bw * bh) {
                analysisPixels = IntArray(bw * bh)
                analysisLuma = IntArray(bw * bh)
            }
            val px = analysisPixels
            val lum = analysisLuma
            bmp.getPixels(px, 0, bw, 0, 0, bw, bh)
            val hist = if (doHist) IntArray(256) else null
            val mask = if (doZebra) BooleanArray(px.size) else null
            for (i in px.indices) {
                val c = px[i]
                val y = (77 * ((c shr 16) and 255) + 150 * ((c shr 8) and 255) + 29 * (c and 255)) shr 8
                lum[i] = y
                if (hist != null) hist[y]++
                if (mask != null && y >= th) mask[i] = true
            }
            val detected = hardware ?: if (meterSession != null)
                meterFinder.find(px, bw, bh, epoch)?.toBuffer(1f / sx, 1f / sy)?.takeIf { it.visibleOnScreen() }
                else null
            val area = detected ?: manual
            val sample = area?.toBuffer(sx, sy)
            val raw = sample?.let { measurePortrait(lum, bw, bh, it) }
            val pk = if (peak) computePeaking(lum, bw, bh, pkTh) else null
            val monitor = proImages(lum, bw, bh)
            ui.post {
                if (epoch != analysisGeneration) return@post
                if (meterEnabled && meterSession != null && meterSession === session && deviceOri == 0) {
                    val live = meterArea()
                    when {
                        live != null && hardware == null -> showMeter(live, meterSmoother.next(null), true)
                        live == null && hardware != null -> showMeter(null, meterSmoother.next(null))
                        else -> showMeter(live ?: area, meterSmoother.next(raw), detected != null)
                    }
                }
                if (hist != null) histView.update(hist, px.size)
                if (mask != null) zebraView.update(mask, bw, bh)
                if (pk != null) peakView.update(pk, bw, bh, pkColor)
                showProImages(monitor)
            }
        } catch (_: Exception) {
        } finally { bmp.recycle(); analysisBusy = false }
        } } catch (_: java.util.concurrent.RejectedExecutionException) {
            bmp.recycle(); analysisBusy = false
        }
    }
    // PixelCopy reads the latest queued buffer asynchronously. On a device
    // that rejects a TextureView surface, preserve tools outside REC only
    // using an infrequent legacy read; never block the UI to read during REC.
    fun compatibility() {
        if (!current()) return
        val now = android.os.SystemClock.uptimeMillis()
        if (!recording && !film.encoderAttached && now >= analysisFallbackAt) {
            analysisFallbackAt = now + 1000L
            val bmp = runCatching { source.getBitmap(bw,bh) }.getOrNull()
            consume(bmp)
        } else consume(null)
    }
    fun copySurface() {
        if (!current()) return
        val st = source.surfaceTexture
        if (st == null || st.isReleased) { consume(null); return }
        val surfaceId = System.identityHashCode(st)
        if (surfaceId == analysisCopyFailedSurface &&
            android.os.SystemClock.uptimeMillis() < analysisCopyFailedUntil) { compatibility(); return }
        fun failCopy() {
            if (current()) {
                analysisCopyFailedSurface = surfaceId
                analysisCopyFailedUntil = android.os.SystemClock.uptimeMillis() + 3000L
            }
            compatibility()
        }
        val surface = android.view.Surface(st)
        val bmp = Bitmap.createBitmap(bw,bh,Bitmap.Config.ARGB_8888)
        try {
            android.view.PixelCopy.request(surface,bmp,{ code ->
                surface.release()
                if (code == android.view.PixelCopy.SUCCESS) consume(bmp)
                else { bmp.recycle(); failCopy() }
            },ui)
        } catch (_: Exception) {
            surface.release(); bmp.recycle(); failCopy()
        }
    }
    // The GL renderer can read the actual post-effect display image, without
    // rendering a second copy of the look. Non-GL preview uses PixelCopy.
    if (source !== film || !film.requestMonitor(bw,bh) { bmp ->
            if (bmp != null) consume(bmp) else copySurface()
        }) copySurface()
}

// ---------- Dados de vídeo para a interface ----------
internal fun MainActivity.encoderBitrateInfo(mime: String): String = try {
    val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }
    if (list.isEmpty()) "nenhum" else list.joinToString { ci ->
        val r = ci.getCapabilitiesForType(mime).videoCapabilities.bitrateRange
        "${ci.name} ${r.lower / 1_000_000}–${r.upper / 1_000_000} Mbps"
    }
} catch (e: Exception) { "indisponível" }

internal fun MainActivity.bitrateReport(ok: Boolean, size: Long): String {
    val dur = (recEndElapsedNs - recStartElapsedNs) / 1e9
    if (!ok || size <= 0 || dur <= 0.0) return ""
    val mbps = size * 8 / dur / 1e6
    val asked = recBitrate / 1e6
    return "\nBitrate médio medido: %.1f Mbps (pedido: %.0f, inclui áudio)".format(mbps, asked) +
        (if (mbps < asked * 0.8) "\n⚠ Abaixo do pedido: limite do encoder ou cena com pouco detalhe" else "")
}
