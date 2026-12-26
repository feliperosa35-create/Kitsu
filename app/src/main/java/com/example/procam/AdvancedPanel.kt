package com.example.procam

import android.content.Context
import android.media.AudioManager
import android.media.MediaCodecInfo
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView

/** Valores da gravação atual que o painel precisa para montar a configuração do encoder. */
class AdvInputs(val hevc: Boolean, val w: Int, val h: Int, val fps: Int, val bitrate: Int, val hint: Int, val realtimeTs: Boolean, val hdr: Int = 0, val mime: String? = null)

/**
 * Interface do módulo avançado de codificação: detecta os encoders, mostra só o que o aparelho anuncia,
 * monta a EncConfig e mostra os recursos anunciados.
 */
class AdvancedPanel(
    private val act: MainActivity
) {
    private val VBR = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
    private val CBR = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
    private val CQ = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ

    private val all: List<EncInfo> = EncoderScanner.scan()
    private val swAdv = act.findViewById<Switch>(R.id.swAdv)
    private val spPreset = act.findViewById<Spinner>(R.id.spPreset)
    private val spEncoder = act.findViewById<Spinner>(R.id.spEncoder)
    private val spBrMode = act.findViewById<Spinner>(R.id.spBrMode)
    private val tvQuality = act.findViewById<TextView>(R.id.tvQuality)
    private val sbQuality = act.findViewById<SeekBar>(R.id.sbQuality)
    private val spGop = act.findViewById<Spinner>(R.id.spGop)
    private val spBFrames = act.findViewById<Spinner>(R.id.spBFrames)
    private val spEncProfile = act.findViewById<Spinner>(R.id.spEncProfile)
    private val spRange = act.findViewById<Spinner>(R.id.spRange)
    private val spStd = act.findViewById<Spinner>(R.id.spStd)
    private val swUnproc = act.findViewById<Switch>(R.id.swUnproc)
    private val tvAdv = act.findViewById<TextView>(R.id.tvAdv)
    private val tvRec = act.findViewById<TextView>(R.id.tvRec)

    private var list: List<EncInfo> = emptyList()
    private var modes: List<Int> = listOf(VBR)
    private var profiles: List<Int?> = listOf(null)
    private val gopVals = floatArrayOf(1f, 0.5f, 2f, 0f)
    private var curHevc = true
    private var curMime = EncoderScanner.HEVC
    private var pendingMode: Int? = null
    @Volatile private var busy = false

    val enabled: Boolean get() = swAdv.isChecked
    val usesQualityTarget: Boolean get() = enabled && modes.getOrNull(spBrMode.selectedItemPosition) == CQ

    private fun adapter(items: List<String>) = LocalizedArrayAdapter(act, R.layout.spinner_item, items)

    init {
        spPreset.adapter = adapter(listOf("Aplicar preset…", "Máxima qualidade", "Edição posterior", "Arquivos menores", "Baixa latência"))
        spGop.adapter = adapter(listOf("1 s", "0,5 s", "2 s", "Só quadros I"))
        spBFrames.adapter = adapter(listOf("0 (desligado)", "1 (tentar)", "2 (tentar)"))
        spRange.adapter = adapter(listOf("Limitado (16–235)", "Total (0–255)"))
        spStd.adapter = adapter(listOf("BT.709", "BT.601"))
        sbQuality.max = 100
        sbQuality.progress = 90

        val am = act.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val unproc = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        swUnproc.isEnabled = unproc
        if (!unproc) swUnproc.displayText = "Áudio sem processamento (indisponível)"

        spEncoder.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { onEncoderChanged() }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        spBrMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { updateQualityEnabled() }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        spPreset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { if (pos > 0) applyPreset(pos) }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        sbQuality.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { updateQualityEnabled() }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        refresh(false)
    }

    private fun toast(s: String) = localizedToast(act, s, android.widget.Toast.LENGTH_LONG).show()

    /** Chamado quando o codec (HEVC/H.264) muda. */
    fun refresh(hevc: Boolean) = refreshMime(if (hevc) EncoderScanner.HEVC else EncoderScanner.AVC)

    /** Chamado quando o codec muda (inclui AV1, VP9 e APV quando o aparelho tem encoder). */
    fun refreshMime(mime: String) {
        curMime = mime
        curHevc = mime == EncoderScanner.HEVC
        list = all.filter { it.mime == mime && (it.surfaceInput || (mime != EncoderScanner.AVC && mime != EncoderScanner.HEVC)) }.sortedByDescending { it.hardware }
        spEncoder.adapter = adapter(listOf("Automático (hardware)") + list.map { "${it.name} [${if (it.hardware) "HW" else "SW"}]" })
        onEncoderChanged()
    }

    private fun selectedInfo(): EncInfo? {
        val p = spEncoder.selectedItemPosition
        return if (p <= 0) (list.firstOrNull { it.hardware } ?: list.firstOrNull()) else list.getOrNull(p - 1)
    }

    private fun modeLabel(m: Int) = if (m == CQ) "CQ (qualidade constante)" else EncoderScanner.modeName(m)

    private fun onEncoderChanged() {
        val info = selectedInfo()
        val want = pendingMode ?: modes.getOrNull(spBrMode.selectedItemPosition)
        pendingMode = null
        modes = info?.modes?.takeIf { it.isNotEmpty() } ?: listOf(VBR)
        spBrMode.adapter = adapter(modes.map { modeLabel(it) })
        val keep = modes.indexOf(want)
        spBrMode.setSelection(if (keep >= 0) keep else maxOf(modes.indexOf(VBR), 0))

        // só perfis de 8 bits: 10-bit não é oferecido porque a cadeia câmera → encoder desta versão é 8-bit
        val ok8: Set<String>? = when (curMime) {
            EncoderScanner.HEVC -> setOf("Main")
            EncoderScanner.AVC -> setOf("Baseline", "Main", "High")
            EncoderScanner.AV1 -> setOf("Main8")
            EncoderScanner.VP9 -> setOf("Profile0")
            else -> null // APV e outros: oferece todos os perfis do encoder
        }
        val mime = info?.mime ?: EncoderScanner.AVC
        val pairs = (info?.profiles ?: emptyList()).filter { ok8 == null || EncoderScanner.profileName(mime, it) in ok8 }
        profiles = listOf<Int?>(null) + pairs
        spEncProfile.adapter = adapter(listOf("Automático") + pairs.map { EncoderScanner.profileName(mime, it) })
        updateQualityEnabled()
        tvAdv.displayText = summary(info)
    }

    private fun summary(i: EncInfo?): String {
        if (i == null) return "Nenhum encoder com entrada por Surface para este codec."
        return "${i.name} [${if (i.hardware) "HW" else "SW"}]\n" +
            "Bitrate anunciado: ${i.bitrateMinBps / 1_000_000}–${i.bitrateMaxBps / 1_000_000} Mbps\n" +
            "Modos: ${i.modes.joinToString { EncoderScanner.modeName(it) }} | Perfis: ${i.profileNames.joinToString()}\n" +
            "10-bit anunciado: ${i.tenBit} → não usado: a captura desta versão é 8-bit SDR\n" +
            "Container: MP4 (o MediaMuxer do Android não grava MKV/MOV)"
    }

    private fun updateQualityEnabled() {
        val isCq = modes.getOrNull(spBrMode.selectedItemPosition) == CQ
        sbQuality.isEnabled = isCq
        tvQuality.displayText = "Qualidade CQ: ${sbQuality.progress}" + if (isCq) "" else " (só no modo CQ)"
    }

    private fun applyPreset(i: Int) {
        val vbr = maxOf(modes.indexOf(VBR), 0)
        val cbr = modes.indexOf(CBR)
        val cq = modes.indexOf(CQ)
        when (i) {
            1 -> { spBrMode.setSelection(if (cq >= 0) cq else vbr); sbQuality.progress = 90; spGop.setSelection(0); spBFrames.setSelection(0); spEncProfile.setSelection(0) }
            2 -> { spBrMode.setSelection(vbr); spGop.setSelection(1); spBFrames.setSelection(0) }
            3 -> { spBrMode.setSelection(vbr); spGop.setSelection(2); spBFrames.setSelection(2) }
            4 -> { spBrMode.setSelection(if (cbr >= 0) cbr else vbr); spGop.setSelection(0); spBFrames.setSelection(0) }
        }
        updateQualityEnabled()
    }

    fun updateRecommendation(inp: AdvInputs) {
        val pxs = inp.w.toDouble() * inp.h * inp.fps
        val (lo, hi) = when (inp.mime) {
            EncoderScanner.APV -> 2.5 to 5.0                      // intra-only: bitrate bem mais alto
            EncoderScanner.AV1, EncoderScanner.VP9 -> 0.8 to 1.8  // eficiência parecida com a do HEVC
            else -> if (inp.hevc) 0.9 to 2.0 else 1.4 to 3.0
        }
        val name = when (inp.mime) {
            EncoderScanner.AV1 -> "AV1"; EncoderScanner.VP9 -> "VP9"; EncoderScanner.APV -> "APV"
            else -> if (inp.hevc) "HEVC" else "H.264"
        }
        tvRec.displayText = "Sugestão (${inp.w}x${inp.h}@${inp.fps} $name, alta qualidade): " +
            "%.0f–%.0f Mbps".format(pxs * lo / 1e6, pxs * hi / 1e6)
    }

    fun buildConfig(inp: AdvInputs): EncConfig {
        val info = selectedInfo()
        return EncConfig(
            mime = if (inp.hdr != 0) EncoderScanner.HEVC else (inp.mime ?: if (inp.hevc) EncoderScanner.HEVC else EncoderScanner.AVC),
            encoderName = if (spEncoder.selectedItemPosition == 0) null else info?.name,
            width = inp.w, height = inp.h, fps = inp.fps, bitrate = inp.bitrate,
            bitrateMode = modes.getOrElse(spBrMode.selectedItemPosition) { VBR },
            quality = sbQuality.progress,
            iFrameSec = gopVals[spGop.selectedItemPosition],
            bFrames = spBFrames.selectedItemPosition,
            profile = when (inp.hdr) {
                1 -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
                2 -> MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10
                else -> profiles.getOrNull(spEncProfile.selectedItemPosition)
            },
            lowLatency = spPreset.selectedItemPosition == 4,
            fullRange = spRange.selectedItemPosition == 1,
            bt709 = spStd.selectedItemPosition == 0,
            audio = act.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED, audioUnprocessed = swUnproc.isChecked,
            orientationHint = inp.hint,
            hdr = inp.hdr
        )
    }

    fun save(b: Bundle) {
        b.putBoolean("adv", swAdv.isChecked)
        b.putInt("adv_mode", modes.getOrElse(spBrMode.selectedItemPosition) { VBR })
        b.putInt("adv_q", sbQuality.progress)
        b.putInt("adv_gop", spGop.selectedItemPosition)
        b.putInt("adv_bf", spBFrames.selectedItemPosition)
        b.putInt("adv_range", spRange.selectedItemPosition)
        b.putInt("adv_std", spStd.selectedItemPosition)
        b.putBoolean("adv_unproc", swUnproc.isChecked)
    }

    fun restore(b: Bundle?) {
        b ?: return
        swAdv.isChecked = b.getBoolean("adv")
        pendingMode = b.getInt("adv_mode", VBR)
        sbQuality.progress = b.getInt("adv_q", 90)
        spGop.setSelection(b.getInt("adv_gop"))
        spBFrames.setSelection(b.getInt("adv_bf"))
        spRange.setSelection(b.getInt("adv_range"))
        spStd.setSelection(b.getInt("adv_std"))
        swUnproc.isChecked = b.getBoolean("adv_unproc") && swUnproc.isEnabled
        onEncoderChanged()
    }

    fun disable() { swAdv.isChecked = false }

    fun setControlsEnabled(on: Boolean) {
        listOf<View>(swAdv, spPreset, spEncoder, spBrMode, sbQuality, spGop, spBFrames, spEncProfile, spRange, spStd, swUnproc)
            .forEach { it.isEnabled = on }
        if (on) updateQualityEnabled()
    }
}
