package com.example.procam

import android.view.View
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.app.AlertDialog

internal fun MainActivity.kitsuOpen() = sheetOpen && dockShortcut == R.id.secKitsu

internal fun MainActivity.refreshKitsuPanel() {
    val open = kitsuOpen()
    findViewById<android.widget.TextView>(R.id.btnKitsu).apply { isSelected = open; displayText = if (open) "KITSU ▴" else "KITSU ▾" }
    fun show(id: Int, enabled: Boolean) {
        findViewById<View>(id).visibility = if (open && enabled) View.VISIBLE else View.GONE
    }
    show(R.id.kncsCard,kncs.enabled)
    if(open && kncs.enabled) refreshKncsCard()
    else clearKncsCompare()
    show(R.id.steadyCard, steadyEnabled)
    show(R.id.selfieCard, selfie.enabled)
    show(R.id.selfieLegacy, selfie.classic)
}

internal fun MainActivity.setupKitsuPanel() {
    findViewById<View>(R.id.btnKitsu).setOnClickListener {
        if (!recording && !clipSaving) toggleSettingsSheet(R.id.secKitsu)
    }
    fun bind(id: Int, current: () -> Boolean, change: (Boolean) -> Unit) {
        val sw = findViewById<Switch>(id)
        sw.isChecked = current()
        (sw.parent as View).setOnClickListener { if (sw.isEnabled) sw.performClick() }
        sw.setOnCheckedChangeListener { _, on ->
            if (on == current()) return@setOnCheckedChangeListener
            if (!kitsuOpen() || (kLogReady && klog.busy) || settingsLocked || recording || clipSaving || countdownRunning ||
                photoBusy || selfie.processing || pendingJobs.get() > 0) {
                sw.isChecked = current()
                if (kitsuOpen()) toast(if (settingsLocked) "Desbloqueie os ajustes" else "Aguarde o fim da captura")
                return@setOnCheckedChangeListener
            }
            change(on)
            // Mantém os ajustes recém-abertos ao alcance do polegar.
            if (on && id != R.id.switchKncs && steadyEnabled && selfie.enabled) {
                if (id == R.id.switchSelfie) findViewById<View>(R.id.steadyCard).bringToFront()
                else {
                    findViewById<View>(R.id.selfieCard).bringToFront()
                    findViewById<View>(R.id.selfieLegacy).bringToFront()
                }
            }
            applySheet()
            refreshChrome()
            val scroll=findViewById<ScrollView>(R.id.contentScroll)
            scroll.scrollTo(0,0)
            if(on && id==R.id.switchKncs) scroll.post {
                if(kitsuOpen() && kncs.enabled) {
                    val row=sw.parent as View
                    val top=sw.top+row.top+(row.parent as View).top
                    scroll.smoothScrollTo(0,top.coerceAtLeast(0))
                }
            }
        }
    }
    setupKncsControls()
    bind(R.id.switchKncs, {kncs.enabled}) { setKncsConfig(kncs.copy(enabled=it)) }
    bind(R.id.switchSelfie, { selfie.enabled }) { selfie.setFeature(it) }
    bind(R.id.switchSteady, { steadyEnabled }) { on ->
        steadyEnabled = on
        if (!on) {
            calibration.cancel(false)
            postProfile.clearForSteady()
            swOis.isChecked = false
        }
        steadyMode = if (on) 1 else 0
        videoStab.save(StabChoice.OFF)
        videoStab.clear()
        refreshFilmUi()
        updateLabels()
        if (isCharsReady) {
            if (isPhotoMode()) updateRepeating() else reconfigureCapture(true)
        }
    }
}

