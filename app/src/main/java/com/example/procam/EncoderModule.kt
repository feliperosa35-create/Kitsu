package com.example.procam

import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

// ============================================================================================
// 1) Detecção dos encoders (o que o encoder ANUNCIA; o que foi testado de fato vem de EncoderFactory)
// ============================================================================================
data class EncInfo(
    val name: String, val mime: String,
    val hardware: Boolean, val softwareOnly: Boolean, val vendor: Boolean,
    val widths: String, val heights: String, val fps: String,
    val bitrateMinBps: Int, val bitrateMaxBps: Int,
    val modes: List<Int>, val profiles: List<Int>, val profileNames: List<String>,
    val surfaceInput: Boolean, val tenBit: Boolean, val hdrProfiles: Boolean,
    val qualityRange: String, val complexityRange: String, val intraRefresh: Boolean
)

object EncoderScanner {
    const val AVC = "video/avc"
    const val HEVC = "video/hevc"
    const val AV1 = "video/av01"
    const val VP9 = "video/x-vnd.on2.vp9"   // codec do Google; no Android só entra em WebM
    const val APV = "video/apv"             // codec profissional do Android 16+ (a alternativa ao ProRes)

    fun modeName(m: Int) = when (m) {
        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR -> "CBR"
        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR -> "VBR"
        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ -> "CQ"
        else -> "?"
    }

    fun profileName(mime: String, p: Int): String = when (mime) {
        AVC -> when (p) {
            MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline -> "Baseline"
            MediaCodecInfo.CodecProfileLevel.AVCProfileMain -> "Main"
            MediaCodecInfo.CodecProfileLevel.AVCProfileExtended -> "Extended"
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh -> "High"
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10 -> "High10"
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh422 -> "High422"
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh444 -> "High444"
            else -> "0x%x".format(p)
        }
        HEVC -> when (p) {
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain -> "Main"
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 -> "Main10"
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMainStill -> "MainStill"
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 -> "Main10 HDR10"
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus -> "Main10 HDR10+"
            else -> "0x%x".format(p)
        }
        AV1 -> when (p) {
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain8 -> "Main8"
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10 -> "Main10"
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 -> "Main10 HDR10"
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus -> "Main10 HDR10+"
            else -> "0x%x".format(p)
        }
        VP9 -> when (p) {
            MediaCodecInfo.CodecProfileLevel.VP9Profile0 -> "Profile0"
            MediaCodecInfo.CodecProfileLevel.VP9Profile1 -> "Profile1"
            MediaCodecInfo.CodecProfileLevel.VP9Profile2 -> "Profile2"
            MediaCodecInfo.CodecProfileLevel.VP9Profile3 -> "Profile3"
            else -> "0x%x".format(p)
        }
        else -> "0x%x".format(p)
    }

    fun isTenBit(mime: String, p: Int): Boolean = when (mime) {
        AVC -> p == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10 || p == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh422 ||
            p == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh444
        HEVC -> p == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 || p == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
            p == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
        AV1 -> p != MediaCodecInfo.CodecProfileLevel.AV1ProfileMain8
        VP9 -> p == MediaCodecInfo.CodecProfileLevel.VP9Profile2 || p == MediaCodecInfo.CodecProfileLevel.VP9Profile3
        else -> false
    }

    fun isHdr(mime: String, p: Int): Boolean = profileName(mime, p).contains("HDR")

    fun scan(): List<EncInfo> {
        val res = ArrayList<EncInfo>()
        val infos = try { MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos } catch (e: Exception) { return res }
        for (ci in infos) {
            if (!ci.isEncoder) continue
            for (t in ci.supportedTypes) {
                val mime = t.lowercase()
                if (mime != AVC && mime != HEVC && mime != AV1 && mime != VP9 && mime != APV) continue
                try { res.add(describe(ci, t, mime)) } catch (_: Exception) {}
            }
        }
        return res
    }

