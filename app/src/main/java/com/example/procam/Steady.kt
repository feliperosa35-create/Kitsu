package com.example.procam

import android.content.Context
import android.hardware.*
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.SystemClock
import android.widget.*
import java.nio.ByteBuffer
import kotlin.math.*

internal val steadyLabels = listOf("Desligado", "Natural", "Cinema", "Caminhada", "Cinema+")
// Cinema+ = Cinema com o gravador atrasado em LOOK_FRAMES quadros para olhar o futuro (visor sem atraso).
private const val LOOK_FRAMES = 2
private const val LOOK_LEN = 100

internal fun MainActivity.effectiveSteady(): Int = when {
    !steadyEnabled -> 0
    postProfile.active -> 0
    calibration.running && steadyMode == 0 -> 1
    videoStab.automaticNatural() -> 1
    else -> steadyMode
}

internal fun MainActivity.steadyActive() = effectiveSteady() != 0 && !isPhotoMode() &&
    videoCropAllowed() && NativeCore.available && !(kLogReady && klog.rawSelected)

internal fun MainActivity.setSteady(value: Int) {
    if (!steadyEnabled || settingsLocked || recording || value !in 1..steadyLabels.lastIndex) return
    if (postProfile.active) {
        if (value != 0) toast("Desligue o Perfil Pós para usar o Kitsu Steady.")
        return
    }
    if (calibration.running) return toast("Aguarde o fim da calibração.")
    if (value == steadyMode && !videoStab.automaticNatural()) return
    val wasActive = steadyActive()
    videoStab.manualSteady(value)
    steadyMode = value
    refreshFilmUi()
    if (steadyFpsLimit) { updateFilmFps(); updateLabels() }
    if (wasActive != steadyActive()) reconfigureCapture(true)
    else updateRepeating()
}

internal fun MainActivity.setupSteady() {
    steadyFpsLimit = getSharedPreferences("steady", 0).getBoolean("cap30", false)
    val choices = findViewById<LinearLayout>(R.id.steadyChoices)
    choices.removeAllViews()
    steadyLabels.forEachIndexed { index, label ->
        val chip = TextView(this).apply {
            displayText = label
            if (index == 0) visibility = android.view.View.GONE
            gravity = android.view.Gravity.CENTER
            textSize = 13f
            setPadding(dpPx(14), 0, dpPx(14), 0)
            setBackgroundResource(R.drawable.tab_bg)
            setTextColor(getColorStateList(R.color.camera_button_ink))
            isSelected = index == effectiveSteady()
            isFocusable = true
            setOnClickListener { setSteady(index) }
        }
        choices.addView(chip, LinearLayout.LayoutParams(-2, dpPx(44)).apply { marginEnd = dpPx(6) })
    }
    findViewById<Button>(R.id.btnSteady).setOnClickListener {
        if (!steadyEnabled || !kitsuOpen()) return@setOnClickListener
        if (calibration.running) {
            calibration.cancel(true)
            toast("Calibração cancelada.")
            return@setOnClickListener
        }
        if (!recording && !settingsLocked) android.app.AlertDialog.Builder(this)
            .setUiTitle("Kitsu Steady • vídeo SDR")
            .setUiSingleChoiceItems(steadyLabels.drop(1).toTypedArray(),effectiveSteady()-1) { d, i ->
                d.dismiss()
                setSteady(i+1)
            }.setUiNeutralButton("Ajuste fino") { _, _ -> showSteadyTune() }
            .setUiNegativeButton("Cancelar",null).show()
    }
}

