package com.example.procam

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.media.MediaCodecInfo
import android.os.Build

/**
 * Decide se HLG10 e HDR10 podem ser usados. Só libera quando TUDO passa:
 * Android 13+, capacidade DYNAMIC_RANGE_TEN_BIT, perfil na lista de DynamicRangeProfiles,
 * combinação obrigatória de streams de 10 bits com duas saídas PRIVATE (preview + encoder)
 * e encoder HEVC com perfil de 10 bits e entrada por Surface. Caso contrário o app fica em SDR.
 */
class HdrSupport(val hlg10: Boolean, val hdr10: Boolean, val report: String) {
    val any: Boolean get() = hlg10 || hdr10

    companion object {
        const val SDR = 0
        const val HLG = 1
        const val HDR10 = 2

        fun detect(chars: CameraCharacteristics, encoders: List<EncInfo>): HdrSupport {
            val sb = StringBuilder("HDR (10 bits):\n")
            if (Build.VERSION.SDK_INT < 33) {
                sb.append("  Android ${Build.VERSION.SDK_INT} < 33: sem API de faixa dinâmica de 10 bits → HDR desativado")
                return HdrSupport(false, false, sb.toString())
            }
            return try {
                val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
                val tenBit = caps.contains(18) // REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT
                sb.append("  DYNAMIC_RANGE_TEN_BIT: $tenBit\n")

                val profs = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
                val supported: Set<Long> = profs?.supportedProfiles ?: emptySet()
                fun name(p: Long) = when (p) {
                    1L -> "STANDARD"; 2L -> "HLG10"; 4L -> "HDR10"; 8L -> "HDR10_PLUS"; else -> "perfil $p"
                }
                sb.append("  DYNAMIC_RANGE_PROFILES: ${if (supported.isEmpty()) "nenhum" else supported.joinToString { name(it) }}\n")
                val hasHlg = supported.contains(2L)
                val hasHdr10 = supported.contains(4L)
                if (profs != null) {
                    for (p in listOf(2L, 4L)) if (supported.contains(p)) {
                        val c = try { profs.getProfileCaptureRequestConstraints(p).joinToString { name(it) } } catch (e: Exception) { "?" }
                        sb.append("    ${name(p)} combina na mesma requisição com: $c\n")
                    }
                }

                // combinações obrigatórias de streams de 10 bits: precisamos de duas saídas PRIVATE (preview + gravação)
                val combos = chars.get(CameraCharacteristics.SCALER_MANDATORY_TEN_BIT_OUTPUT_STREAM_COMBINATIONS)
                val twoPrivate = combos?.count { c ->
                    c.streamsInformation.count { it.format == ImageFormat.PRIVATE && it.is10BitCapable() } >= 2
                } ?: 0
                sb.append("  Combinações de streams de 10 bits: ${combos?.size ?: 0} (com 2 saídas PRIVATE: $twoPrivate)\n")

                // encoder HEVC de 10 bits com entrada por Surface
                val hevc = encoders.filter { it.mime == EncoderScanner.HEVC && it.surfaceInput }
                val main10 = hevc.filter { it.profiles.contains(MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10) }
                val main10hdr = hevc.filter { it.profiles.contains(MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10) }
                sb.append("  Encoder HEVC Main10: ${if (main10.isEmpty()) "nenhum" else main10.joinToString { it.name }}\n")
                sb.append("  Encoder HEVC Main10 HDR10: ${if (main10hdr.isEmpty()) "nenhum" else main10hdr.joinToString { it.name }}\n")

                val base = tenBit && twoPrivate > 0
                val hlg = base && hasHlg && main10.isNotEmpty()
                val hdr = base && hasHdr10 && main10hdr.isNotEmpty()
                val why = ArrayList<String>()
                if (!tenBit) why.add("a câmera não declara captura de 10 bits")
                else {
                    if (twoPrivate == 0) why.add("sem combinação de duas saídas de 10 bits")
                    if (!hasHlg) why.add("sem perfil HLG10")
                    if (!hasHdr10) why.add("sem perfil HDR10")
                    if (main10.isEmpty()) why.add("sem encoder HEVC Main10")
                    if (main10hdr.isEmpty()) why.add("sem encoder HEVC Main10 HDR10")
                }
                sb.append("  Resultado: HLG10=$hlg, HDR10=$hdr")
                if (!hlg && !hdr) sb.append(" → HDR desativado (${why.joinToString("; ")})")
                HdrSupport(hlg, hdr, sb.toString())
            } catch (e: Throwable) {
                sb.append("  erro ao consultar HDR (${e.javaClass.simpleName}) → HDR desativado")
                HdrSupport(false, false, sb.toString())
            }
        }
    }
}