    private fun describe(ci: MediaCodecInfo, type: String, mime: String): EncInfo {
        val caps = ci.getCapabilitiesForType(type)
        val vc = caps.videoCapabilities
        val ec = caps.encoderCapabilities
        val modes = listOf(
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ
        ).filter { ec.isBitrateModeSupported(it) }
        val profs = caps.profileLevels.map { it.profile }.distinct()
        return EncInfo(
            name = ci.name, mime = mime,
            hardware = ci.isHardwareAccelerated, softwareOnly = ci.isSoftwareOnly, vendor = ci.isVendor,
            widths = "${vc.supportedWidths.lower}–${vc.supportedWidths.upper}",
            heights = "${vc.supportedHeights.lower}–${vc.supportedHeights.upper}",
            fps = "${vc.supportedFrameRates.lower}–${vc.supportedFrameRates.upper}",
            bitrateMinBps = vc.bitrateRange.lower, bitrateMaxBps = vc.bitrateRange.upper,
            modes = modes, profiles = profs, profileNames = profs.map { profileName(mime, it) },
            surfaceInput = caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface),
            tenBit = profs.any { isTenBit(mime, it) }, hdrProfiles = profs.any { isHdr(mime, it) },
            qualityRange = ec.qualityRange.let { "${it.lower}–${it.upper}" },
            complexityRange = ec.complexityRange.let { "${it.lower}–${it.upper}" },
            intraRefresh = caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_IntraRefresh)
        )
    }

    fun describeText(e: EncInfo): String {
        val kind = (if (e.hardware) "HARDWARE" else "SOFTWARE") + (if (e.vendor) " (vendor)" else "")
        return "• ${e.name}  [${e.mime}]  $kind\n" +
            "    resolução: ${e.widths} x ${e.heights} | fps: ${e.fps} | bitrate: ${e.bitrateMinBps / 1_000_000}–${e.bitrateMaxBps / 1_000_000} Mbps\n" +
            "    modos de bitrate anunciados: ${e.modes.joinToString { modeName(it) }.ifEmpty { "nenhum" }}\n" +
            "    perfis anunciados: ${e.profileNames.joinToString().ifEmpty { "nenhum" }}\n" +
            "    entrada por Surface: ${e.surfaceInput} | 10-bit anunciado: ${e.tenBit} | perfis HDR anunciados: ${e.hdrProfiles}\n" +
            "    faixa de qualidade (CQ): ${e.qualityRange} | complexidade: ${e.complexityRange} | intra-refresh: ${e.intraRefresh}\n" +
            "    B-frames: o Android não tem flag padrão de anúncio; só o teste mostra se o encoder aceita/ignora\n"
    }
}

// ============================================================================================
// 2) Configuração e criação do encoder (com fallback automático)
// ============================================================================================
data class EncConfig(
    val mime: String, val encoderName: String?,
    val width: Int, val height: Int, val fps: Int, val bitrate: Int,
    val bitrateMode: Int, val quality: Int,
    val iFrameSec: Float, val bFrames: Int, val profile: Int?,
    val lowLatency: Boolean, val fullRange: Boolean, val bt709: Boolean,
    val audio: Boolean, val audioUnprocessed: Boolean, val orientationHint: Int,
    val hdr: Int = 0 // 0 = SDR, 1 = HLG10, 2 = HDR10
)

class EncoderResult(val codec: MediaCodec, val name: String, val notes: List<String>, val accepted: String)