/** Ajuste fino: zona morta (micromovimentos) e correção de gelatina (rolling shutter). Vale ao vivo, também gravando. */
internal fun MainActivity.applySteadyTune() {
    if (!steadyEnabled) { film.steady.horizonEnabled=false; return }
    val p=getSharedPreferences("steady",0)
    film.steady.horizonEnabled = p.getBoolean("horizon", false)
    film.steady.horizonOffset = p.getFloat("horizon_off", 0f)
    if (!film.steady.tuneSupported || calibration.running) return
    val dead=p.getFloat("dead",1f);val rs=p.getFloat("rs",0f);val axis=p.getInt("rs_axis",0);val sign=p.getFloat("rs_sign",1f)
    film.steady.tuneTag="dead=%.1f rs=%.3f rsAxis=%d rsSign=%+d hor=%s".format(
        java.util.Locale.US,dead,rs,axis,sign.roundToInt(),if (film.steady.horizonEnabled) "-" else "off")
    runCatching { NativeCore.steadyTune(rs,axis,sign,dead) }
}

private fun MainActivity.showSteadyTune() {
    if (!steadyEnabled || !kitsuOpen()) return
    val p=getSharedPreferences("steady",0)
    val dead=p.getFloat("dead",1f);val rs=p.getFloat("rs",0f);val axis=p.getInt("rs_axis",0);val sign=p.getFloat("rs_sign",1f)
    val items=arrayOf("Zona morta: desligada","Zona morta: padrão","Zona morta: forte",
        "Gelatina: desligada","Gelatina: leve (0,4)","Gelatina: média (0,6)","Gelatina: forte (0,8)",
        "Gelatina: trocar eixo de leitura","Gelatina: inverter sentido",
        "Perfil Pós · " + if (postProfile.active || postProfile.requested) "desligar" else "ligar (gravação limpa)",
        "Calibrar gelatina (assistente)",
        "Horizonte · " + if (p.getBoolean("horizon",false)) "desligar" else "ligar",
        "Calibrar horizonte",
        "Trava de 30 fps (BASIC/LITE) · " + if (steadyFpsLimit) "desligar" else "ligar")
    android.app.AlertDialog.Builder(this)
        .setUiTitle("Steady • zona morta ×%.1f • gelatina %.2f • eixo %s • sentido %s".format(dead,rs,if(axis==0) "x" else "y",if(sign<0f) "−" else "+"))
        .setUiItems(items) { _, i ->
            val e=p.edit()
            when(i) {
                0->e.putFloat("dead",0f);1->e.putFloat("dead",1f);2->e.putFloat("dead",2f)
                3->e.putFloat("rs",0f);4->e.putFloat("rs",0.4f);5->e.putFloat("rs",0.6f);6->e.putFloat("rs",0.8f)
                7->e.putInt("rs_axis",1-axis);8->e.putFloat("rs_sign",-sign)
                9 -> {
                    if (postProfile.active || postProfile.requested) postProfile.disable() else postProfile.enable()
                    return@setUiItems
                }
                10 -> { calibration.startWizard(); return@setUiItems }
                11 -> {
                    if (!p.getBoolean("horizon",false) && (!film.steady.full || !film.steady.hasAccelerometer())) {
                        toast("Horizonte requer acelerômetro e biblioteca Steady v2.")
                        return@setUiItems
                    }
                    e.putBoolean("horizon",!p.getBoolean("horizon",false))
                }
                12 -> { calibration.levelWizard(); return@setUiItems }
                13 -> {
                    steadyFpsLimit = !steadyFpsLimit
                    e.putBoolean("cap30",steadyFpsLimit)
                    updateLabels()
                    updateFilmFps()
                    updateRepeating()
                }
            }
            e.apply()
            applySteadyTune()
            showSteadyTune()
        }.setUiNegativeButton("Fechar",null).show()
}

internal fun MainActivity.steadyStatus(): String = when {
    postProfile.active -> "Pós · ISO ${postProfile.isoUsed} · 1/120 · sem estabilização"
    !NativeCore.available -> "Motor nativo indisponível"
    effectiveSteady()==0 -> "Escolha um modo de estabilização."
    isPhotoMode() -> "Ativa ao passar para vídeo SDR"
    DeviceProfile.safeMode -> "Pausado no modo seguro"
    hdrMode!=0 -> "Pausado em HDR"
    kLogReady && klog.rawSelected -> "Pausado em K-Log RAW"
    film.steady.failed -> "Falha no processamento. Desative ou reinicie o visor."
    steadyMode==4 && !film.steady.lookSupported -> "Cinema+ precisa da biblioteca nativa nova; por ora grava como Cinema."
    else -> "Recorte automático • "+(if (film.steady.full) "visual + sensores" else "visual leve")+
        " • teste primeiro em 1080p/30"+(if(steadyMode==4) " • Cinema+ antecipa 2 quadros ao gravar" else "")
}

