package com.example.procam

import com.example.procam.NativeMode.*
import com.example.procam.StabilizationEvidence.Event

/** Sem equipamento. Testa seleção e respostas sintéticas, não mede estabilização física. */
fun main() {
    var paths = 0
    for (bits in 0..7) for (state in 0..7) for (choice in StabChoice.entries) {
        val c = NativeCaps(bits and 1 != 0, bits and 2 != 0, bits and 4 != 0)
        val preview = state and 1 != 0
        val steady = state and 2 != 0
        val raw = state and 4 != 0
        val plan = c.plan(choice, preview, steady, raw)
        check(plan.isNotEmpty() && plan.distinct() == plan)
        check(plan.none { it.eis != 0 && it.ois != 0 })
        if (steady || raw) check(plan.none { it.eis != 0 })
        if (!c.eis) check(EIS !in plan)
        if (!c.view) check(VIEW !in plan)
        if (!c.ois) check(OIS !in plan)
        if (!choice.auto) check(plan.size == 1)
        if (!c.supports(choice) || choice == StabChoice.OFF) check(plan == listOf(OFF))
        if (choice.auto && c.ois) check(plan.last() == OIS)
        if (choice.auto && !steady && !raw && (c.eis || c.view)) check(plan.first().eis != 0)
        check(c.natural(choice) == (bits == 0 && choice == StabChoice.FULL))
        paths++
    }
    val c = NativeCaps(true,true,true)
    check(c.plan(StabChoice.AUTO,false,false,false) == listOf(EIS,VIEW,OIS))
    check(c.plan(StabChoice.AUTO,true,false,false) == listOf(VIEW,EIS,OIS))
    check(c.plan(StabChoice.AUTO,true,true,false) == listOf(OIS))
    check(c.plan(StabChoice.OFF,true,false,false) == listOf(OFF))
    check(NativeCaps(ois=true).plan(StabChoice.AUTO,false,false,false) == listOf(OIS))

    fun run(mode: NativeMode, canRetry: Boolean = true, input: (Int) -> Pair<Int?,Int?>): List<Int> {
        val e=StabilizationEvidence(mode)
        return (0..119).filter {
            val (eis,ois) = input(it)
            e.observe(it*40L, eis, ois, canRetry) == Event.RETRY
        }
    }
    check(run(EIS) { 0 to 0 } == listOf(38))
    check(run(VIEW) { 0 to 0 } == listOf(38))
    check(run(VIEW) { 2 to 1 }.isEmpty())
    check(run(EIS) { null to 0 }.isEmpty())
    check(run(EIS) { (if (it in 12..25) 1 else 0) to 0 }.isEmpty())
    check(run(EIS) { (if (it < 32) 0 else 1) to 0 }.isEmpty())
    check(run(EIS, false) { 0 to 0 }.isEmpty())
    check(run(EIS) { (if (it % 10 == 4) null else 0) to 0 }.isEmpty())
    check(run(EIS) { (if (it < 38) null else 0) to 0 } == listOf(49))
    check(run(OIS) { 0 to null }.isEmpty())
    val sensor = StabilizationEvidence(EIS)
    repeat(3) { sensor.observe(it*40L,0,0,false) }
    check("iniciando" in sensor.report(0,0))
    check(sensor.observe(1510,0,0,false) == Event.REPORT)
    check("iniciando" !in sensor.report(0,0))
    sensor.observe(1700,null,1,false)
    sensor.observe(1740,2,null,false)
    check(sensor.counts() == "Amostras 6 · EIS ON 0, visor 1, OFF 4, ? 1 · OIS ON 1, OFF 4, ? 1")
    check(sensor.report(null,null) == "EIS ? · OIS ?")
    check(sensor.report(2,1) == "EIS visor · OIS ON")
    check(sensor.report(0,1) == "EIS OFF · OIS ON")
    println("PASS $paths capability/route selections, explicit modes, fallback, startup, missing metadata and oscillation")
}