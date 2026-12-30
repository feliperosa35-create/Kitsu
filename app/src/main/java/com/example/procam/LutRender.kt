package com.example.procam

import android.os.*
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** No máximo uma geração em andamento e uma intenção de atualização na interface. */
internal class LutRender(private val applied:()->Unit) {
    private val ui=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private val compiler=LutCompiler()
    private val version=AtomicInteger()
    private var released=false
    private var working=false
    private var wanted:LutRecipe?=null
    private var current:LutRecipe?=null
    private var currentSize=0
    var finalSize=33
    private var requestedSize=finalSize
    private var nextAt=0L
    var lut:Lut?=null
        private set
    private val basic=DeviceProfile.tier==DeviceProfile.Tier.BASIC || DeviceProfile.cores in 1..4
    private val modest=DeviceProfile.tier!=DeviceProfile.Tier.FULL || DeviceProfile.modestGpu
    private var automaticSize=when { basic->9; modest->13; else->17 }
    private var automaticInterval=when { basic->72L; modest->49L; else->33L }
    var economy=false
    val size get()=if(economy) 9 else automaticSize
    val editorFps get()=if(economy || basic) 15 else if(modest) 20 else 0
    private val interval get()=if(economy) maxOf(72L,automaticInterval) else automaticInterval
    private var costMs=0L
    private var costSamples=0
    val scopeSize get()=if(basic || economy) 96 else if(modest) 128 else 176
    val sampleSize get()=if(basic || economy) 192 else if(modest) 256 else 320
    val scopePeriod get()=if(basic || economy) 760L else if(modest) 540L else 360L

    fun pending()=wanted?.takeIf { it!=current || currentSize!=finalSize }

    // O seletor usa a mesma fila e a mesma grade final do vídeo, sem outra cópia do compilador.
    fun sample(state:LutRecipe,pixels:IntArray,done:(IntArray)->Unit) {
        val n=finalSize
        worker.execute {
            val cube=compiler.build(state,n)
            val frame=LutSampler.map(cube,pixels)
            ui.post { if(!released) done(frame) }
        }
    }

    fun request(state:LutRecipe,final:Boolean) {
        if(released) return
        val target=state.colorOnly()
        val n=if(final) finalSize else size
        if(target==wanted && (n==requestedSize || requestedSize==finalSize)) return
        wanted=target
        requestedSize=n
        version.incrementAndGet()
        ui.removeCallbacks(build)
        if(!working) schedule()
    }
    private fun schedule() {
        if(released || (wanted==current && (currentSize==requestedSize || currentSize==finalSize))) return
        ui.postAtTime(build,if(requestedSize==finalSize) SystemClock.uptimeMillis() else maxOf(nextAt,SystemClock.uptimeMillis()))
    }
    private val build=Runnable {
        val state=wanted ?: return@Runnable
        if(released || working) return@Runnable
        val ticket=version.get()
        val n=requestedSize
        working=true
        nextAt=SystemClock.uptimeMillis()+interval
        worker.execute {
            val start=SystemClock.elapsedRealtime()
            val result=compiler.build(state,n)
            val ms=SystemClock.elapsedRealtime()-start
            ui.post {
                working=false
                if(!released) {
                    if(n<33 && !economy) {
                        // Uma leitura isolada de inicialização ou GC não rebaixa o perfil.
                        costMs=(costMs*3+ms.coerceAtMost(80))/4
                        costSamples++
                        if(costSamples>=3 && costMs>interval/2) {
                            automaticSize=if(n>13) 13 else 9
                            automaticInterval=(costMs+16L).coerceIn(interval,98L)
                            costMs=0
                            costSamples=0
                        }
                    }
                    if(ticket==version.get()) {
                        current=state; currentSize=n
                        lut=result
                        applied()
                    } else schedule()
                }
            }
        }
    }
    fun release() {
        released=true
        version.incrementAndGet()
        ui.removeCallbacks(build)
        worker.shutdownNow()
    }
}