internal fun MainActivity.syncSteady() {
    val on = steadyActive()
    applySteadyTune()
    film.steady.configure(if(on) effectiveSteady() else 0,steadyResumed)
    videoStab.refresh()
    findViewById<Button>(R.id.btnSteady).apply {
        isEnabled = NativeCore.available && !recording
        val current = steadyLabels[effectiveSteady()] + if (videoStab.automaticNatural() && !postProfile.active) " (auto)" else ""
        displayDescription = "Kitsu Steady, $current"
        this@syncSteady.findViewById<TextView>(R.id.steadyModeName).displayText = current
    }
    val choices = findViewById<LinearLayout>(R.id.steadyChoices)
    (choices.parent as android.view.View).visibility = if (NativeCore.available) android.view.View.VISIBLE else android.view.View.GONE
    for (i in 0 until choices.childCount) {
        val chip = choices.getChildAt(i)
        chip.isSelected = effectiveSteady() == i
        chip.isEnabled = NativeCore.available && !recording && !calibration.running
        chip.alpha = if (chip.isEnabled) 1f else 0.5f
    }
    findViewById<TextView>(R.id.tvSteady).displayText=steadyStatus()
}

/** O horizonte optativo usa a projeção da gravidade no plano da tela. */
internal class SteadySensors(context: Context): SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravity=FloatArray(3)
    private var last=0L
    private var registered=false
    @Volatile var trackRoll=false
    @Volatile private var gate=false
    @Volatile private var thetaRaw=0f
    private var measuring=false
    private var levelCount=0
    private var levelSin=0.0
    private var levelCos=0.0
    private var levelValid=false
    fun hasAccelerometer() = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
    fun horizonGate(now: Long) = gate && now-shakeAt in 0..200_000_000L
    fun horizonTheta() = thetaRaw
    fun measureLevel() {
        levelSin = 0.0
        levelCos = 0.0
        levelCount = 0
        levelValid = true
        measuring = true
    }
    fun stopLevel() { measuring = false }
    fun measuredLevel(): Float? {
        measuring = false
        if (!levelValid || levelCount == 0 || !horizonGate(SystemClock.elapsedRealtimeNanos())) return null
        return atan2(levelSin, levelCos).toFloat()
    }
    @Volatile private var shakeAt=0L
    @Volatile private var spinAt=0L
    @Volatile private var acceleration=0f
    @Volatile private var angularSpeed=0f
    fun shake(now:Long)=if(now-shakeAt in 0..200_000_000L) acceleration else 0f
    fun spin(now:Long)=if(now-spinAt in 0..200_000_000L) angularSpeed else 0f

    fun enable(on:Boolean) {
        if (registered==on) return
        registered=on
        if (!on) {
            manager.unregisterListener(this)
            last=0; shakeAt=0; spinAt=0; gate=false
            return
        }
        for(type in intArrayOf(Sensor.TYPE_ACCELEROMETER,Sensor.TYPE_GYROSCOPE)) {
            manager.getDefaultSensor(type)?.let { sensor ->
                // 25 Hz bastam: o low-pass de 0,22 s e a janela de 200 ms só modulam a confiança do filtro.
                runCatching { manager.registerListener(this,sensor,40_000) }
            }
        }
    }
    override fun onAccuracyChanged(sensor:Sensor?,accuracy:Int) {}
    override fun onSensorChanged(e:SensorEvent) {
        val v=e.values
        if(!registered || !v[0].isFinite() || !v[1].isFinite() || !v[2].isFinite()) return
        if(e.sensor.type==Sensor.TYPE_ACCELEROMETER) {
            val dt=(e.timestamp-last)*1e-9f
            val alpha=if(last==0L || dt !in 0f..0.5f) 1f else 1f-exp(-dt/0.22f)
            var sum=0f
            for(i in 0..2) {
                gravity[i]+=alpha*(v[i]-gravity[i])
                val d=v[i]-gravity[i]
                sum+=d*d
            }
            acceleration=sqrt(sum)
            if (trackRoll || measuring) {
                // Com a tela deitada na mesa a gravidade não define um ângulo de rolagem.
                val projected = hypot(gravity[0], gravity[1]) > 1f
                gate = projected && PlusMath.gate(gate, acceleration)
                if (projected) thetaRaw = atan2(gravity[0], gravity[1])
                if (measuring) {
                    if (!gate) levelValid = false
                    else {
                        levelSin += sin(thetaRaw.toDouble())
                        levelCos += cos(thetaRaw.toDouble())
                        levelCount++
                    }
                }
            } else gate = false
            last=e.timestamp
            shakeAt=last
        } else {
            angularSpeed=sqrt(v[0]*v[0]+v[1]*v[1]+v[2]*v[2])
            spinAt=e.timestamp
        }
    }
}

