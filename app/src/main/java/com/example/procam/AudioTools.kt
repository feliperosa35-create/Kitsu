package com.example.procam

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Configuração de áudio compartilhada pelos dois gravadores (MediaRecorder padrão e gravação avançada) e
 * ferramentas que trabalham sobre o PCM: ganho, corte de graves, limitador, medidor e monitoramento.
 * Ganho, corte de graves, limitador e monitoramento só existem onde o app recebe o PCM (gravação avançada e medidor).
 */
object AudioTools {
    @Volatile var source = MediaRecorder.AudioSource.CAMCORDER
    @Volatile var sampleRate = 48000
    @Volatile var channels = 1
    @Volatile var bitrate = 192_000
    @Volatile var preferredDevice: AudioDeviceInfo? = null
    @Volatile var gainDb = 0f
    @Volatile var lowCutHz = 0       // 0 = desligado
    @Volatile var limiter = false
    @Volatile var monitor = false
    @Volatile var headphones = false
    @Volatile var peakDb = -90f      // último pico medido, em dBFS

    // tipos de AudioDeviceInfo (valores numéricos fixos da API)
    private val HEADSET_TYPES = setOf(3, 4, 8, 22, 26)        // fone com fio, fone, A2DP, USB, BLE
    private val INPUT_TYPES = setOf(15, 3, 11, 22, 7, 26)     // mic do aparelho, fone c/ mic, USB, USB headset, BT SCO, BLE

    fun refreshHeadphones(ctx: Context) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        headphones = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADSET_TYPES }
    }

    fun inputDevices(ctx: Context): List<AudioDeviceInfo> {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type in INPUT_TYPES }
    }

    fun deviceLabel(d: AudioDeviceInfo): String {
        val t = when (d.type) {
            15 -> "Microfone do aparelho"; 3 -> "Fone com microfone"; 11 -> "Entrada USB"
            22 -> "Fone USB"; 7 -> "Bluetooth (SCO)"; 26 -> "Bluetooth LE"; else -> "Entrada"
        }
        val name = d.productName?.toString().orEmpty()
        val addr = d.address
        return when {
            d.type == 15 && addr.isNotBlank() -> "$t ($addr)"
            name.isNotBlank() -> "$t: $name"
            else -> t
        }
    }

    /** Ganho + corte de graves (Butterworth 2ª ordem) + limitador macio em -1 dBFS, sobre PCM 16 bits little-endian. Atualiza [peakDb]. */
    class Chain(private val rate: Int, private val ch: Int) {
        private var cut = -1
        private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
        private val x1 = FloatArray(2); private val x2 = FloatArray(2)
        private val y1 = FloatArray(2); private val y2 = FloatArray(2)

        private fun design(fc: Int) {
            x1.fill(0f); x2.fill(0f); y1.fill(0f); y2.fill(0f)
            if (fc <= 0) return
            val w0 = 2.0 * PI * fc / rate
            val alpha = sin(w0) / (2.0 * 0.70710678)
            val c = cos(w0)
            val a0 = 1.0 + alpha
            b0 = (((1.0 + c) / 2.0) / a0).toFloat()
            b1 = (-(1.0 + c) / a0).toFloat()
            b2 = b0
            a1 = ((-2.0 * c) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }

        fun process(buf: ByteArray, n: Int) {
            val fc = lowCutHz
            if (fc != cut) { cut = fc; design(fc) }
            val gain = 10f.pow(gainDb / 20f)
            val lim = limiter
            val thr = 29204f // -1 dBFS
            var peak = 0
            val samples = n / 2
            for (k in 0 until samples) {
                val o = k * 2
                var x = ((buf[o + 1].toInt() shl 8) or (buf[o].toInt() and 0xFF)).toShort().toFloat()
                val c = if (ch == 2) (k and 1) else 0
                if (fc > 0) {
                    val y = b0 * x + b1 * x1[c] + b2 * x2[c] - a1 * y1[c] - a2 * y2[c]
                    x2[c] = x1[c]; x1[c] = x; y2[c] = y1[c]; y1[c] = y
                    x = y
                }
                x *= gain
                if (lim) {
                    val ax = abs(x)
                    if (ax > thr) x = (if (x < 0f) -1f else 1f) * (thr + (32767f - thr) * tanh((ax - thr) / (32767f - thr)))
                }
                val s = x.toInt().coerceIn(-32768, 32767)
                val a = abs(s)
                if (a > peak) peak = a
                buf[o] = (s and 0xFF).toByte()
                buf[o + 1] = ((s shr 8) and 0xFF).toByte()
            }
            peakDb = if (peak <= 0) -90f else 20f * log10(peak / 32768f)
        }
    }

    /** Reproduz o PCM no fone (só com fone conectado, para não gerar microfonia). */
    class Monitor(private val rate: Int, private val ch: Int) {
        private var track: AudioTrack? = null

        fun write(buf: ByteArray, n: Int) {
            if (!monitor || !headphones) { release(); return }
            if (track == null) {
                val t = try { create() } catch (_: Throwable) { null }
                if (t == null) return
                track = t
            }
            try { track?.write(buf, 0, n) } catch (_: Throwable) {}
        }

        private fun create(): AudioTrack {
            val mask = if (ch == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(mask).build())
                .setBufferSizeInBytes(max(min, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            t.play()
            return t
        }

        fun release() {
            try { track?.stop(); track?.release() } catch (_: Throwable) {}
            track = null
        }
    }

    /** Medidor fora da gravação: abre o microfone só para medir (e monitorar). Deve ser parado antes de gravar. */
    class Meter {
        @Volatile private var running = false
        private var thread: Thread? = null

        fun start() {
            if (running) return
            running = true
            thread = Thread({ loop() }, "audio-meter").also { it.start() }
        }

        fun stop() {
            running = false
            try { thread?.join(600) } catch (_: Exception) {}
            thread = null
        }

        private fun loop() {
            val rate = sampleRate
            val ch = channels.coerceIn(1, 2)
            val mask = if (ch == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val min = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) { running = false; return }
            var rec: AudioRecord? = null
            val mon = Monitor(rate, ch)
            try {
                val r = AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(mask).build())
                    .setBufferSizeInBytes(max(min * 2, 4096))
                    .build()
                rec = r
                preferredDevice?.let { r.preferredDevice = it }
                if (r.state != AudioRecord.STATE_INITIALIZED) return
                r.startRecording()
                val chain = Chain(rate, ch)
                val buf = ByteArray(2048 * ch)
                while (running) {
                    val n = r.read(buf, 0, buf.size)
                    if (n < 0) break
                    if (n == 0) continue
                    chain.process(buf, n)
                    mon.write(buf, n)
                }
            } catch (_: Throwable) {
            } finally {
                try { rec?.stop() } catch (_: Throwable) {}
                try { rec?.release() } catch (_: Throwable) {}
                mon.release()
                peakDb = -90f
                running = false
            }
        }
    }
}
