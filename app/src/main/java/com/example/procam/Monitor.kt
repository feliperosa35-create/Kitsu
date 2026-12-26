package com.example.procam

/** Contas dos monitores de imagem e de tempo, sem Android (dá para testar no computador). */
object Monitor {
    /** Cor de falsa cor (ARGB) para uma luma 0..255 do visor. Fora das faixas, cinza. */
    fun falseColor(luma: Int): Int {
        val p = luma * 100 / 255
        return when {
            p < 3 -> 0xFF6A1B9A.toInt()      // preto esmagado: roxo
            p < 10 -> 0xFF1E4FD8.toInt()     // sombra funda: azul
            p in 38..45 -> 0xFF2FA84F.toInt() // cinza 18%: verde
            p in 52..59 -> 0xFFF08AB0.toInt() // pele clara: rosa
            p >= 97 -> 0xFFE53935.toInt()    // estourado: vermelho
            p >= 90 -> 0xFFFDD835.toInt()    // quase estourando: amarelo
            else -> -0x1000000 or (luma * 0x010101)
        }
    }

    /** Forma de onda: coluna da imagem na horizontal, luma na vertical (branco em cima). ARGB. */
    fun waveform(luma: IntArray, w: Int, h: Int, outW: Int, outH: Int): IntArray {
        val count = IntArray(outW * outH)
        for (y in 0 until h) for (x in 0 until w) {
            val col = x * outW / w
            val row = (outH - 1) - luma[y * w + x] * (outH - 1) / 255
            count[row * outW + col]++
        }
        val full = (h * w / outW / 12).coerceAtLeast(1)
        return IntArray(outW * outH) {
            val a = if (count[it] == 0) 0 else (70 + 185 * count[it] / full).coerceAtMost(255)
            (a shl 24) or 0xDCEEFF
        }
    }

    /** HH:MM:SS:FF a partir do tempo decorrido. */
    fun timecode(elapsedNs: Long, fps: Int): String {
        val rate = fps.coerceAtLeast(1)
        val ns = elapsedNs.coerceAtLeast(0L)
        val seconds = ns / 1_000_000_000L
        val frames = ((ns % 1_000_000_000L) * rate / 1_000_000_000L).toInt()
        return "%02d:%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60, frames)
    }

    /** Minutos de vídeo que cabem, deixando 200 MB livres. */
    fun minutesLeft(freeBytes: Long, videoBps: Int, audioBps: Int): Long {
        val rate = (videoBps.toLong() + audioBps) / 8
        if (rate <= 0) return 0
        return (freeBytes - 200_000_000L).coerceAtLeast(0L) / rate / 60
    }
}
