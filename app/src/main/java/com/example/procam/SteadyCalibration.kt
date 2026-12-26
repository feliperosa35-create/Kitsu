package com.example.procam

import android.app.AlertDialog
import android.content.Context
import android.os.SystemClock
import java.nio.ByteBuffer
import java.util.Locale

/** A UI conduz o assistente. Cada coleta pertence a uma única sessão e recebe
 * somente miniaturas válidas na thread GL. A interface nunca espera por quadros. */
internal class SteadyCalibration(private val a: MainActivity) {
    private val prefs by lazy { a.getSharedPreferences("steady", Context.MODE_PRIVATE) }
    @Volatile private var current: Run? = null
    val running get() = current != null
    private val timeout = Runnable { finish(null, "Calibração sem quadros suficientes. Tente novamente.") }

    fun rhoOrNull(): Float? = prefs.getFloat("rs_measured", 0f)
        .takeIf { it in 0.15f..1.35f && prefs.getString("rs_lens", null) == a.lensKey }

    private fun allowed(): Boolean {
        val why = when {
            running || a.recording || a.settingsLocked -> "Aguarde o fim da gravação ou da calibração."
            a.postProfile.active -> "Desligue o Perfil Pós antes de calibrar."
            a.isPhotoMode() || !a.videoCropAllowed() || a.klog.rawSelected ->
                "Calibre em vídeo SDR, sem K-Log RAW."
            !NativeCore.available -> "Calibração indisponível. Biblioteca nativa ausente."
            a.session == null || !a.steadyResumed -> "Aguarde o visor da câmera."
            else -> return true
        }
        a.toast(why)
        return false
    }

    fun startWizard() {
        if (!a.steadyEnabled) return
        if (!allowed()) return
        AlertDialog.Builder(a)
            .setUiTitle("Calibrar gelatina")
            .setUiMessage("Enquadre uma borda vertical nítida, como um batente de porta, com boa luz e alguma textura ao redor.\n\n" +
                "Depois da contagem de 3 segundos, deslize o celular para a esquerda e volte suavemente. " +
                "Mantenha a borda visível, sem girar o pulso. Continue o movimento durante as quatro verificações.")
            .setUiPositiveButton("Começar") { _, _ -> if (allowed()) begin(false) }
            .setUiNegativeButton("Cancelar", null).show()
    }

    fun levelWizard() {
        if (!a.steadyEnabled) return
        if (!allowed()) return
        if (!a.film.steady.full || !a.film.steady.hasAccelerometer())
            return a.toast("Horizonte indisponível nesta câmera.")
        AlertDialog.Builder(a)
            .setUiTitle("Calibrar horizonte")
            .setUiMessage("Deixe o celular em pé, nivelado e imóvel por um segundo. Apoie a base em uma superfície nivelada.")
            .setUiPositiveButton("Começar") { _, _ -> if (allowed()) begin(true) }
            .setUiNegativeButton("Cancelar", null).show()
    }

    private fun begin(level: Boolean) {
        val trial = Run(prefs.getFloat("dead", 1f))
        current = trial
        a.closeCameraSettings()
        a.closeProPanel()
        a.refreshFilmUi()
        a.reconfigureCapture(true)
        a.ui.postDelayed(timeout, if (level) 5000L else 14000L)
        if (level) {
            a.toast("Mantenha o aparelho nivelado…")
            a.film.steady.measureLevel()
            a.ui.postDelayed({
                if (current !== trial) return@postDelayed
                val angle = a.film.steady.measuredLevel()
                if (angle != null) prefs.edit().putFloat("horizon_off", angle).apply()
                finish(trial, if (angle == null) "Mantenha o aparelho em pé e imóvel. Tente novamente."
                    else "Referência do horizonte salva.")
            }, 1000L)
            return
        }
        fun countdown(left: Int) {
            if (current !== trial) return
            if (left == 0) {
                a.toast("Deslize para os lados e volte…")
                trial.started = SystemClock.elapsedRealtime()
                a.film.steady.calibrator = trial
            } else {
                a.toast("Calibração em $left…")
                a.ui.postDelayed({ countdown(left - 1) }, 1000L)
            }
        }
        countdown(3)
    }

    fun cancel(restart: Boolean) {
        if (!running) return
        synchronized(this) { current = null }
        a.ui.removeCallbacks(timeout)
        a.film.steady.calibrator = null
        a.film.steady.stopLevel()
        a.applySteadyTune()
        if (restart && a.steadyResumed) {
            a.refreshFilmUi()
            a.reconfigureCapture(true)
        }
    }

