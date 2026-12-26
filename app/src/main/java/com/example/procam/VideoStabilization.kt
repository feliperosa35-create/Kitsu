package com.example.procam

import android.app.AlertDialog
import android.hardware.camera2.*
import android.os.Build
import android.os.SystemClock

import android.view.View
import android.widget.Button
import android.widget.TextView

/** Escolha por lente e por sessão. A câmera informa o resultado, a UI decide os pedidos. */
internal class VideoStabilization(private val a: MainActivity) {
    private var choice = StabChoice.OFF
        get() = if (a.postProfile.active) StabChoice.OFF else field
    private var caps = NativeCaps()
    private var loaded = false
    private var eisKey = false
    private var oisKey = false
    private var sessionEis = false
    private var sessionOis = false
    private var last = ""
    private lateinit var button: Button
    private lateinit var note: TextView

    private class Attempt(
        val owner: CameraCaptureSession, val rec: Boolean, val path: String,
        val modes: List<NativeMode>, val index: Int = 0, val previous: String = ""
    ) {
        val mode = modes[index]
        val evidence = StabilizationEvidence(mode)
        val next get() = index + 1 < modes.size
        val requested = modes.take(index + 1).joinToString(" → ") { it.label }
        @Volatile var result = "aguardando câmera"
        fun detail() = previous + "Pedido ${mode.label} · $result\n${evidence.counts()}\n"
        fun advance(list: List<NativeMode> = modes) = Attempt(owner, rec, path, list, index + 1, detail())
    }
    @Volatile private var attempt: Attempt? = null

    fun saveSession(out: android.os.Bundle) = out.putString("sessionStab", choice.name)

    fun setup(state: android.os.Bundle?) {
        choice = StabChoice.entries.firstOrNull { a.steadyEnabled && it.name == state?.getString("sessionStab") }
            ?: StabChoice.OFF
        button = a.findViewById(R.id.btnNativeStab)
        note = a.findViewById(R.id.tvNativeStab)
        button.setOnClickListener { select() }
    }

