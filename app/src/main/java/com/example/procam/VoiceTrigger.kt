package com.example.procam

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.text.Normalizer

/**
 * Escuta o microfone e chama [onWord] quando ouve "foto" (ou "gravar", "vídeo"...).
 * Usa o reconhecedor de voz do Android, em ciclos: cada frase termina, o reconhecedor reinicia.
 * Só escuta quando [canListen] é verdadeiro (nunca durante a gravação, porque o microfone fica ocupado).
 */
class VoiceTrigger(private val act: Activity, private val canListen: () -> Boolean, private val onWord: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var running = false
    private var lastHit = 0L
    private val portugueseWords = Regex("\\b(fotos?|fotografar|foto|gravar|grava|filmar|video)\\b")

    private val englishWords = Regex("\\b(photos?|picture|record|video|shoot)\\b")
    private val restart = Runnable { if (running) listen() }

    fun start() {
        if (running) return
        if (!SpeechRecognizer.isRecognitionAvailable(act)) {
            act.runOnUiThread { localizedToast(act, "Este aparelho não tem reconhecimento de voz", android.widget.Toast.LENGTH_LONG).show() }
            return
        }
        if (act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        running = true
        listen()
    }

    fun stop() {
        running = false
        main.removeCallbacks(restart)
        rec?.let { try { it.cancel(); it.destroy() } catch (_: Exception) {} }
        rec = null
    }

    private fun later(ms: Long) {
        main.removeCallbacks(restart)
        main.postDelayed(restart, ms)
    }

    private fun listen() {
        if (!canListen()) { later(1200); return }   // gravando, tirando foto ou em contagem: tenta de novo daqui a pouco
        val r = rec ?: SpeechRecognizer.createSpeechRecognizer(act).also { it.setRecognitionListener(listener); rec = it }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (UiLanguage.english) "en-US" else "pt-BR")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        try { r.startListening(i) } catch (_: Exception) { later(1500) }
    }

    private fun clean(s: String) =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun check(b: Bundle?): Boolean {
        val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false
        return list.any { (if (UiLanguage.english) englishWords else portugueseWords).containsMatchIn(clean(it)) }
    }

    private fun hit(b: Bundle?) {
        if (!check(b)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastHit < 3000) return   // a mesma frase chega como parcial e como final: dispara uma vez só
        lastHit = now
        onWord()
        try { rec?.cancel() } catch (_: Exception) {}
        later(2500)
    }

    private val listener = object : RecognitionListener {
        override fun onPartialResults(b: Bundle?) = hit(b)
        override fun onResults(b: Bundle?) { hit(b); later(300) }
        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> running = false
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                    try { rec?.destroy() } catch (_: Exception) {}
                    rec = null
                    later(1500)
                }
                else -> later(400)   // nenhuma fala / tempo esgotado: o normal, só reinicia
            }
        }
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(t: Int, b: Bundle?) {}
    }
}