object EncoderFactory {
    fun pick(mime: String, preferred: String?): String? {
        if (preferred != null) return preferred
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }
        return (infos.firstOrNull { it.isHardwareAccelerated && !it.isSoftwareOnly } ?: infos.firstOrNull())?.name
    }

    private fun buildFormat(cfg: EncConfig, info: MediaCodecInfo, optional: Boolean, profile: Boolean, mode: Boolean): MediaFormat {
        val f = MediaFormat.createVideoFormat(cfg.mime, cfg.width, cfg.height)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, cfg.bitrate)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, cfg.fps)
        if (cfg.iFrameSec >= 1f || cfg.iFrameSec == 0f) f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, cfg.iFrameSec.toInt())
        else f.setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, cfg.iFrameSec)
        f.setInteger(MediaFormat.KEY_PRIORITY, 0) // tempo real
        f.setInteger(MediaFormat.KEY_COLOR_STANDARD,
            if (cfg.bt709) MediaFormat.COLOR_STANDARD_BT709 else MediaFormat.COLOR_STANDARD_BT601_NTSC)
        f.setInteger(MediaFormat.KEY_COLOR_RANGE, if (cfg.fullRange) MediaFormat.COLOR_RANGE_FULL else MediaFormat.COLOR_RANGE_LIMITED)
        f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO) // 8-bit SDR: nunca marcamos HDR
        if (cfg.hdr != 0) {
            // 10 bits: BT.2020, faixa limitada e a função de transferência correspondente
            f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
            f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER,
                if (cfg.hdr == 1) MediaFormat.COLOR_TRANSFER_HLG else MediaFormat.COLOR_TRANSFER_ST2084)
            if (cfg.hdr == 2) f.setByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO, hdrStaticInfo())
        }
        if (mode) {
            f.setInteger(MediaFormat.KEY_BITRATE_MODE, cfg.bitrateMode)
            if (cfg.bitrateMode == MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ) f.setInteger(MediaFormat.KEY_QUALITY, cfg.quality)
        }
        if (profile && cfg.profile != null) {
            f.setInteger(MediaFormat.KEY_PROFILE, cfg.profile)
            val lvl = info.getCapabilitiesForType(cfg.mime).profileLevels.filter { it.profile == cfg.profile }.maxOfOrNull { it.level }
            if (lvl != null) f.setInteger(MediaFormat.KEY_LEVEL, lvl)
        }
        if (optional) {
            if (cfg.bFrames > 0) f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, cfg.bFrames)
            if (cfg.lowLatency && Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LATENCY, 1)
        }
        return f
    }

    // Metadados estáticos do HDR10 (CTA-861.3) com valores genéricos: a câmera não fornece os reais.
    private fun hdrStaticInfo(): ByteBuffer {
        val b = ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0)
        fun p(x: Double) = (x / 0.00002).toInt().toShort()
        b.putShort(p(0.708)); b.putShort(p(0.292))   // vermelho BT.2020
        b.putShort(p(0.170)); b.putShort(p(0.797))   // verde
        b.putShort(p(0.131)); b.putShort(p(0.046))   // azul
        b.putShort(p(0.3127)); b.putShort(p(0.3290)) // branco D65
        b.putShort(1000.toShort()); b.putShort(50.toShort())   // luminância máx (cd/m²) e mín (0,0001 cd/m²)
        b.putShort(1000.toShort()); b.putShort(400.toShort())  // MaxCLL e MaxFALL
        b.flip()
        return b
    }

    /** fallback=false: só a configuração pedida (usado nos testes de capacidade). */
    fun create(cfg: EncConfig, fallback: Boolean = true): EncoderResult {
        val name = pick(cfg.mime, cfg.encoderName) ?: throw IllegalStateException("nenhum encoder para ${cfg.mime}")
        val notes = ArrayList<String>()
        data class Attempt(val optional: Boolean, val profile: Boolean, val mode: Boolean, val label: String)
        val all = listOf(
            Attempt(true, true, true, "configuração completa"),
            Attempt(false, true, true, "sem B-frames/latência"),
            Attempt(false, false, true, "sem perfil/nível"),
            Attempt(false, false, false, "sem modo de bitrate")
        )
        // em HDR nunca se remove o perfil de 10 bits: falhar é melhor que gravar SDR com marcação de HDR
        val attempts = when {
            cfg.hdr != 0 -> all.take(if (fallback) 2 else 1)
            fallback -> all
            else -> all.take(1)
        }
        var last: Exception? = null
        for ((i, a) in attempts.withIndex()) {
            var codec: MediaCodec? = null
            try {
                codec = MediaCodec.createByCodecName(name)
                codec.configure(buildFormat(cfg, codec.codecInfo, a.optional, a.profile, a.mode), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                if (i > 0) notes.add("Fallback aplicado: ${a.label}")
                return EncoderResult(codec, name, notes, codec.inputFormat.toString())
            } catch (e: Exception) {
                notes.add("Tentativa ${i + 1} (${a.label}) falhou: ${e.javaClass.simpleName}: ${e.message}")
                try { codec?.release() } catch (_: Exception) {}
                last = e
            }
        }
        throw IllegalStateException(notes.joinToString("; "), last)
    }

    private val KEYS = setOf("bitrate-mode", "bitrate", "i-frame-interval", "profile", "level", "max-bframes", "latency",
        "frame-rate", "color-standard", "color-range", "color-transfer", "quality")

    fun compact(fmt: String): String = fmt.trim('{', '}').split(", ")
        .filter { kv -> KEYS.contains(kv.substringBefore('=')) }.joinToString(" ")

    /** Teste real: configura, cria a Surface de entrada, inicia e para. Retorna texto com o formato aceito. */
    fun probe(cfg: EncConfig): String = try {
        val r = create(cfg, fallback = false)
        val s = r.codec.createInputSurface()
        r.codec.start()
        r.codec.stop(); r.codec.release(); s.release()
        "OK  → aceito: ${compact(r.accepted)}"
    } catch (e: Exception) {
        "FALHOU → ${e.message?.take(160)}"
    }
}

