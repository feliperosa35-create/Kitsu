package com.example.procam

/** Valores de Camera2. A política não depende do Android e pode ser testada na JVM. */
internal enum class StabChoice(val label: String, val auto: Boolean = false) {
    AUTO("Automático", true),
    FULL("Auto + Natural", true),
    EIS("Somente EIS"),
    VIEW("EIS com visor"),
    OIS("Somente OIS"),
    OFF("Desligada")
}

internal enum class NativeMode(val label: String, val eis: Int = 0, val ois: Int = 0) {
    OFF("OFF"), EIS("EIS", 1), VIEW("EIS visor", 2), OIS("OIS", ois = 1)
}

internal data class NativeCaps(
    val eis: Boolean = false, val view: Boolean = false, val ois: Boolean = false
) {
    val empty get() = !eis && !view && !ois
    fun supports(choice: StabChoice) = when (choice) {
        StabChoice.EIS -> eis
        StabChoice.VIEW -> view
        StabChoice.OIS -> ois
        else -> true
    }

    fun plan(choice: StabChoice, preferView: Boolean, steady: Boolean, raw: Boolean): List<NativeMode> {
        val digital = !steady && !raw
        val list = mutableListOf<NativeMode>()
        if (choice.auto) {
            if (digital && view && preferView) list.add(NativeMode.VIEW)
            if (digital && eis) list.add(NativeMode.EIS)
            if (digital && view && !preferView) list.add(NativeMode.VIEW)
            if (ois) list.add(NativeMode.OIS)
        } else if (supports(choice)) {
            when (choice) {
                StabChoice.EIS -> if (digital) list.add(NativeMode.EIS)
                StabChoice.VIEW -> if (digital) list.add(NativeMode.VIEW)
                StabChoice.OIS -> list.add(NativeMode.OIS)
                else -> Unit
            }
        }
        return list.ifEmpty { listOf(NativeMode.OFF) }
    }

    fun natural(choice: StabChoice) = empty && choice == StabChoice.FULL
}

/** Uma instância por tentativa. Contada apenas no callback da câmera.
 * null significa que o driver omitiu um dado. Nunca equivale a OFF. */
internal class StabilizationEvidence(private val target: NativeMode) {
    enum class Event { WAIT, REPORT, RETRY }
    private var start = -1L
    private var lastEis: Int? = null
    private var lastOis: Int? = null
    private var same = 0
    private var off = 0
    private var confirmed = false
    private var retrySent = false
    private var reported = false
    private var warming = true
    private var priorEis: Int? = null
    private var priorOis: Int? = null

    private val digital = IntArray(4)
    private val optical = IntArray(3)
    @Synchronized
    fun counts() = "Amostras ${digital.sum()} · EIS ON ${digital[1]}, visor ${digital[2]}, OFF ${digital[0]}, ? ${digital[3]}" +
        " · OIS ON ${optical[1]}, OFF ${optical[0]}, ? ${optical[2]}"

    @Synchronized
    fun observe(elapsedMs: Long, eis: Int?, ois: Int?, canRetry: Boolean): Event {
        digital[if (eis != null && eis in 0..2) eis else 3]++
        optical[if (ois != null && ois in 0..1) ois else 2]++
        if (start < 0L) start = elapsedMs
        if (eis == lastEis && ois == lastOis) same++ else same = 1
        lastEis = eis
        lastOis = ois
        val active = when {
            target.eis != 0 -> eis == 1 || eis == 2
            target.ois != 0 -> ois == 1
            else -> true
        }
        if (active && same >= 3) confirmed = true
        if (target.eis != 0 && eis == 0) off++ else off = 0
        val due = elapsedMs - start >= 1500L
        // Nenhuma troca após confirmação. Não contar o OFF do visor como recusa do gravador.
        if (canRetry && !confirmed && !retrySent && due && off >= 12) {
            retrySent = true
            return Event.RETRY
        }
        if (same < 3 && !due) return Event.WAIT
        val waitForMode = !active && !due
        if (!reported || priorEis != eis || priorOis != ois || warming != waitForMode) {
            if (reported && same < 3) return Event.WAIT
            reported = true
            priorEis = eis
            priorOis = ois
            warming = waitForMode
            return Event.REPORT
        }
        return Event.WAIT
    }

    fun report(eis: Int?, ois: Int?): String {
        val digital = when (eis) { 0 -> "OFF"; 1 -> "ON"; 2 -> "visor"; else -> "?" }
        val optical = when (ois) { 0 -> "OFF"; 1 -> "ON"; else -> "?" }
        return "EIS $digital · OIS $optical" + if (warming) " · iniciando" else ""
    }
}
