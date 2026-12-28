package com.example.procam

import android.hardware.camera2.*
import android.view.View
import android.widget.*
import java.util.*
import com.example.procam.MainActivity.CameraSettings

internal fun MainActivity.dpPx(v: Int) = (v * resources.displayMetrics.density).toInt()

internal fun MainActivity.setupNewUi() {
    val settingsBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            dismissViewfinderPanel()
        }
    }
    cameraSettingsBack = settingsBack
    onBackPressedDispatcher.addCallback(this, settingsBack)
    findViewById<View>(R.id.toolPeak)?.setOnClickListener { swPeaking.isChecked = !swPeaking.isChecked }
    findViewById<View>(R.id.toolHist)?.setOnClickListener { swHist.isChecked = !swHist.isChecked }
    findViewById<View>(R.id.btnLicenses)?.setOnClickListener {
        val files = listOf("licenses/GPL-3.0-only.txt", "licenses/Kitsu-MIT-through-1.8.1.txt",
            "third_party/THIRD_PARTY_NOTICES.md", "licenses/STATUS.md")
        val terms = files.joinToString("\n\n────────\n\n") { name ->
            runCatching { assets.open(name).bufferedReader().use { it.readText() } }.getOrDefault(name)
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.kitsu_licenses_title)
            .setMessage(getString(R.string.kitsu_licenses_intro) + "\n\n" + terms)
            .setPositiveButton(R.string.kitsu_licenses_close, null)
            .show()
    }

    refreshToolsUi()
    refreshChrome()
}

internal fun MainActivity.syncViewfinderBack() {
    cameraSettingsBack?.isEnabled = cameraSettings != null || sheetOpen || cleanView ||
        findViewById<View>(R.id.optionsRow).visibility == View.VISIBLE ||
        filmPanel?.panelView?.visibility == View.VISIBLE
}

internal fun MainActivity.dismissViewfinderPanel(): Boolean {
    when {
        cameraSettings != null -> closeCameraSettings()
        sheetOpen -> closeProPanel()
        findViewById<View>(R.id.optionsRow).visibility == View.VISIBLE -> showCameraOptions(false)
        cleanView -> findViewById<View>(R.id.btnClean).performClick()
        lutBrowsing -> disableAnalog()
        filmPanel?.panelView?.visibility == View.VISIBLE -> {
            filmPanelCollapsed = true
            refreshFilmPanel()
            syncViewfinderBack()
        }
        else -> return false
    }
    return true
}

internal fun MainActivity.toggleSettingsSheet(section: Int? = null) {
    if (recording || cleanView) return
    val index = sectionDefs.indexOfFirst { it.second == section }.takeIf { it >= 0 } ?: selectedSection
    val shortcut = section ?: View.NO_ID
    if (sheetOpen && dockShortcut == shortcut && index == selectedSection) {
        closeProPanel()
        return
    }
    closeCameraSettings()
    showCameraOptions(false)
    dockShortcut = shortcut
    sheetOpen = true
    findViewById<View>(R.id.dock).visibility = View.VISIBLE
    if (shortcut == R.id.secKitsu) applySheet() else selectSection(index, false)
    findViewById<ScrollView>(R.id.contentScroll).scrollTo(0, 0)
    refreshChrome()
}

internal fun MainActivity.refreshToolsUi() {
    if (!isSwHistReady || !isSwPeakingReady) return
    findViewById<View>(R.id.toolPeak).isSelected = swPeaking.isChecked
    findViewById<View>(R.id.toolHist).isSelected = swHist.isChecked
}

internal fun MainActivity.refreshChrome() {
    val tools = !recording && !cleanView
    val photo = isPhotoMode()
    val show = if (tools) View.VISIBLE else View.GONE
    findViewById<View>(R.id.topBar).visibility = show
    findViewById<View>(R.id.btnGallery).visibility = show
    findViewById<View>(R.id.modeBar).visibility = show
    findViewById<View>(R.id.modeAnalog).visibility = show
    findViewById<View>(R.id.btnClean).isSelected = cleanView
    findViewById<View>(R.id.btnAudio).visibility = if (photo) View.GONE else View.VISIBLE
    selfie.chrome()
    findViewById<View>(R.id.capturePaper).apply {
        val paper = if (tools) R.drawable.paper_light else 0
        if (tag != paper) {
            setBackgroundResource(paper)
            tag = paper
        }
    }
    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        .isAppearanceLightNavigationBars = tools
    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
    for (id in intArrayOf(R.id.modeFoto, R.id.modeVideo)) {
        findViewById<TextView>(id).apply {
            isSelected = (id == R.id.modeFoto) == photo
            setTypeface(android.graphics.Typeface.DEFAULT, if (isSelected) 1 else 0)
        }
    }
    findViewById<View>(R.id.btnGuides).isSelected = cameraSettings == CameraSettings.GUIDES
    findViewById<TextView>(R.id.btnAspect).apply {
        isSelected = cameraSettings == CameraSettings.ASPECT
        displayText = if (photo) {
            if (stillFormat() == FMT_RAW) "RAW" else photoAspect.label
        } else activeVideoAspect().label
        displayDescription = "Proporção: $text"
    }
    findViewById<View>(R.id.btnLight).isSelected = cameraSettings == CameraSettings.EXPOSURE
    findViewById<View>(R.id.btnAudio).isSelected = cameraSettings == CameraSettings.AUDIO
    findViewById<View>(R.id.btnFocus).isSelected = cameraSettings == CameraSettings.FOCUS
    for (id in intArrayOf(R.id.histogram, R.id.zebra, R.id.peaking, R.id.audioOverlay, R.id.tvLive, R.id.focusRing, R.id.nouveauOverlay)) {
        findViewById<View>(id).alpha = if (cleanView) 0f else 1f
    }
    if (tools && sheetOpen && findViewById<View>(R.id.secFerr).visibility == View.VISIBLE) refreshCaptureTools()
    if (!tools) showCameraOptions(false)
    refreshFilmPanel()
    syncViewfinderBack()
    updateShutterIcon()
    updateCaptureReadout()
}