private fun MainActivity.refreshKncsCard() {
    findViewById<TextView>(R.id.kncsTone).displayText="Curva SDR   ·   "+Kncs.curves[kncs.curve]
    findViewById<TextView>(R.id.kncsInput).displayText="LUT   ·   "+Kncs.inputs[kncs.input]
    findViewById<TextView>(R.id.kncsLog).displayText="Curva Log   ·   "+kncs.logName
    val compare=findViewById<Switch>(R.id.kncsCompare)
    val faithful=kncs.faithful && filmPreviewActive() && film.params?.importedCube==true
    compare.isEnabled=kncsActive && !faithful && !recording && !clipSaving
    if (!compare.isEnabled) clearKncsCompare()
    findViewById<TextView>(R.id.kncsNote).displayText=when {
        !kncsActive -> "Em pausa no HDR. Volte ao SDR para usar o KNCS."
        faithful -> "A fidelidade à LUT importada ignora a cor KNCS. Desative a fidelidade para comparar."
        compare.isChecked && kLogReady && klog.active ->
            "Esquerda sem matriz • Direita com KNCS. Os dois lados usam "+kncs.logName+"."
        compare.isChecked -> "Esquerda sem KNCS • Direita com "+Kncs.curves[kncs.curve]+". Só no visor."
        kLogReady && klog.active -> "Gravação em "+kncs.logName+". A curva SDR fica em espera."
        kncs.curve==0 -> "K-Natural ajusta o contraste e a cor no visor, nas fotos e no vídeo SDR. Para gravar em Log, use a aba Cor."
        else -> "A curva SDR vale para fotos e vídeos. Para gravar em Log, ative K-Log na aba Cor."
    }
}

private fun MainActivity.canSetKncs() = kitsuOpen() && !settingsLocked && !recording &&
    !clipSaving && !countdownRunning && !photoBusy && !selfie.processing &&
    pendingJobs.get()==0 && !(kLogReady && klog.busy) && !DeviceProfile.safeMode

private fun MainActivity.setKncsConfig(next:Kncs) {
    if (!canSetKncs() || next==kncs) {
        findViewById<Switch>(R.id.switchKncs).isChecked=kncs.enabled
        findViewById<Switch>(R.id.kncsFaith).isChecked=kncs.faithful
        return
    }
    val was=kncsActive
    kncs=next
    refreshFilmUi()
    applyLupa()
    refreshKncsCard()
    if (isCharsReady && was!=kncsActive) reconfigureCapture(true)
}

internal fun MainActivity.clearKncsCompare() {
    if (isFilmReady) film.compareKncs=false
    findViewById<Switch>(R.id.kncsCompare)?.isChecked=false
}

private fun MainActivity.setupKncsControls() {
    findViewById<Switch>(R.id.kncsCompare).setOnCheckedChangeListener { sw,checked ->
        if (checked && (!canSetKncs() || !kncsActive || !sw.isEnabled)) {
            sw.isChecked=false
            return@setOnCheckedChangeListener
        }
        film.compareKncs=checked
        if (kitsuOpen() && kncs.enabled) refreshKncsCard()
    }
    findViewById<Switch>(R.id.switchKncs).isEnabled=!DeviceProfile.safeMode
    val faith=findViewById<Switch>(R.id.kncsFaith)
    faith.isChecked=kncs.faithful
    faith.setOnCheckedChangeListener { _,v ->
        if(v!=kncs.faithful) setKncsConfig(kncs.copy(faithful=v))
    }
    fun menu(id:Int,title:String,items:List<String>,index:()->Int,change:(Int)->Kncs) {
        findViewById<View>(id).setOnClickListener {
            if(!kncs.enabled || !canSetKncs()) return@setOnClickListener
            AlertDialog.Builder(this).setUiTitle(title)
                .setUiSingleChoiceItems(items.toTypedArray(),index()) { d,i ->
                    if(kncs.enabled) setKncsConfig(change(i))
                    d.dismiss()
                }.setUiNegativeButton("Cancelar",null).show()
        }
    }
    menu(R.id.kncsTone,"Curva para foto e vídeo SDR",listOf(
        "K-Natural · cor adaptativa","K-Film · preto elevado","K-Soft · suave",
        "K-Dense · contraste e cor","K-Linear · sem curva tonal"),{kncs.curve}) { kncs.copy(curve=it) }
    menu(R.id.kncsLog,"Codificação ao ativar K-Log",listOf("K-Log · original","K-Log 2 · experimental"),
        {if(kncs.log2) 1 else 0}) { kncs.copy(log2=it==1) }
    menu(R.id.kncsInput,"LUT importada · entrada e saída",Kncs.inputs,{kncs.input}) { kncs.copy(input=it) }
}