// ============================================================================================
// 3) Gravador avançado: câmera → Surface do encoder (MediaCodec) + áudio AAC → MediaMuxer (MP4)
// ============================================================================================
class AdvancedRecorder(private val cfg: EncConfig, private val out: FileDescriptor, private val realtimeTs: Boolean) {
    @Volatile private var declaredRange=0
    val reportsFullRange get()=declaredRange==MediaFormat.COLOR_RANGE_FULL
    val rangeText get()=when (declaredRange) {
        MediaFormat.COLOR_RANGE_LIMITED -> "Encoder declarou faixa limitada"
        MediaFormat.COLOR_RANGE_FULL -> "Atenção · encoder declarou faixa completa"
        else -> "Encoder sem indicação de faixa"
    }
    private var vEnc: MediaCodec? = null
    private var aEnc: MediaCodec? = null
    private var rec: AudioRecord? = null
    private var muxer: MediaMuxer? = null
    private val lock = Any()
    private var vTrack = -1
    private var aTrack = -1
    private var muxStarted = false
    private var audioOn = false // áudio realmente preparado (no WebM pode faltar o encoder Opus)
    private var videoFormat: MediaFormat? = null
    private var audioFormat: MediaFormat? = null
    private var pendingBytes = 0L
    private var writtenFrames = 0L
    private var lastVideoUs = 0L
    private var closed = false
    private var baseUs = Long.MIN_VALUE
    private var firstV = Long.MIN_VALUE
    private var firstA = Long.MIN_VALUE
    private var vClockBoot = true // o 1º quadro de vídeo veio no mesmo relógio do áudio (BOOTTIME)?
    private var alignAV = false
    private class Pend(val video: Boolean, val data: ByteArray, val rawUs: Long, val flags: Int)
    private val pend = ArrayList<Pend>()
    @Volatile private var stopping = false
    @Volatile private var feeding = false
    private var tV: Thread? = null
    private var tA: Thread? = null
    private var tF: Thread? = null
    private var startElapsedMs = 0L
    // Carimbos do primeiro e do último quadro codificado: o fps não pode incluir a espera até a câmera começar.
    @Volatile private var firstFrameUs = Long.MIN_VALUE
    @Volatile private var lastFrameUs = Long.MIN_VALUE

    lateinit var surface: Surface
        private set
    var encoderName = ""
        private set
    var acceptedFormat = ""
        private set
    val notes = ArrayList<String>()

    @Volatile var frames = 0L
        private set
    @Volatile var videoBytes = 0L
        private set
    @Volatile var audioBytes = 0L
        private set
    @Volatile var gapDrops = 0L
        private set

    private fun note(s: String) { synchronized(notes) { notes.add(s) } }