    private fun finish(trial: Run?, message: String) {
        if (!running || (trial != null && current !== trial)) return
        cancel(true)
        a.toast(message)
    }

    inner class Run(private val dead: Float) {
        private val samples = RollingSamples()
        private var previous = ByteArray(45 * 80)
        private var next = ByteArray(45 * 80)
        private var havePrevious = false
        private val pose = FloatArray(4)
        var started = 0L
        private var lastNs = 0L
        private var done = false
        private var rho = 0f
        private var combo = -1
        private var phaseStart = 0L
        private var sum = 0.0
        private var n = 0
        private val scores = DoubleArray(4)
        private fun sign(i: Int) = if (i % 2 == 0) 1f else -1f

        private fun fail(message: String) {
            done = true
            a.ui.post { finish(this, message) }
        }

        fun onFrame(rgba: ByteBuffer, dt: Float, time: Long) {
            if (done || current !== this || combo >= 0) return
            if (SystemClock.elapsedRealtime() - started >= 4000L) {
                finishCollect()
                return
            }
            for (j in next.indices) {
                val i = ((j / 45) * 180 + (j % 45) * 2) * 4
                next[j] = ((54 * (rgba.get(i).toInt() and 255) +
                    183 * (rgba.get(i + 1).toInt() and 255) +
                    19 * (rgba.get(i + 2).toInt() and 255)) shr 8).toByte()
            }
            if (havePrevious && time > lastNs && dt in 0.02f..0.05f &&
                NativeCore.tryMotion { NativeCore.motionEstimate(previous, next, 45, 80, pose) }) {
                samples.add(dt, RollingSamples.tilt(next), pose[0], pose[1], pose[3])
            }
            val swap = previous
            previous = next
            next = swap
            lastNs = time
            havePrevious = true
            if (samples.count >= RollingSamples.TARGET) finishCollect()
        }

        private fun finishCollect() {
            if (samples.count < 20)
                return fail("Só ${samples.count} amostras válidas. Repita com mais luz e uma borda nítida.")
            rho = samples.rho() ?: return fail("Leitura fora da faixa. Repita a medição.")
            if (!a.film.steady.tuneSupported) {
                persist(0, false)
                return
            }
            startCombo(0)
        }

        private fun startCombo(i: Int) {
            synchronized(this@SteadyCalibration) {
                if (current !== this) return
                val ok = try { NativeCore.steadyTune(rho, i / 2, sign(i), dead) }
                    catch (_: UnsatisfiedLinkError) { false }
                if (!ok) return fail("A biblioteca recusou o ajuste. Configuração anterior mantida.")
                combo = i
            }
            phaseStart = 0L
            sum = 0.0
            n = 0
            a.ui.post {
                if (current === this) a.toast("Verificação ${i + 1}/4 · continue o movimento")
            }
        }

        /** Uma amostra por quadro processado, sem sleep, sem consultar os buffers pela UI. */
        fun onStep(time: Long, residual: Float) {
            if (current !== this || done || combo < 0 || !residual.isFinite()) return
            if (phaseStart == 0L) phaseStart = time
            sum += residual
            n++
            if (time - phaseStart < 1_200_000_000L) return
            if (n < 2) return fail("Faltaram quadros para comparar os ajustes.")
            scores[combo] = sum / n
            if (combo < 3) startCombo(combo + 1)
            else {
                val best = scores.indices.minByOrNull { scores[it] }!!
                if (scores.all { it == scores[best] })
                    return fail("As quatro medições empataram. Repita mantendo o movimento.")
                persist(best, true)
            }
        }

        private fun persist(index: Int, applied: Boolean) {
            done = true
            a.ui.post {
                if (current !== this) return@post
                val axis = index / 2
                val direction = sign(index)
                prefs.edit().putFloat("rs", rho).putInt("rs_axis", axis)
                    .putFloat("rs_sign", direction).putFloat("rs_measured", rho)
                    .putString("rs_lens", a.lensKey).apply()
                val text = "%.1f ms · ρ %.2f · eixo %s · sentido %s".format(Locale.getDefault(),
                    samples.readoutSeconds() * 1000f, rho, if (axis == 0) "x" else "y",
                    if (direction < 0) "−" else "+")
                finish(this, if (applied) text else "Medição salva. Biblioteca v4 necessária para aplicar.")
            }
        }
    }
}