internal fun MainActivity.updateCaptureReadout() {
    val info = findViewById<TextView>(R.id.videoReadout) ?: return
    info.displayText = if (isPhotoMode() || !isVideoSizeReady || !isSpFpsReady) "" else {
        val size = videoOutputSize()
        val name = if (activeVideoAspect() == PhotoAspect.WIDE) resLabel(size).substringBefore(" (") else "${size.height}p"
        "$name ▾\n${effRecFps()} fps"
    }
    findViewById<TextView>(R.id.timerReadout).displayText = if (timerSecs > 0) "${timerSecs} s" else ""
}

internal fun MainActivity.arrangeCapture(showFilm: Boolean) {
    val tools = !recording && !cleanView
    val visible = if (tools && !showFilm) View.VISIBLE else View.GONE
    findViewById<View>(R.id.cameraShortcuts).visibility = visible
    findViewById<View>(R.id.previewReadouts).visibility =
        if (cameraSettings == null) visible else View.GONE
    findViewById<View>(R.id.analogIntensity).isEnabled = !lutBrowsing
    findViewById<View>(R.id.intensityRow).visibility = if(filmPanel?.templateCategory == true) View.GONE else if (lutBrowsing) View.INVISIBLE else View.VISIBLE
    val filters = findViewById<ImageButton>(R.id.modeAnalog)
    val icon = if (showFilm) R.drawable.ic_close_sheet else R.drawable.ic_ice_filters
    if (filters.tag != icon) {
        filters.setImageResource(icon)
        filters.tag = icon
    }
    filters.isSelected = filmPreviewActive()
    findViewById<TextView>(R.id.btnFilmOff).apply {
        visibility = if (tools && !sheetOpen && cameraSettings == null && filmPreviewActive()) View.VISIBLE else View.GONE
        displayText = if (filmPanel?.usingLut == true) "LUT  ×" else "Analógico  ×"
        displayDescription = "Desativar filtro e voltar à câmera normal"
    }
    filters.displayDescription = if (showFilm) "Desligar filtros" else "Filtros"
    findViewById<View>(R.id.bottomStack).visibility =
        if (sheetOpen && tools) View.INVISIBLE else View.VISIBLE
    fitCaptureArea()
}

internal fun MainActivity.fitCaptureArea() {
    val preview = findViewById<FrameLayout>(R.id.previewContainer) ?: return
    val params = preview.layoutParams as FrameLayout.LayoutParams
    // Use declared row heights even when toggling several panels within one layout pass.
    // The zoom and intensity controls overlay the picture and need no reserved space.
    val reserve = if (recording || cleanView) 0 else {
        val base = findViewById<View>(R.id.shutterRow).layoutParams.height +
            findViewById<View>(R.id.modeBar).layoutParams.height +
            findViewById<View>(R.id.capturePaper).paddingBottom
        if (findViewById<View>(R.id.analogPanel).visibility == View.VISIBLE) {
            val strip = findViewById<View>(R.id.analogScroll).layoutParams as LinearLayout.LayoutParams
            base + findViewById<View>(R.id.analogCats).layoutParams.height +
                strip.topMargin + strip.height + findViewById<View>(R.id.filmPaper).paddingBottom
        } else base + findViewById<View>(R.id.cameraShortcuts).layoutParams.height
    }
    val top = if (recording || cleanView) 0 else dpPx(60)
    val side = if (top == 0) 0 else dpPx(4)
    if (params.bottomMargin != reserve || params.topMargin != top || params.leftMargin != side) {
        params.topMargin = top
        params.leftMargin = side
        params.rightMargin = side
        params.bottomMargin = reserve
        preview.layoutParams = params
    }
}