    fun lens(c: CameraCharacteristics, eisModes: IntArray, optical: Boolean) {
        attempt = null
        val keys = runCatching { c.availableCaptureRequestKeys }.getOrNull()
        eisKey = keys?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE) ?: eisModes.isNotEmpty()
        oisKey = keys?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE) ?: optical
        val keysAtOpen = runCatching { c.availableSessionKeys }.getOrNull()
        sessionEis = eisKey && keysAtOpen?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE) == true
        sessionOis = oisKey && keysAtOpen?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE) == true
        caps = NativeCaps(
            eisKey && CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON in eisModes,
            eisKey && Build.VERSION.SDK_INT >= 33 &&
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION in eisModes,
            oisKey && optical
        )
        loaded = true
        refresh()
    }

    fun automaticNatural() = a.steadyEnabled && loaded && caps.natural(choice) && a.steadyMode == 0

    internal fun save(value: StabChoice) {
        choice = value
    }

    /** Escolha manual do Steady tem prioridade sobre o EIS. */
    fun manualSteady(value: Int) {
        if (choice == StabChoice.FULL) save(StabChoice.AUTO)
        if (value != 0 && (choice == StabChoice.EIS || choice == StabChoice.VIEW)) {
            save(StabChoice.OFF)
            a.toast("EIS pausado para usar o Kitsu Steady")
        }
    }

    private fun select() {
        if (!a.steadyEnabled || !a.kitsuOpen()) return
        if (a.postProfile.active) return a.toast("Desligue o Perfil Pós para usar a estabilização.")
        if (a.calibration.running) return a.toast("Aguarde o fim da calibração.")
        if (!loaded || a.recording || a.settingsLocked || a.isPhotoMode()) return
        val options = StabChoice.entries.filter { caps.supports(it) }
        val names = options.map {
            when (it) {
                StabChoice.AUTO -> "Automático · EIS ou OIS"
                StabChoice.FULL -> "Auto + Natural se não houver suporte nativo"
                StabChoice.VIEW -> "EIS com visor · controle do sistema"
                StabChoice.OFF -> "Desligar estabilização nativa"
                else -> it.label
            }
        }
        val dialogBuilder = AlertDialog.Builder(a).setUiTitle("Estabilização de vídeo")
            .setUiSingleChoiceItems(names.toTypedArray(), options.indexOf(choice)) { dialog, index ->
                dialog.dismiss()
                if (!a.steadyEnabled || a.recording || a.settingsLocked || a.isPhotoMode()) return@setUiSingleChoiceItems
                val next = options[index]
                if (!caps.supports(next)) return@setUiSingleChoiceItems
                save(next)
                // Os testes de um modo nativo isolam a câmera do estabilizador por software.
                if (next != StabChoice.OFF && a.steadyMode != 0) {
                    a.steadyMode = 0
                }
                attempt = null
                a.refreshFilmUi()
                a.reconfigureCapture(true)
            }
            .setUiNegativeButton("Cancelar", null)
        dialogBuilder.show()
    }

    private fun path() = when {
        a.kLogReady && a.klog.rawSelected -> "RAW"
        a.film.encoderAttached -> "GPU"
        else -> "direto"
    }

    private fun plan(rec: Boolean) = caps.plan(choice, !rec || a.film.encoderAttached,
        a.steadyActive(), a.kLogReady && a.klog.rawSelected)

    private fun supported() = listOfNotNull(
        "EIS".takeIf { caps.eis }, "EIS visor".takeIf { caps.view }, "OIS".takeIf { caps.ois }
    ).joinToString(" · ").ifEmpty { "sem modo nativo disponível" }

    private fun description(): String = buildString {
        append("Lente ").append(a.cameraId).append(" · ").append(supported())
        if (!caps.supports(choice)) append("\nSeleção indisponível nesta lente. Use Automático.")
        if (a.steadyActive()) append("\nSteady ").append(steadyLabels[a.effectiveSteady()]).append(" · EIS pausado")
        else if (a.kLogReady && a.klog.rawSelected) append("\nRAW · EIS pausado")
        val trial = attempt
        if (trial != null && trial.owner === a.session && !trial.rec)
            append("\nVisor · pedido ").append(trial.requested).append("\n").append(trial.result)
        if (last.isNotEmpty()) append("\nÚltimo REC · ").append(last)
    }

    fun refresh() {
        if (!::button.isInitialized) return
        val photo = a.isPhotoMode()
        button.visibility = if (photo) View.GONE else View.VISIBLE
        note.visibility = button.visibility
        button.isEnabled = loaded && !a.recording
        if (photo) return
        button.displayText = "Estabilização nativa · " + choice.label
        note.displayText = if (loaded) description() else "Consultando a câmera…"
    }

    /** Somente chaves anunciadas como parâmetros de sessão. Sem Surface neste pedido. */
    class Hint(private val eis: Int?, private val ois: Int?) {
        fun build(camera: CameraDevice): CaptureRequest {
            val b = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            eis?.let { b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, it) }
            ois?.let { b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, it) }
            return b.build()
        }
    }

    fun hint(rec: Boolean): Hint? {
        if (!a.steadyEnabled || !loaded || a.isPhotoMode() || (!sessionEis && !sessionOis)) return null
        val m = plan(rec).first()
        if (m == NativeMode.OFF) return null
        return Hint(m.eis.takeIf { sessionEis }, m.ois.takeIf { sessionOis })
    }

    fun begin(s: CameraCaptureSession, rec: Boolean) {
        attempt = if (!a.steadyEnabled || a.isPhotoMode()) null else
            Attempt(s, rec, if (rec) path() else "visor", plan(rec))
        refresh()
    }

    fun clear() { attempt = null }

    fun apply(b: CaptureRequest.Builder, still: Boolean) {
        val photo = still || a.isPhotoMode()
        val trial = attempt?.takeIf { it.owner === a.session && it.rec == a.recording }
        val m = if (!a.steadyEnabled || (a.postProfile.active && !photo)) NativeMode.OFF else if (photo) {
            if (a.oisOk && a.swOis.isChecked) NativeMode.OIS else NativeMode.OFF
        } else trial?.mode ?: plan(a.recording).first()
        if (eisKey) b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, m.eis)
        // PREVIEW_STABILIZATION deixa o subsistema escolher a atuação física da lente.
        if (oisKey && m != NativeMode.VIEW) b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, m.ois)
    }

    // Executa no handler da câmera. Nunca lê ou altera campos de View nesta thread.
    fun observe(s: CameraCaptureSession, req: CaptureRequest, result: TotalCaptureResult) {
        val t = attempt ?: return
        if (s !== t.owner || t.rec != a.recording) return
        if (t.rec && !a.shutterRecording) return
        val eis: Int?
        val ois: Int?
        try {
            if (eisKey && req.get(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE) != t.mode.eis) return
            if (oisKey && t.mode != NativeMode.VIEW &&
                req.get(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE) != t.mode.ois) return
            eis = result.get(CaptureResult.CONTROL_VIDEO_STABILIZATION_MODE)
            ois = result.get(CaptureResult.LENS_OPTICAL_STABILIZATION_MODE)
        } catch (_: RuntimeException) {
            t.result = "metadados indisponíveis"
            return
        }
        val event = t.evidence.observe(SystemClock.elapsedRealtime(), eis, ois, t.rec && t.next)
        if (event == StabilizationEvidence.Event.WAIT) return
        t.result = t.evidence.report(eis, ois)
        a.ui.post {
            if (attempt !== t || a.session !== s || t.rec != a.recording || a.pendingClipStop != null) return@post

            if (event == StabilizationEvidence.Event.RETRY && t.next) {
                attempt = t.advance()
                a.updateRepeating()
            }
            refresh()
        }
    }

    /** Recuo limitado se o pedido de repetição for recusado de imediato. */
    fun rejected(s: CameraCaptureSession): Boolean {
        val t = attempt ?: return false
        if (t.owner !== s || a.session !== s || t.mode == NativeMode.OFF || a.pendingClipStop != null) return false
        val alternatives = if (t.next) t.modes else t.modes + NativeMode.OFF
        t.result = "pedido recusado"
        attempt = t.advance(alternatives)

        return true
    }

    fun live(): String {
        val t = attempt?.takeIf { it.rec } ?: return "Estabilização · aguardando"
        return "Pedido ${t.requested} · ${t.path}\n${t.result}"
    }

    fun finish(): String {
        val t = attempt?.takeIf { it.rec } ?: return ""
        last = "lente ${a.cameraId} · ${t.path}\nPedido ${t.requested} · ${t.result}" +
            if (a.steadyActive()) "\nSteady ${steadyLabels[a.effectiveSteady()]}" else ""
        return "\nEstabilização · $last"
    }
}