// Quatro amostras por célula reduzem cintilação e falsos deslocamentos em texturas finas.
internal const val STEADY_SAMPLE = """
#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 vUv;
uniform samplerExternalOES uTex;
uniform mat4 uTexMat;
vec3 readAt(vec2 delta) {
    vec2 uv = vUv + delta * vec2(0.25/90.0,0.25/160.0);
    return texture2D(uTex,(uTexMat * vec4(uv,0.0,1.0)).xy).rgb;
}
void main(){
    vec3 c = readAt(vec2(-1.,-1.)) + readAt(vec2(1.,-1.))
           + readAt(vec2(-1.,1.)) + readAt(vec2(1.,1.));
    gl_FragColor = vec4(0.25*c,1.);
}
"""

internal class SteadyGl(context: Context) {
    private var sampler:FilmProgram?=null
    private var triedSampler=false
    // Private RGBA8 target. No resolve/read of the phone's window buffer on tile GPUs.
    private val fbo = IntArray(1)
    private val color = IntArray(1)
    private var triedTarget=false
    private fun deleteTarget() {
        if (fbo[0]!=0) GLES20.glDeleteFramebuffers(1,fbo,0)
        if (color[0]!=0) GLES20.glDeleteRenderbuffers(1,color,0)
        fbo[0]=0; color[0]=0
    }
    private fun bindTarget() {
        if (!triedTarget) {
            triedTarget=true
            GLES20.glGenFramebuffers(1,fbo,0)
            GLES20.glGenRenderbuffers(1,color,0)
            if (fbo[0]!=0 && color[0]!=0) {
                GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER,color[0])
                GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER,0x8058,90,160) // RGBA8_OES
                GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER,0)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0])
                GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,
                    GLES20.GL_RENDERBUFFER,color[0])
                val status=GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                if (GLES20.glGetError()==GLES20.GL_NO_ERROR && status==GLES20.GL_FRAMEBUFFER_COMPLETE) return
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0)
            deleteTarget()
            // Unsupported RGBA8: fall back to the original window path.
            repeat(8) { if (GLES20.glGetError()==GLES20.GL_NO_ERROR) return }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0])
    }

    val level get()=mode
    val enabled get()=mode!=0
    @Volatile private var readMs=0f
    @Volatile private var observed=0f
    @Volatile private var offset=0f
    @Volatile private var isolated=false
    private var period=0f
    private var periodCount=0

    fun releaseGl() {
        deleteTarget()
        triedTarget=false
        sampler?.release()
        sampler=null
        triedSampler=false
        reset()
    }
    private val version by lazy { if (NativeCore.available) try { NativeCore.steadyVersion() } catch (_:UnsatisfiedLinkError){0} else 0 }
    val full get() = version >= 2
    private val sensors=SteadySensors(context)
    @Volatile var calibrator: SteadyCalibration.Run? = null
    @Volatile var horizonOffset = 0f
    var horizonEnabled: Boolean
        get() = sensors.trackRoll
        set(value) { sensors.trackRoll = value }
    private var horizonBlend = 0f
    private var horizonAngle = 0f
    private var horizonLook = 0f
    private var horizonPrevious = 0f
    private var horizonScale = 1f
    fun hasAccelerometer() = sensors.hasAccelerometer()
    fun measureLevel() = sensors.measureLevel()
    fun measuredLevel() = sensors.measuredLevel()
    fun stopLevel() = sensors.stopLevel()
    fun residualNow() = hypot(memory.state[14], memory.state[15])
    private fun resetHorizon() {
        horizonBlend = 0f
        horizonAngle = 0f
        horizonLook = 0f
        horizonPrevious = 0f
        horizonScale = 1f
    }
    private fun updateHorizon(dt: Float, now: Long) {
        if (dt == 0f) resetHorizon()
        if (!horizonEnabled || !full) {
            if (horizonBlend != 0f) resetHorizon()
            return
        }
        horizonBlend = PlusMath.blend(horizonBlend, sensors.horizonGate(now), dt)
        horizonLook = horizonPrevious
        horizonPrevious = horizonAngle
        horizonAngle = if (horizonBlend > 0.001f)
            PlusMath.roll(sensors.horizonTheta(), horizonOffset, horizonBlend) else 0f
    }
    // Orçamento de pixels só do visor (nunca da câmera nem do encoder). Começa no tamanho pleno e só desce se o Steady
    // processa bem menos quadros do que a câmera entrega (carga medida, não suposta).
    private val budgets=intArrayOf(540*960,432*768,360*640)
    @Volatile private var extraLevel=0
    private var slowWindows=0
    private var fastWindows=0
    val displayLevel get()=extraLevel.coerceIn(0,budgets.lastIndex)
    val displayBudget get()=budgets[displayLevel]
    // Cinema+: quadros que o gravador segura para olhar o futuro. 0 em qualquer outro modo ou sem a biblioteca v3.
    val lookSupported get() = version >= 3
    val lookFrames get()=if(mode==4 && lookSupported) LOOK_FRAMES else 0
    // Zona morta e gelatina (steadyTune) exigem a biblioteca v4. `tuneTag` entra na linha `# inicio` do log.
    val tuneSupported get() = version >= 4
    @Volatile var tuneTag=""
    val pipeSlots get()=if(lookFrames>0) lookFrames+3 else 2
    /** O FilmGl liga enquanto grava no caminho simples (sem look nem K-log). */
    @Volatile var lookActive=false
    @Volatile var lookReady=false
        private set
    private var lookWasActive=false
    private var strikes=0
    private fun adapt() {
        val camera=sensorFps
        // Câmera lenta (pouca luz) não é culpa do visor: só reage quando ela entrega ritmo normal.
        if(camera<24f) { slowWindows=0; fastWindows=0; return }
        if(observed<0.88f*camera) { slowWindows++; fastWindows=0 }
        else if(observed>=0.97f*camera) { fastWindows++; slowWindows=0 }
        else { slowWindows=0; fastWindows=0 }
        if(slowWindows>=3 && extraLevel<budgets.lastIndex) { extraLevel++; slowWindows=0 }
        else if(fastWindows>=9 && extraLevel>0) { extraLevel--; fastWindows=0 }
    }
    // Um passe com erro reinicia o rastreio com o recorte central neutro em vez de desistir.
    private fun softReset(b:Buffers,tex:FloatArray,level:Int) {
        previousTime=0L
        val z=when(level){1->1.06f;2,4->1.11f;else->if(full)1.16f else 1.17f}
        b.state.fill(0f); b.state[10]=1f/z; b.state[13]=1f/z
        compose(b,tex)
    }
    @Volatile private var mode=0
    @Volatile var failed=false
        private set
    private var previousMode=0
    private var previousTime=0L
    private var previousAspect=0f
    private val memory by lazy { Buffers() }
    private class Buffers {
        var previous=ByteBuffer.allocateDirect(90*160*4)
        var current=ByteBuffer.allocateDirect(90*160*4)
        val state=FloatArray(16)
        val uv=FloatArray(16)
        val rot=FloatArray(16)
        val tmp=FloatArray(16)
        val combined=FloatArray(16)
        var oldY=ByteArray(45*80)
        var newY=ByteArray(45*80)
        val pose=FloatArray(4)
        val look=FloatArray(LOOK_LEN)
        val lookM=FloatArray(6)
    }
    @Volatile var confidence=0f
        private set
    @Volatile var zoom=1f
        private set
    @Volatile var costMs=0f
        private set
    fun configure(level:Int,resumed:Boolean) {
        mode=level
        sensors.enable(level>0 && resumed && full)
    }
    fun reset() { resetHorizon(); resetOutput(); misses=0; previousTime=0; previousMode=0; failed=false; observed=0f; period=0f; periodCount=0
        extraLevel=0; slowWindows=0; fastWindows=0; strikes=0 }
    // Usado tanto em Guias como no painel de gravação. A porcentagem não
    // entra na string de formato. Os detalhes de cada etapa ficam no TXT.
    fun stats(compact: Boolean = false): String {
        val active = mode
        if (active == 0) return ""
        if (failed) return "\nSteady indisponível"
        val name = steadyLabels.getOrNull(active) ?: return "\nSteady indisponível"
        val q = confidence
        val confidenceText = if (q.isFinite()) "${(q.coerceIn(0f, 1f) * 100).roundToInt()}%" else "—"
        fun metric(x: Float, two: Boolean = false) = when {
            !x.isFinite() -> "—"
            two -> "%.2f".format(x)
            else -> "%.1f".format(x)
        }
        val head = "\nSteady $name · v$version · $confidenceText · ${metric(zoom, true)}×"
        if (compact) return head
        val path = if (async) "PBO $misses" else if (isolated) "FBO" else "tela"
        val output = encodedFps
        return head + "\n${if (full) "LK" else "Leve"} · ${metric(observed)} fps · ${metric(costMs)} ms · $path" +
            "\nLeitura ${metric(readMs)} ms · Δ ${metric(offset,true)}%" +
            "\nSensor ${metric(sensorFps)} fps" +
            if (output.isFinite() && output > 0f) " · Envio ${metric(output)} fps" else ""
    }
    // Older packaged ABIs expose only the original Rust rigid registration.
    private fun lite(b:Buffers,dt:Float,level:Int) {
        for(j in b.newY.indices) {
            val i=((j/45)*180+(j%45)*2)*4
            b.newY[j]=((54*(b.current.get(i).toInt() and 255)+183*(b.current.get(i+1).toInt() and 255)+
                19*(b.current.get(i+2).toInt() and 255)) shr 8).toByte()
        }
        val s=b.state
        val ok=dt>0 && NativeCore.tryMotion { NativeCore.motionEstimate(b.oldY,b.newY,45,80,b.pose) }
        check(dt==0f || ok)
        val q=if(ok) (1f-b.pose[3]/40f).coerceIn(0f,1f) else 0f
        val z=when(level){1->1.06f;2,4->1.11f;else->1.17f}
        val bound=0.499f-0.5f/z
        val damp=when(level){1->10f;2,4->5.4f;else->3.6f}
        val gain=((q-0.22f)/0.38f).coerceIn(0f,1f)
        for(i in 0..1) {
            val d=if(ok) b.pose[i]*gain/(if(i==0)45f else 80f) else 0f
            val err=s[i]+d
            val edge=((abs(err)/bound-0.5f)*2f).coerceIn(0f,1f)
            val rate=damp+edge*edge*20f
            val h=exp(-dt*rate)
            val drift=rate*err-s[3+i]
            s[i]=((err+dt*drift)*h).coerceIn(-bound,bound)
            s[3+i]=((s[3+i]+rate*dt*drift)*h).coerceIn(-2f,2f)
        }
        s[8]=z;s[9]=q;s[10]=1f/z;s[13]=1f/z;s[14]=s[0];s[15]=s[1]
        val tmp=b.oldY;b.oldY=b.newY;b.newY=tmp
    }

    fun readTarget()=memory.current
    private fun project(b: Buffers, tex: FloatArray, angle: Float) {
        val uv = b.uv
        val applied = if (angle != 0f && previousAspect > 0f) {
            Matrix.setIdentityM(b.rot, 0)
            PlusMath.rotation(b.rot, angle, previousAspect)
            Matrix.multiplyMM(b.tmp, 0, b.rot, 0, uv, 0)
            horizonScale = PlusMath.fit(b.tmp)
            b.tmp
        } else {
            horizonScale = 1f
            uv
        }
        Matrix.multiplyMM(b.combined, 0, tex, 0, applied, 0)
        b.combined.copyInto(tex)
    }
    private fun compose(b:Buffers,tex:FloatArray) {
        val s=b.state
            val m=b.uv
            Matrix.setIdentityM(m,0)
            m[0]=s[10];m[1]=s[11];m[4]=s[12];m[5]=s[13]
            m[12]=0.5f+s[14]-0.5f*(m[0]+m[4])
            m[13]=0.5f+s[15]-0.5f*(m[1]+m[5])
            project(b, tex, horizonAngle)
    }

    /** Cinema+: aplica sobre `tex` (matriz do quadro antigo) o recorte antecipado calculado para ele. */
    fun composeLook(tex:FloatArray) {
        val b=memory
        val s=b.lookM
        val m=b.uv
        Matrix.setIdentityM(m,0)
        m[0]=s[0];m[1]=s[1];m[4]=s[2];m[5]=s[3]
        m[12]=0.5f+s[4]-0.5f*(m[0]+m[4])
        m[13]=0.5f+s[5]-0.5f*(m[1]+m[5])
        project(b, tex, horizonLook)
    }

    private fun sample(copy:FilmProgram,tex:FloatArray) {
            GLES20.glViewport(0,0,90,160)
            if (!triedSampler) {
                triedSampler=true
                sampler=runCatching { FilmProgram(true,0,customFragment=STEADY_SAMPLE) }.getOrNull()
            }
            bindTarget()
            isolated=fbo[0]!=0
            (sampler ?: copy).drawCopy(tex)
    }
    fun enqueue(pipe:SteadyPipe,copy:FilmProgram,tex:FloatArray,time:Long,w:Int,h:Int) {
        val start=SystemClock.elapsedRealtimeNanos()
        try {
            sample(copy,tex)
            check(isolated)
            pipe.submit(copy,tex,time)
            enqueueMs=(SystemClock.elapsedRealtimeNanos()-start)*1e-6f
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0)
            GLES20.glViewport(0,0,w,h)
        }
    }

    private var enqueueMs=0f
    @Volatile private var misses=0
    @Volatile private var async=false
    @Volatile private var encodedFps=0f
    private var encStart=0L
    @Volatile private var sensorFps=0f
    // Only the camera callback thread touches the measurement window.
    private var sensorSession=0
    private var sensorStart=0L
    private var sensorCount=0
    fun captured(session:Any,time:Long) {
        val key=System.identityHashCode(session)
        if(sensorSession!=key || time<=sensorStart || time-sensorStart>3_000_000_000L) {
            sensorSession=key
            sensorStart=time; sensorCount=0; sensorFps=0f
            return
        }
        sensorCount++
        val elapsed=time-sensorStart
        if(elapsed>=800_000_000L) {
            sensorFps=sensorCount*1e9f/elapsed
            sensorStart=time; sensorCount=0
        }
    }
    private var encCount=0
    fun resetOutput() {encStart=0L;encCount=0;encodedFps=0f;lookWasActive=false}
    fun sent(time:Long) {
        if(encStart==0L || time<=encStart) {encStart=time;encCount=0;return}
        encCount++
        val elapsed=time-encStart
        if(elapsed>=800_000_000L) {
            encodedFps=encCount*1e9f/elapsed
            encStart=time;encCount=0
        }
    }

    // Runs exclusively on the EGL thread before either full-size pass.
    fun apply(copy:FilmProgram,tex:FloatArray,time:Long,w:Int,h:Int,iw:Int,ih:Int,buffered:Boolean=false,pixels:ByteBuffer?=null,mapMs:Float=0f) {
        async=buffered
        lookReady=false
        val level=mode
        if(level==0) {previousTime=0;previousMode=0;failed=false;return}
        if (failed || iw<=0 || ih<=0) return
        if (w<90 || h<160) { previousTime=0L;lookWasActive=false;return }
        val b=memory
        val start=SystemClock.elapsedRealtimeNanos()
        val aspect=if(abs(tex[0])<0.5f) ih.toFloat()/iw else iw.toFloat()/ih
        var dt=(time-previousTime)*1e-9f
        if(previousMode!=level || previousTime==0L || dt<=0 || dt>0.18f || aspect!=previousAspect){
            dt=0f;b.state.fill(0f)
        }
        try {
            if(buffered) {
                if(pixels==null) {
                    misses++
                    lookWasActive=false // um quadro sem medição quebra o pareamento do anel do gravador
                    if(previousTime!=0L && time-previousTime in 1L..120000000L && previousMode==level && previousAspect==aspect) {
                        compose(b,tex)
                    } else {
                        previousTime=0L
                        val z=when(level){1->1.06f;2,4->1.11f;else->if(full)1.16f else 1.17f}
                        b.state.fill(0f); b.state[10]=1f/z; b.state[13]=1f/z
                        compose(b,tex)
                    }
                    return
                }
                check(pixels===b.current)
            } else {
                sample(copy,tex)
                b.current.clear()
                GLES20.glReadPixels(0,0,90,160,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,b.current)
                check(GLES20.glGetError()==GLES20.GL_NO_ERROR)
            }
            b.current.rewind()
            val collecting = calibrator
            collecting?.onFrame(b.current, dt, time)
            if (horizonEnabled || horizonBlend != 0f) updateHorizon(dt, start)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0)
            val io=if(buffered) enqueueMs+mapMs else 0f
            val read=(SystemClock.elapsedRealtimeNanos()-start)*1e-6f+io
            readMs=if(dt==0f) read else readMs*0.90f+read*0.10f
            if (dt==0f) {period=0f;periodCount=0;observed=0f}
            else {
                period+=dt;periodCount++
                if(period>=0.6f) {
                    observed=periodCount/period
                    period=0f;periodCount=0
                    adapt()
                }
            }
            if(full) {
                if(lookActive && lookFrames>0) {
                    if(!lookWasActive) b.look.fill(0f)
                    val r=NativeCore.steadyStepLA(b.previous,b.current,b.state,aspect,dt,level,sensors.shake(start),sensors.spin(start),b.look,lookFrames,b.lookM)
                    check(r!=0)
                    lookReady=r==2
                    lookWasActive=true
                } else {
                    lookWasActive=false
                    check(NativeCore.steadyStep(b.previous,b.current,b.state,aspect,dt,level,sensors.shake(start),sensors.spin(start)))
                }
            } else lite(b,dt,level)
            val s=b.state
            collecting?.onStep(time, residualNow())
            previousAspect=aspect
            compose(b,tex)
            previousTime=time;previousMode=level
            val tmp=b.previous;b.previous=b.current;b.current=tmp
            confidence=s[9];zoom=s[8]*horizonScale;offset=100f*hypot(s[14],s[15])
            val ms=(SystemClock.elapsedRealtimeNanos()-start)*1e-6f+io
            costMs=if(dt==0f) ms else costMs*0.90f+ms*0.10f
            strikes=0
        } catch(e:UnsatisfiedLinkError) {
            failed=true

        } catch(e:RuntimeException) {
            // Um quadro ruim (soluço da GPU, cerca atrasada, recusa do JNI) não encerra a estabilização da sessão.

            if(++strikes>=3) failed=true else softReset(b,tex,level)
        } finally { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0); GLES20.glViewport(0,0,w,h) }
    }
}