    fun prepare() {
        val r = EncoderFactory.create(cfg)
        vEnc = r.codec
        encoderName = r.name
        acceptedFormat = r.accepted
        r.notes.forEach { note(it) }
        surface = r.codec.createInputSurface()
        val webm = cfg.mime == EncoderScanner.VP9 // VP9 só cabe em WebM; AV1 e APV vão em MP4
        val m = MediaMuxer(out, if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        m.setOrientationHint(cfg.orientationHint)
        if (webm && cfg.orientationHint != 0) note("WebM não guarda rotação: no retrato o vídeo pode abrir deitado no player")
        muxer = m
        if (cfg.audio) {
            try { prepareAudio(webm); audioOn = true }
            catch (e: Exception) {
                if (!webm) throw e
                note("sem áudio: encoder Opus indisponível (${e.message})") // WebM exige Opus; sem ele grava só o vídeo
            }
        }
    }

    private var aRate = 48000
    private var aCh = 1

    private fun prepareAudio(opus: Boolean = false) {
        aRate = if (opus) 48000 else AudioTools.sampleRate // Opus só aceita 48 kHz entre as taxas oferecidas
        aCh = AudioTools.channels.coerceIn(1, 2)
        val mask = if (aCh == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val source = if (cfg.audioUnprocessed) MediaRecorder.AudioSource.UNPROCESSED else AudioTools.source
        val minBuf = AudioRecord.getMinBufferSize(aRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord.Builder()
            .setAudioSource(source)
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(aRate).setChannelMask(mask).build())
            .setBufferSizeInBytes(maxOf(minBuf * 4, 32768))
            .build()
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); throw IllegalStateException("AudioRecord não inicializou") }
        AudioTools.preferredDevice?.let { r.preferredDevice = it }
        rec = r
        val aMime = if (opus) MediaFormat.MIMETYPE_AUDIO_OPUS else MediaFormat.MIMETYPE_AUDIO_AAC
        val fmt = MediaFormat.createAudioFormat(aMime, aRate, aCh)
        if (!opus) fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, if (opus) 96_000 * aCh else AudioTools.bitrate)
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        val enc = MediaCodec.createEncoderByType(aMime)
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        aEnc = enc
    }

    fun start() {
        val v = vEnc ?: throw IllegalStateException("não preparado")
        v.start()
        aEnc?.start()
        startElapsedMs = SystemClock.elapsedRealtime()
        stopping = false
        tV = Thread({ drain(v, true) }, "adv-video").also { it.start() }
        val ae = aEnc
        if (ae != null) {
            tA = Thread({ drain(ae, false) }, "adv-audio-out").also { it.start() }
            feeding = true
            rec!!.startRecording()
            tF = Thread({ feedAudio() }, "adv-audio-in").also { it.start() }
        }
    }

    private fun feedAudio() {
        val r = rec ?: return
        val e = aEnc ?: return
        val rate = aRate
        val bpf = 2 * aCh // bytes por quadro de áudio (amostras de todos os canais)
        val buf = ByteArray(4096)
        val chain = AudioTools.Chain(rate, aCh)   // ganho, corte de graves e limitador
        val mon = AudioTools.Monitor(rate, aCh)   // fone (só se ligado e conectado)
        var samples = 0L
        var startUs = Long.MIN_VALUE
        try {
            while (feeding) {
                val n = r.read(buf, 0, buf.size)
                if (n < 0) { note("AudioRecord.read erro $n"); break }
                if (n == 0) continue
                chain.process(buf, n)
                mon.write(buf, n)
                if (startUs == Long.MIN_VALUE) {
                    // origem do relógio do áudio: instante do 1º bloco menos a duração dele (mesma base da câmera se REALTIME)
                    startUs = SystemClock.elapsedRealtimeNanos() / 1000 - (n / bpf) * 1_000_000L / rate // sempre BOOTTIME; o alinhamento com o vídeo é decidido em startMuxIfReady
                }
                var off = 0
                while (off < n && feeding) {
                    val ii = e.dequeueInputBuffer(10_000)
                    if (ii < 0) continue
                    val ib = e.getInputBuffer(ii) ?: continue
                    ib.clear()
                    val len = minOf(ib.remaining(), n - off)
                    ib.put(buf, off, len)
                    e.queueInputBuffer(ii, 0, len, startUs + samples * 1_000_000L / rate, 0)
                    samples += len / bpf
                    off += len
                }
            }
        } catch (ex: Exception) { note("áudio (entrada): ${ex.message}") }
        mon.release()
        try {
            if (startUs == Long.MIN_VALUE) startUs = 0L
            var tries = 0
            while (tries++ < 50) {
                val ii = e.dequeueInputBuffer(20_000)
                if (ii >= 0) {
                    e.queueInputBuffer(ii, 0, 0, startUs + samples * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
            }
        } catch (ex: Exception) { note("áudio (EOS): ${ex.message}") }
    }

    private fun drain(enc: MediaCodec, video: Boolean) {
        val info = MediaCodec.BufferInfo()
        var stopAt = Long.MAX_VALUE
        var prevRaw = Long.MIN_VALUE
        val frameUs = 1_000_000.0 / cfg.fps
        try {
            while (true) {
                if (stopping && stopAt == Long.MAX_VALUE) stopAt = SystemClock.elapsedRealtime() + 2500
                if (SystemClock.elapsedRealtime() > stopAt) { note("encoder de ${if (video) "vídeo" else "áudio"}: EOS não chegou (timeout)"); break }
                val idx = enc.dequeueOutputBuffer(info, 10_000)
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (video) declaredRange=enc.outputFormat.getInteger(MediaFormat.KEY_COLOR_RANGE,0)
                    synchronized(lock) {
                        // O formato anunciado não garante que a trilha terá amostras.
                        if (video) videoFormat = enc.outputFormat else audioFormat = enc.outputFormat
                    }
                } else if (idx >= 0) {
                    val buf = enc.getOutputBuffer(idx)
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (buf != null && info.size > 0 && !isConfig) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        onSample(video, buf, info)
                        if (video) {
                            frames++
                            videoBytes += info.size
                            val raw = info.presentationTimeUs
                            if (firstFrameUs == Long.MIN_VALUE) firstFrameUs = raw
                            if (raw > lastFrameUs) lastFrameUs = raw
                            if (prevRaw != Long.MIN_VALUE && raw > prevRaw) {
                                val d = raw - prevRaw
                                if (d > frameUs * 1.5) gapDrops += kotlin.math.round(d / frameUs).toLong() - 1
                            }
                            if (raw > prevRaw) prevRaw = raw
                        } else audioBytes += info.size
                    }
                    enc.releaseOutputBuffer(idx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        } catch (ex: Exception) { note("saída do encoder de ${if (video) "vídeo" else "áudio"}: ${ex.message}") }
    }

    // Só registrar áudio quando já houver dados. Uma trilha vazia pode invalidar o MP4.
    private fun startMuxIfReady(finishing: Boolean) {
        if (muxStarted || firstV == Long.MIN_VALUE) return
        val format = videoFormat ?: return
        val withAudio = audioOn && firstA != Long.MIN_VALUE && audioFormat != null
        if (audioOn && !withAudio && !finishing && pendingBytes < 16L * 1024 * 1024) return
        val m = checkNotNull(muxer)
        vTrack = m.addTrack(format)
        if (withAudio) aTrack = m.addTrack(checkNotNull(audioFormat))
        else if (audioOn) note("Sem amostras de áudio. Vídeo salvo sem som.")
        // Só alinha áudio e vídeo pelo relógio comum se o vídeo realmente estiver em BOOTTIME. Senão cada trilha
        // começa em zero (evita a duração gigante / vídeo que não toca em aparelhos com relógio de câmera diferente).
        alignAV = withAudio && vClockBoot && kotlin.math.abs(firstV - firstA) <= 10_000_000L
        baseUs = if (alignAV) minOf(firstV, firstA) else firstV
        m.start()
        muxStarted = true
        for (p in pend) writeNow(p.video, ByteBuffer.wrap(p.data), 0, p.data.size, p.rawUs, p.flags)
        pend.clear()
        pendingBytes = 0
    }

    private fun ptsOf(video: Boolean, raw: Long): Long = when {
        alignAV -> raw - baseUs
        video -> raw - firstV
        else -> raw - firstA
    }

    private fun onSample(video: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (closed || (muxStarted && !video && aTrack < 0)) return
            val raw = info.presentationTimeUs
            if (video) {
                if (firstV == Long.MIN_VALUE) {
                    firstV = raw
                    vClockBoot = kotlin.math.abs(raw - SystemClock.elapsedRealtimeNanos() / 1000) <= 5_000_000L
                }
            } else { if (firstA == Long.MIN_VALUE) firstA = raw }
            startMuxIfReady(false)
            if (muxStarted) {
                writeNow(video, buf, info.offset, info.size, raw, info.flags)
            } else {
                val copy = ByteArray(info.size)
                buf.get(copy)
                pend.add(Pend(video, copy, raw, info.flags))
                pendingBytes += info.size
            }
        }
    }

    private fun writeNow(video: Boolean, buf: ByteBuffer, offset: Int, size: Int, raw: Long, flags: Int) {
        val bi = MediaCodec.BufferInfo()
        if (!video && aTrack < 0) return
        val pts = maxOf(0L, ptsOf(video, raw))
        bi.set(offset, size, pts, flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
        muxer!!.writeSampleData(if (video) vTrack else aTrack, buf, bi)
        if (video) {
            writtenFrames++
            lastVideoUs = pts
        }
    }

    private fun finishSingleFrame() {
        if (writtenFrames != 1L || cfg.mime == EncoderScanner.VP9) return
        // Sem um segundo timestamp, informe ao MP4 a duração de um quadro, sem duplicá-lo.
        val end = MediaCodec.BufferInfo()
        end.set(0, 0, lastVideoUs + 1_000_000L / cfg.fps.coerceAtLeast(1), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        muxer!!.writeSampleData(vTrack, ByteBuffer.allocateDirect(1), end)
    }

    /** Encerra, finaliza o MP4 e libera tudo. Retorna true se o arquivo tem vídeo válido. */
    fun stop(): Boolean {
        var ok = true
        stopping = true
        feeding = false
        try { vEnc?.signalEndOfInputStream() } catch (e: Exception) { note("EOS do vídeo: ${e.message}"); ok = false }
        try { rec?.stop() } catch (_: Exception) {}
        try { tF?.join(2000) } catch (_: InterruptedException) {}
        try { tV?.join(3000) } catch (_: InterruptedException) {}
        try { tA?.join(3000) } catch (_: InterruptedException) {}
        synchronized(lock) {
            closed = true
            try { startMuxIfReady(true) }
            catch (e: Exception) { note("muxer.start: ${e.message}"); ok = false }
            if (muxStarted) {
                try { finishSingleFrame() }
                catch (e: Exception) { note("Duração do quadro: ${e.message}") }
                try { muxer?.stop() }
                catch (e: Exception) { note("muxer.stop: ${e.message}"); ok = false }
            } else { note("Nenhum quadro de vídeo recebido"); ok = false }
        }
        release()
        return ok && writtenFrames > 0
    }

    fun release() {
        try { vEnc?.stop() } catch (_: Exception) {}
        try { vEnc?.release() } catch (_: Exception) {}
        try { aEnc?.stop() } catch (_: Exception) {}
        try { aEnc?.release() } catch (_: Exception) {}
        try { rec?.release() } catch (_: Exception) {}
        try { muxer?.release() } catch (_: Exception) {}
        try { if (::surface.isInitialized) surface.release() } catch (_: Exception) {}
        vEnc = null; aEnc = null; rec = null; muxer = null
    }

    fun liveText(reqBitrate: Int, reqFps: Int, w: Int, h: Int): String {
        val el = (SystemClock.elapsedRealtime() - startElapsedMs) / 1000.0
        val mbps = if (el > 0.5) videoBytes * 8 / el / 1e6 else 0.0
        val span = if (firstFrameUs == Long.MIN_VALUE) 0.0 else (lastFrameUs - firstFrameUs) / 1e6
        val fps = if (span > 0.5) (frames - 1) / span else 0.0
        val mb = (videoBytes + audioBytes) / 1e6
        return "$encoderName\n${w}x$h ${cfg.mime.substringAfter('/')}  ${EncoderScanner.modeName(cfg.bitrateMode)}\n" +
            "FPS %d → %.1f (média)\nBitrate %d → %.1f Mbps\nArquivo %.1f MB  |  %02d:%02d\nDescartes (estim.): %d".format(
                reqFps, fps, reqBitrate / 1_000_000, mbps, mb, (el / 60).toInt(), (el % 60).toInt(), gapDrops)
    }

    fun summary(reqBitrate: Int): String {
        val el = (SystemClock.elapsedRealtime() - startElapsedMs) / 1000.0
        val mbps = if (el > 0.5) videoBytes * 8 / el / 1e6 else 0.0
        val n = synchronized(notes) { notes.toList() }
        return "Encoder: $encoderName\nAceito: ${EncoderFactory.compact(acceptedFormat)}\n" +
            "Vídeo: %d quadros, %.1f Mbps (pedido %d), descartes estimados: %d".format(frames, mbps, reqBitrate / 1_000_000, gapDrops) +
            (if (n.isNotEmpty()) "\nNotas: " + n.joinToString(" | ") else "")
    }
}

// ============================================================================================
