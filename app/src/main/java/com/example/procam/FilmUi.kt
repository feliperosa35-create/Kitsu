package com.example.procam

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/**
 * Painel da aba Analógico: três categorias (câmera, lente, filme) com cartões rolantes e um controle de intensidade.
 * Guarda a escolha, mistura corpo + lente + filme em [FilmParams] e entrega ao [FilmView] (preview) e à revelação da foto.
 */
/** Início do ombro (joelho) quando a cor vem de uma LUT importada. */
private const val IMPORTED_KNEE = 0.80f
/** Força das regras do Adaptativo (AdaptiveGrade): 0 = neutro, 1 = regras inteiras. */
private const val ADAPT_STRENGTH = 0.8f

class FilmPanel(
    private val act: Activity,
    private val film: FilmView,
    private val onLensPicked: (FilmLens) -> Unit
) {
    private val prefs = act.getSharedPreferences("film", Context.MODE_PRIVATE)
    private val root: View? = act.findViewById(R.id.analogPanel)
    private val cats: LinearLayout? = act.findViewById(R.id.analogCats)
    private val items: LinearLayout? = act.findViewById(R.id.analogItems)
    private val scroll: HorizontalScrollView? = act.findViewById(R.id.analogScroll)
    private val seek: SeekBar? = act.findViewById(R.id.analogIntensity)
    private val seekLabel: TextView? = act.findViewById(R.id.analogIntensityLabel)
    private val adaptBtn: TextView? = act.findViewById(R.id.analogAdapt)
    init {
        ApplyStore.migrateFilmNames(act, FilmCinemaLooks.previousNames)
        // catálogo novo: 5 looks no começo, os 31 antigos logo depois; os removidos viram "sem filme"
        if (!prefs.getBoolean("catalog36", false)) {
            val e = prefs.edit().putBoolean("catalog36", true)
            if (prefs.contains("film")) {
                val before = prefs.getInt("gradedCount", if (prefs.getBoolean("gradedFilms", false)) 13 else 0)
                var old = prefs.getInt("film", -1)
                if (before < 51 && old >= before) old += 51 - before
                e.putInt("film", if (old in 0..30) old + 5 else -1)
            }
            e.apply()
        }
    }

    /** -1 = desligado (neutro) */
    var bodyIdx = prefs.getInt("body", -1).coerceIn(-1, FilmCatalog.bodies.lastIndex)
        private set
    var lensIdx = -1 // simulação de lentes removida
        private set
    var filmIdx = prefs.getInt("film", -1).coerceIn(-1, FilmCatalog.films.lastIndex)
        private set
    var frameIdx = prefs.getInt("frame", 0).coerceIn(0, FilmCatalog.frames.lastIndex)
        private set
    var fxIdx = 0.also { if (prefs.getInt("fx",0)!=0) prefs.edit().putInt("fx",0).apply() }
        private set
    var fpsIdx = prefs.getInt("fps", 1).coerceIn(0, FilmCatalog.fpsOptions.lastIndex)
        private set
    var intensity = prefs.getFloat("intensity", 1f).coerceIn(0f, 1f)
        private set
    /** Muda a cada foto: define onde cai o vazamento de luz e a poeira daquele "fotograma". */
    var frameSeed = newSeed()
        private set

    /** Aba Vídeo: o look só vale na gravação quando está ligado (botão FILME). */
    var videoOn = prefs.getBoolean("videoOn", false)
        private set
    val panelView: View? get() = root

    fun toggleVideo(): Boolean {
        videoOn = !videoOn
        prefs.edit().putBoolean("videoOn", videoOn).apply()
        return videoOn
    }

    /** Aba Analógico: o obturador faz foto (false) ou grava vídeo (true). */
    var kindVideo = prefs.getBoolean("kindVideo", false)
        private set
    fun setKind(video: Boolean) {
        if (kindVideo == video) return
        kindVideo = video
        prefs.edit().putBoolean("kindVideo", video).apply()
    }

    private var cat = 2
    internal val templateCategory get() = cat == 4
    fun resetCategory() { cat = 2 }
    val usingLut get() = !retinal && (lutName != null || editor.active)

    private fun openLibrary() {
        val a = act as? MainActivity ?: return
        if (a.recording) return
        cat = 7
        a.disableAnalog(browse = true)
        refreshCats()
        refreshItems()
    }

    // Aplicar uma tabela não deve somar moldura, lente, cadência ou filme anteriores.
    private fun useLut() {
        val a = act as? MainActivity ?: return
        if (a.recording) return
        setRetinal(false)
        filmIdx = -1
        lensIdx = -1
        bodyIdx = -1
        frameIdx = 0
        fxIdx = 0
        fpsIdx = 1
        prefs.edit().putInt("film",-1).putInt("lens",-1).putInt("body",-1)
            .putInt("frame",0).putInt("fx",0).putInt("fps",1).apply()
        cat = 7
        a.selectMode(MainActivity.MODE_ANALOG, analogVideo = !a.isPhotoMode())
    }

    private val catNames = listOf("Câmera", "Lente", "Filme", "Moldura", "Template", "FPS", "Cor", "Meu LUT", "Aplicação", "Qualidade LUT")
    private val catOrder = intArrayOf(2, 1, 6, 7, 8, 0, 3, 4, 9, 5)
    private val strip = FilmStrip(scroll, items)
    internal fun pauseStrip() { adaptRevision++; strip.show(false) }
    internal fun resumeStrip() = strip.show(root?.visibility == View.VISIBLE)


    /** Texto do modo ajuda para a categoria aberta no painel Analógico. */
    private fun categoryHelp(index: Int): Pair<String, String> = when (index) {
        0 -> "Câmera (analógico)" to "Escolhe o corpo de câmera simulado: muda vinheta, brilho e o caráter geral da imagem. Toque no item ligado de novo para desligar."
        1 -> "Lente (analógico)" to "Escolhe a lente simulada: altera nitidez, brilho nas luzes (halação) e distorção nos cantos. Algumas pedem a câmera ultra grande-angular."
        2 -> "Filme (analógico)" to "Define cor, contraste e grão do visual de filme (dezenas de filmes e looks). ‘+ LUT’ importa um arquivo .cube pela aba Meu LUT. Vale na foto e no vídeo; segure o cartão de uma LUT para removê-la."
        3 -> "Moldura (analógico)" to "Borda de Instantânea clássica, instantânea compacta, quadrado e outras. Na foto, o arquivo sai com a moldura; no vídeo ela aparece centralizada na tela."
        4 -> "Template (analógico)" to "Escolha uma predefinição ou monte seus próprios quadros no modo Livre; fotografe e exporte a composição."
        6 -> "Cor" to "Abre os ajustes de cor, balanço de branco e perfis."
        7 -> "Meu LUT" to "Desliga o Analógico. Escolha uma LUT, edite a cor ou abra o K-Log. Segure uma LUT para removê-la."
        8 -> "Aplicação" to "Controle a força da LUT nas sombras e altas luzes e a proteção de pele."
        9 -> "Qualidade LUT" to if (film.videoLutModes.contains(VideoLutMode.BETA_SPECIALIZED))
            "Use Beta Especializado para maior precisão de cor ou Leve para priorizar a fluidez. Altere antes de gravar."
            else "Escolha Leve para priorizar a fluidez ou Qualidade para mais precisão de cor, grão e detalhe. Altere antes de gravar."
        else -> "FPS do vídeo (analógico)" to "Grava com menos quadros por segundo (por exemplo 18, como no 8 mm vintage). Só vale com o filme ligado e abaixo do fps do app."
    }

    val lens: FilmLens get() = FilmCatalog.noLens

    private fun newSeed() = (1 + java.util.Random().nextInt(9000)).toFloat()
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun color(id: Int) = act.resources.getColor(id, act.theme)

    /** LUT importada em uso (null = um dos filmes do catálogo). Quando existe, a cor vem toda dela. */
    var lutName: String? = prefs.getString("lut", null)
        private set
    private var selectedCube: Lut? = null
    private val selectedLut get() = selectedCube?.takeIf { it.name == lutName }
    private val documents = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var selectionRevision = 0
    private var released = false
    var onImportLut: (() -> Unit)? = null

    private val editor = LutEditor(act,film) { push() }
    internal fun lutDocument(code:Int,uri:Uri?) = editor.document(code,uri)
    internal fun releaseEditor() { released=true; documents.shutdown(); retinalWorker.shutdown(); film.removeCallbacks(updateRetinal); adaptRevision++; adaptHandler.removeCallbacks(adaptTick); adaptWorker.shutdownNow(); strip.dispose(); retinalDialog?.dismiss();editor.release() }
    private var retinal=prefs.getBoolean("retinalFilm",false) && !editor.active
    private var rec709=prefs.getBoolean("retinal709",false)
    private var retinalDialog:android.app.Dialog?=null
    private var lastKey:Pair<RetinalTuning,Boolean>?=null
    private var cached:Lut?=null
    private val retinalWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var retinalBusy = false
    private fun prepareRetinal(key: Pair<RetinalTuning,Boolean>, edge: Int) {
        if (retinalBusy || released) return
        retinalBusy = true
        retinalWorker.execute {
            val result = RetinalFilm.bake(key.first,key.second,edge)
            act.runOnUiThread {
                retinalBusy = false
                if (!released && retinal) {
                    if (key == lastKey && edge == film.lutEdge) cached = result
                    push() // On a stale result, schedule only the latest request.
                }
            }
        }
    }
    private val updateRetinal=Runnable { if(retinal) push() }
    private val retinalControls by lazy {
        RetinalPanel(act as MainActivity) {
            film.removeCallbacks(updateRetinal)
            film.postOnAnimation(updateRetinal)
        }
    }
    private fun setRetinal(on:Boolean) {
        if(on) { editor.active=false;editor.close() }
        retinal=on
        prefs.edit().putBoolean("retinalFilm",on).apply()
    }
    private fun editRetinal() {
        if(retinalDialog!=null || (act as MainActivity).recording) return
        setRetinal(true)
        push();refreshCats();refreshItems()
        val controls=retinalControls
        val box=LinearLayout(act).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.ice_paper))
        }
        box.addView(android.widget.Switch(act).apply {
            displayText="Retinal  •  Entrada Rec.709 (desligado usa sRGB)"
            setTextColor(color(R.color.ice_ink))
            setPadding(dp(12),dp(10),dp(12),dp(10))
            isChecked=rec709
            setOnCheckedChangeListener { _,on ->
                rec709=on;prefs.edit().putBoolean("retinal709",on).apply();push()
            }
        },-1,-2)
        controls.show(true)
        box.addView(controls.panel,-1,-2)
        val dialog=android.app.Dialog(act)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(android.widget.ScrollView(act).apply { addView(box) })
        dialog.setOnDismissListener {
            controls.show(false)
            box.removeView(controls.panel)
            retinalDialog=null
            film.removeCallbacks(updateRetinal)
            push()
        }
        retinalDialog=dialog
        dialog.show()
        dialog.window?.apply {
            setGravity(Gravity.BOTTOM)
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setLayout(-1,(act.resources.displayMetrics.heightPixels*.46f).toInt())
        }
    }

    fun params(): FilmParams {
        if (editor.active) {
            editor.ensureReady()
            return FilmCatalog.build(
                FilmCatalog.bodies.getOrNull(bodyIdx) ?: FilmCatalog.noBody, lens, editor.stock(),
                FilmCatalog.frames[frameIdx], FilmCatalog.fxs[fxIdx], intensity, frameSeed, editor.lut, film.lutEdge
            ).also { it.pendingRecipe = editor.pendingRecipe() }
        }
        if(retinal) {
            val tuning=retinalControls.snapshot()
            val key=tuning.copy(compare=0) to rec709
            if(lastKey!=key) {
                cached=RetinalFilm.bake(key.first,key.second)
                lastKey=key
            }
            val pending = cached?.size != film.lutEdge
            if (pending) prepareRetinal(key,film.lutEdge)
            return FilmCatalog.build(FilmCatalog.bodies.getOrNull(bodyIdx) ?: FilmCatalog.noBody,
                lens,FilmCatalog.noFilm,FilmCatalog.frames[frameIdx],FilmCatalog.fxs[fxIdx],
                intensity,frameSeed,cached, film.lutEdge).also { it.retinalPreview=tuning.compare; if(pending) it.pendingRetinal=key }
        }
        val lut = selectedLut
        loadApply(lut)
        val p = FilmCatalog.build(
            FilmCatalog.bodies.getOrNull(bodyIdx) ?: FilmCatalog.noBody, lens,
            if (lut != null) FilmCatalog.lutBase else (FilmCatalog.films.getOrNull(filmIdx) ?: FilmCatalog.noFilm),
            FilmCatalog.frames[frameIdx], FilmCatalog.fxs[fxIdx], intensity, frameSeed, lut, film.lutEdge
        )
        p.apply = effectiveApply()
        // LUT importada de cinema já traz o ombro dela: o joelho genérico entra mais tarde (item 5 de MELHORIAS_LUT_CINEMA)
        if (lut != null) { p.knee = IMPORTED_KNEE; p.importedCube = true }
        // a LUT do filme é gerada fora da thread principal; quando fica pronta, o visor é atualizado
        val g = p.grade
        if (p.lut == null && g != null) FilmGrades.request(g,p.lutEdge) {
            act.runOnUiThread {
                if (!released && !act.isDestroyed && !act.isFinishing && film.lutEdge == p.lutEdge &&
                    FilmCatalog.films.getOrNull(filmIdx)?.grade === g && !editor.active && !retinal && lutName == null) push()
            }
        }
        return p
    }

    /** Lê o .cube escolhido, guarda e já seleciona. */
    fun importLut(uri: Uri) {
        if(released) return
        documents.execute {
            try {
                var name = "LUT"
                act.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val size = c.getColumnIndex(OpenableColumns.SIZE)
                    if (c.moveToFirst()) {
                        if (size >= 0 && !c.isNull(size)) CubeParser.checkBytes(c.getLong(size))
                        if (i >= 0) name = c.getString(i) ?: name
                    }
                }
                val lut = act.contentResolver.openInputStream(uri)?.use { LutStore.import(act, name, it) }
                    ?: throw IllegalArgumentException("não consegui abrir o arquivo")
                act.runOnUiThread {
                    if(released) return@runOnUiThread
                    selectionRevision++
                    editor.active = false
                    editor.close()
                    setRetinal(false)
                    selectedCube = lut
                    lutName = lut.name
                    prefs.edit().putString("lut", lut.name).apply()
                    useLut()
                    refreshCats(); push(); refreshItems(true)
                    localizedToast(act, "LUT \"${lut.name}\" aplicada", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                act.runOnUiThread { if (!released) localizedToast(act, "Não consegui ler a LUT: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun askRemoveLut(name: String) {
        android.app.AlertDialog.Builder(act)
            .setUiTitle("Remover LUT?")
            .setUiMessage(name)
            .setUiPositiveButton("Remover") { _, _ ->
                selectionRevision++
                LutStore.remove(act, name)
                if (lutName == name) { selectedCube = null; lutName = null; prefs.edit().remove("lut").apply() }
                push(); refreshItems()
            }
            .setUiNegativeButton("Cancelar", null)
            .show()
    }

    /** Avisa a tela principal quando algo muda (ela ajusta a taxa de quadros). */
    var onPushed: (() -> Unit)? = null

    fun push() { if(released) return; film.params = params(); onPushed?.invoke() }

    // ---- ApplyRecipe: como a LUT é aplicada (por LUT/grade, guardado por nome) ----
    private var applyKey: String? = null
    private var applyCur: ApplyRecipe = ApplyRecipe.NEUTRAL
    private val applyDialog by lazy { ApplyDialog(act, { r -> applyCur = r; push() }, { r -> saveApplyPreset(r) }) }

    // ---- Adaptativo: ajusta COMO a LUT entra (receita) conforme a cena. Mede a imagem que ENTRA na LUT, então não realimenta.
    // Só roda no visor: durante a gravação a sonda não existe e a última receita fica congelada (sem "respiração" no meio do take). ----
    var adaptive = prefs.getBoolean("adaptive", false)
        private set
    private var adaptiveTweak: AdaptiveGrade.Tweak = AdaptiveGrade.Tweak.NEUTRAL
    private val adaptSmoother = AdaptiveSmoother()
    private val adaptHandler = Handler(Looper.getMainLooper())
    private val adaptTick = object : Runnable {
        override fun run() {
            if (!adaptive || act.isFinishing || act.isDestroyed) return
            adaptiveStep()
            adaptHandler.postDelayed(this, 500L)
        }
    }

    /** A receita que vai para o shader: a do usuário vezes o ajuste da cena. */
    private fun effectiveApply(): ApplyRecipe {
        if (!adaptive) return applyCur
        val t = adaptiveTweak
        val b = applyCur
        return ApplyRecipe(b.shadows * t.shadows, b.mids * t.mids, b.highs * t.highs, b.saturation * t.sat,
            maxOf(b.skin, t.skin), b.detail).clamped()
    }

    private val adaptWorker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r,"kitsu-adapt") }
    private var adaptRevision = 0L
    private var adaptBusy = false
    private var samplePixels: IntArray? = null // confined to kitsu-adapt
    private fun adaptiveStep() {
        val activity = act as? MainActivity
        val lut = film.params?.lut ?: return
        if (!film.isShown || !film.cameraAttached || film.encoderAttached || activity?.recording == true || adaptBusy) return
        val revision = adaptRevision
        val filmRevision = film.sampleRevision
        film.sampleFrame(true, 96, background=true) { bmp ->
            if (adaptBusy || revision != adaptRevision || !adaptive || adaptWorker.isShutdown ||
                film.params?.lut !== lut || film.encoderAttached || activity?.recording == true) {
                bmp.recycle()
                return@sampleFrame
            }
            adaptBusy = true
            adaptWorker.execute {
                val st = try {
                    val count = bmp.width * bmp.height
                    val px = samplePixels?.takeIf { it.size == count }
                        ?: IntArray(count).also { samplePixels = it }
                    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    SceneStats.measure(px)
                } catch (_: Exception) { null } finally { bmp.recycle() }
                adaptHandler.post {
                    adaptBusy = false
                    if (st != null && adaptive && revision == adaptRevision && filmRevision == film.sampleRevision && film.params?.lut === lut &&
                        film.cameraAttached && film.isShown && !film.encoderAttached && activity?.recording != true) {
                        val g = activity?.lastGains
                        val bOverR = if (g != null && g.red > 0.01f) g.blue / g.red else 0f
                        val t = adaptSmoother.feed(st, ADAPT_STRENGTH, SystemClock.uptimeMillis(), bOverR)
                        refreshAdaptBtn()
                        if (t != null) { adaptiveTweak = t; push() }
                    }
                }
            }
        }
    }

    fun setAdaptive(on: Boolean) {
        adaptRevision++
        adaptive = on
        prefs.edit().putBoolean("adaptive", on).apply()
        adaptHandler.removeCallbacks(adaptTick)
        adaptSmoother.reset()
        adaptiveTweak = AdaptiveGrade.Tweak.NEUTRAL
        if (on) adaptHandler.post(adaptTick)
        refreshAdaptBtn()
        push()
    }

    private fun refreshAdaptBtn() {
        val st = if (adaptive) adaptSmoother.state().label else ""
        adaptBtn?.displayText = if (st.isEmpty()) "ADAPT" else "ADAPT · $st"
        adaptBtn?.alpha = if (adaptive) 1f else 0.5f
        adaptBtn?.typeface = Typeface.create(Typeface.DEFAULT, if (adaptive) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun currentApplyKey(): String? = lutName ?: FilmCatalog.films.getOrNull(filmIdx)?.takeIf { it.grade != null }?.name
    private fun loadApply(@Suppress("UNUSED_PARAMETER") lut: Lut?) {
        val key = currentApplyKey()
        if (key != applyKey) { applyKey = key; applyCur = ApplyStore.load(act, key) }
    }
    private fun openApply() {
        val key = currentApplyKey() ?: return
        loadApply(null)
        applyDialog.show(key, applyCur)
    }

    /** Assa a LUT base + ajustes em uma tabela nova e a adiciona às LUTs importadas (portável; o original segue editável). */
    private fun saveApplyPreset(r: ApplyRecipe) {
        val base = selectedLut ?: FilmCatalog.films.getOrNull(filmIdx)?.grade?.let { FilmGrades.ready(it,film.lutEdge) }
        if (base == null) { localizedToast(act, "Aguarde a LUT ficar pronta.", Toast.LENGTH_SHORT).show(); return }
        val input = android.widget.EditText(act).apply {
            setText("${currentApplyKey() ?: "LUT"} ajustada"); isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(36))
        }
        android.app.AlertDialog.Builder(act).setUiTitle("Salvar predefinição").setView(input)
            .setUiNegativeButton("Cancelar", null).setUiPositiveButton("Salvar") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setUiPositiveButton
                if (released) return@setUiPositiveButton
                documents.execute {
                    try {
                        val saved = LutStore.save(act,name,base,r)
                        act.runOnUiThread {
                            if(released) return@runOnUiThread
                            selectionRevision++
                            selectedCube = saved
                            ApplyStore.save(act, saved.name, ApplyRecipe.NEUTRAL)
                            lutName = saved.name; prefs.edit().putString("lut", saved.name).apply()
                            applyKey = null; applyDialog.dismiss()
                            push(); refreshCats(); refreshItems()
                            localizedToast(act, "Predefinição salva · ${saved.name}", Toast.LENGTH_LONG).show()
                        }
                    } catch (e: Exception) {
                        act.runOnUiThread { if (!released) localizedToast(act, "Não consegui salvar: ${e.message}", Toast.LENGTH_LONG).show() }
                    }
                }
            }.show()
    }

    /** Quadros por segundo do arquivo: 0 = os do app; valores menores que os da câmera são feitos descartando quadros. */
    fun targetFps(): Int {
        val v = FilmCatalog.fpsOptions[fpsIdx].value
        return if (v < 0) (FilmCatalog.bodies.getOrNull(bodyIdx)?.fps ?: 0) else v
    }

    /** Depois de cada foto: novo fotograma (novo vazamento/poeira), já refletido no preview. */
    fun nextFrame() { frameSeed = newSeed(); push() }

    fun attach() {
        val c = cats ?: return
        c.removeAllViews()
        catOrder.forEach { i ->
            val name = catNames[i]
            val tv = TextView(act).apply {
                displayText = name
                if (i == 1) visibility = View.GONE // aba Lente removida
                textSize = 10.5f
                letterSpacing = 0.03f
                gravity = Gravity.CENTER
                setPadding(dp(6), 0, dp(6), 0)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).also {
                    it.marginStart = dp(1); it.marginEnd = dp(1)
                }
                val (title, body) = categoryHelp(i)
                setHelpTip(title, body, opensControls = true)
                setOnClickListener {
                    when (i) {
                        6 -> (act as? MainActivity)?.toggleSettingsSheet(R.id.secCor)
                        8 -> openApply()
                        7 -> openLibrary()
                        else -> {
                            cat = i
                            val a = act as? MainActivity
                            if (i != 9 && a?.lutBrowsing == true) a.selectMode(MainActivity.MODE_ANALOG, analogVideo = !a.isPhotoMode())
                            refreshCats(); refreshItems()
                        }
                    }
                }
            }
            c.addView(tv)
        }
        seek?.apply {
            max = 100
            progress = (intensity * 100).toInt()
            progressTintList = ColorStateList.valueOf(color(R.color.ice_white))
            thumbTintList = ColorStateList.valueOf(color(R.color.ice_white))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    intensity = p / 100f
                    seekLabel?.displayText = "$p%"
                    push()
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) { prefs.edit().putFloat("intensity", intensity).apply() }
            })
        }
        seekLabel?.displayText = "${(intensity * 100).toInt()}%"
        adaptBtn?.apply {
            setHelpTip("Adaptativo", "Ajusta como a LUT entra conforme a cena: segura as sombras no escuro, protege o branco estourado e a pele. Atua no visor; ao gravar, a última receita fica fixa. Toque longo: Cine Safe (EV -0,3 e balanço de branco travado).")
            setOnClickListener { setAdaptive(!adaptive) }
            // toque longo: preset de captura "Cine Safe" do guia do C65 (EV -0,3 e balanço de branco travado)
            setOnLongClickListener {
                val m = act as? MainActivity
                localizedToast(act, m?.applyCineSafe() ?: "Indisponível aqui.", Toast.LENGTH_LONG).show()
                true
            }
        }
        refreshAdaptBtn()
        if (adaptive) { adaptHandler.removeCallbacks(adaptTick); adaptHandler.post(adaptTick) }
        refreshCats()
        refreshItems()
        // LUTs já importadas ficam em arquivo: lê em segundo plano e atualiza a lista
        val initial = lutName
        documents.execute {
            val restored = LutStore.load(act,initial)
            act.runOnUiThread {
                if(released) return@runOnUiThread
                if (lutName == initial) {
                    selectedCube = restored
                    if (restored == null) lutName = null
                }
                push(); refreshItems()
            }
        }
    }

    fun show(visible: Boolean, fpsTab: Boolean) {
        val wasVisible = root?.visibility == View.VISIBLE
        root?.visibility = if (visible) View.VISIBLE else View.GONE
        // a aba FPS só faz sentido no vídeo
        cats?.getChildAt(catOrder.indexOf(5))?.visibility = if (fpsTab) View.VISIBLE else View.GONE
        if (!fpsTab && cat == 5) { cat = 2; refreshCats(); refreshItems() }
        if (visible && !wasVisible) { push(); refreshCats(); refreshItems() }
        else if (visible && cat == 9) refreshSelection()
        if (!visible && wasVisible) editor.close()
        strip.show(visible)
    }

    // a categoria tem algo ligado? (as abas ligadas ficam mais claras)
    private fun catActive(i: Int) = when (i) {
        0 -> bodyIdx >= 0
        1 -> lensIdx >= 0
        2 -> retinal || (filmIdx >= 0 && lutName == null && !editor.active)
        6 -> false
        7 -> (act as? MainActivity)?.lutBrowsing != true && (lutName != null || editor.active)
        8 -> !applyCur.isNeutral
        9 -> film.videoLutMode.highQuality
        3 -> frameIdx > 0
        4 -> false
        else -> FilmCatalog.fpsOptions[fpsIdx].value != 0
    }

    private val styledCats = java.util.WeakHashMap<TextView,Int>()
    private fun refreshCats() {
        val c = cats ?: return
        for (position in 0 until c.childCount) {
            val tv = c.getChildAt(position) as TextView
            val i = catOrder[position]
            if (i == 8) {
                tv.visibility = if (!retinal && !editor.active && currentApplyKey() != null)
                    View.VISIBLE else View.GONE
            }
            val state = if (i == cat) 2 else if (catActive(i)) 1 else 0
            val old = styledCats.put(tv,state)
            if (old == state) continue
            if (old == null) {
                tv.layoutParams = LinearLayout.LayoutParams(-2, dp(48)).also { it.marginStart = dp(3); it.marginEnd = dp(3) }
                tv.gravity = Gravity.CENTER
                tv.setPadding(dp(8), 0, dp(8), 0)
                tv.textSize = 14f
                tv.setBackgroundResource(R.drawable.tab_bg)
            }
            tv.isSelected = i == cat
            if (i == cat) {
                tv.setTextColor(color(R.color.ice_ink))
                tv.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            } else {
                tv.setTextColor(color(if (catActive(i)) R.color.text_primary else R.color.text_secondary))
                tv.typeface = Typeface.create(Typeface.DEFAULT, if (catActive(i)) Typeface.BOLD else Typeface.NORMAL)
            }
        }
    }

    private var builtCat = -1
    private val cells = LinkedHashMap<Int,View>()
    private var originalCell: View? = null
    private var retinalCell: View? = null
    private var editorCell: View? = null
    private var builtLuts: List<Lut> = emptyList()
    private fun selectedIndex():Int = when (cat) {
        0 -> bodyIdx
        1 -> lensIdx
        2 -> if (retinal || editor.active || lutName != null) -1 else filmIdx + 1
        3 -> frameIdx
        4 -> -1
        9 -> film.videoLutModes.indexOf(film.videoLutMode)
        7 -> if ((act as? MainActivity)?.lutBrowsing == true || retinal || editor.active || lutName == null) -1
            else FilmCatalog.films.size + 1 + LutStore.all().indexOfFirst { it.name == lutName }
        else -> fpsIdx
    }
    private fun markCell(view:View?, selected:Boolean) {
        val cell = view as? LinearLayout ?: return
        if (cell.isSelected == selected) return
        cell.isSelected = selected
        val caption = cell.getChildAt(1) as? TextView ?: return
        if (cell.tag != null && cell.getChildAt(0) is android.widget.ImageView) {
            caption.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        } else {
            caption.setTextColor(color(if (selected) R.color.ice_ink else R.color.text_secondary))
        }
    }
    private fun refreshSelection(followPick:Boolean=false) {
        if (builtCat != cat || (cat == 7 && builtLuts != LutStore.all())) {
            refreshItems(followPick); return
        }
        val selected = selectedIndex()
        cells.forEach { (i,v) ->
            markCell(v,i == selected)
            if (cat == 9) {
                val a = act as? MainActivity
                val enabled = a == null || (!a.recording && !a.settingsLocked)
                v.isEnabled = enabled
                v.alpha = if (enabled) 1f else 0.5f
            }
        }
        markCell(originalCell,!retinal && !editor.active && filmIdx < 0 && lutName == null)
        markCell(retinalCell,retinal)
        markCell(editorCell,editor.active)
        if (followPick) cells[selected]?.let { focus ->
            scroll?.post { if (focus.parent === items) scroll.scrollTo((focus.left - dp(60)).coerceAtLeast(0),0) }
        }
    }

    private fun refreshItems(followPick:Boolean=false) {
        val box = items ?: return
        box.removeAllViews()
        cells.clear(); originalCell=null; retinalCell=null; editorCell=null; builtCat=-1
        if (root?.visibility != View.VISIBLE) return
        builtCat=cat
        act.findViewById<View>(R.id.intensityRow)?.visibility = if(cat==4) View.GONE else if((act as? MainActivity)?.lutBrowsing == true) View.INVISIBLE else View.VISIBLE
        if(cat==4) {
            val a=act as? MainActivity ?: return
            if(TemplateDraftStore.load(act)!=null) box.addView(chip("Continuar", "Rascunho", false, null){a.openTemplate(null)})
            box.addView(chip("Predefinições", "Modelos", false, null){a.openTemplate("presets")})
            box.addView(chip("Livre", "+ Quadro", false, null){a.openTemplate(FREE_TEMPLATE)})
            for(spec in TemplateCatalog.photographic) {
                val tile=LinearLayout(act).apply {
                    orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
                    setPadding(dp(5),dp(4),dp(5),dp(4))
                    layoutParams=LinearLayout.LayoutParams(dp(112),dp(92)).apply{marginStart=dp(3);marginEnd=dp(3)}
                    setBackgroundResource(R.drawable.filter_tile);isFocusable=true
                    contentDescription=spec.name+", "+spec.slots.size+" "+uiText("fotos")
                    addView(TemplateMini(act,spec),LinearLayout.LayoutParams(-1,dp(54)))
                    addView(TextView(act).apply{
                        text=spec.name;gravity=Gravity.CENTER;textSize=12f
                        setTextColor(color(R.color.ice_ink));typeface=Typeface.DEFAULT_BOLD
                    },LinearLayout.LayoutParams(-1,-2))
                    addView(TextView(act).apply{
                        text=spec.slots.size.toString()+" "+uiText("fotos");gravity=Gravity.CENTER;textSize=10f
                        setTextColor(color(R.color.text_secondary))
                    },LinearLayout.LayoutParams(-1,-2))
                    setOnClickListener{a.openTemplate(spec.id)}
                }
                box.addView(tile)
            }
            scroll?.post{scroll.scrollTo(0,0)}
            return
        }
        builtLuts=if(cat==7) LutStore.all().toList() else emptyList()
        if (cat == 2) {
            val natural = !retinal && !editor.active && filmIdx < 0 && lutName == null
            box.addView(swatch("Original", "Sem filme", natural, "base", null, { it }) {
                setRetinal(false)
                editor.active = false
                editor.close()
                filmIdx = -1
                lutName = null
                prefs.edit().putInt("film", -1).remove("lut").apply()
                push(); refreshCats(); refreshSelection()
            }.apply { originalCell=this; setHelpTip("Original", "Retira o filme e a LUT. Mantém as escolhas de lente, câmera, moldura e efeito.") })
            val settings = retinalControls.snapshot().copy(compare = 0)
            val input709 = rec709
            box.addView(swatch("Retinal", "Segure para ajustar", retinal, "retinal/$settings/$input709",
                { editRetinal() }, { pixels ->
                    LutSampler.mapKotlin(RetinalFilm.bake(settings, input709, 9), pixels)
                }) {
                setRetinal(!retinal)
                push(); refreshCats(); refreshSelection()
            }.apply { retinalCell=this; setHelpTip("Retinal","Toque para aplicar ou retirar. Segure para ajustar a cor e comparar no visor.") })
        }
        if (cat == 7) {
            box.addView(chip("K-Log", "Abrir Cor", false, null) {
                val a = act as? MainActivity ?: return@chip
                a.disableAnalog(toVideo = true)
                a.toggleSettingsSheet(R.id.secCor)
            }.apply { setHelpTip("K-Log", "Desliga o visual atual e abre Cor no modo vídeo.", opensControls = true) })
            box.addView(chip("Editar", "Meu LUT", editor.active, null) {
                useLut()
                editor.open()
                refreshCats(); refreshSelection()
            }.apply { editorCell=this; setHelpTip("Meu LUT", "Abre o editor de cor.", opensControls = true) })
            box.addView(chip("Importar", "Arquivo .cube", false, null) { onImportLut?.invoke() }
                .apply { setHelpTip("Importar", "Escolha uma tabela de cor no formato .cube.") })
        }
        var selectedView: View? = null
        val luts = if (cat == 7) LutStore.all() else emptyList()
        val nf = FilmCatalog.films.size
        val range = when (cat) {
            0 -> FilmCatalog.bodies.indices
            1 -> FilmCatalog.lenses.indices
            2 -> 1..nf
            3 -> FilmCatalog.frames.indices
            9 -> film.videoLutModes.indices
            7 -> (nf + 1)..(nf + luts.size)
            else -> FilmCatalog.fpsOptions.indices
        }
        val selected = selectedIndex()
        val order = if (cat == 2) range.toList().let { it.takeLast(FilmCatalog.APPENDED) + it.dropLast(FilmCatalog.APPENDED) }
            else range.toList()
        for (i in order) {
            val chosen = i == selected
            val v = when (cat) {
                2 -> {
                    val stock = FilmCatalog.films[i - 1]
                    swatch(stock.name, stock.tag, chosen, "stock/$i", null,
                        { pixels -> FilmStrip.stock(stock, pixels) }) { pick(i) }
                        .apply { setHelpTip(stock.name, stock.tag + ". " + categoryHelp(cat).second) }
                }
                7 -> {
                    val lut = luts[i - 1 - nf]
                    swatch(lut.name, "LUT", chosen, "user/${lut.name}/${lut.hashCode()}",
                        { askRemoveLut(lut.name) }, { pixels -> LutSampler.mapKotlin(lut, pixels) }) {
                        if (LutStore.all().getOrNull(i - 1 - nf) === lut) pick(i) else refreshItems()
                    }.apply { setHelpTip(lut.name, categoryHelp(7).second) }
                }
                9 -> {
                    val option = film.videoLutModes[i]
                    val a = act as? MainActivity
                    val enabled = a == null || (!a.recording && !a.settingsLocked)
                    chip(option.label, if(option.specialized) "Motor 3.0" else if (!option.highQuality) "Fluidez" else "Precisão", chosen, null) { pick(i) }
                        .apply {
                            isEnabled = enabled
                            alpha = if (enabled) 1f else 0.5f
                            setHelpTip("LUT ao vivo: ${option.label}", if(option.specialized)
                                "Shader especializado para os recursos efetivamente disponíveis e a categoria de moldura. Compatibilidade automática."
                                else if (!option.highQuality)
                                "Prioriza a fluidez: cor pré-calculada, grão leve e dithering; sem óptica de vizinhança."
                                else "Mais precisão de cor, grão, halo, bloom e detalhe. Exige mais da GPU.")
                        }
                }
                else -> {
                    val (title, sub) = when(cat) {
                        0 -> FilmCatalog.bodies[i].let { it.name to it.tag }
                        1 -> FilmCatalog.lenses[i].let { it.name to it.tag }
                        3 -> FilmCatalog.frames[i].let { it.name to it.tag }
                        else -> FilmCatalog.fpsOptions[i].let { it.name to it.tag }
                    }
                    chip(title, sub, chosen, null) { pick(i) }
                        .apply { setHelpTip(title, sub + ". " + categoryHelp(cat).second) }
                }
            }
            if (chosen) selectedView = v
            cells[i]=v
            box.addView(v)
        }
        val focus = if (!followPick && (cat == 2 || cat == 7)) box.getChildAt(0) else selectedView
        scroll?.post {
            if (focus != null && focus.parent === box) scroll.scrollTo((focus.left - dp(60)).coerceAtLeast(0), 0)
            strip.populate()
        }
    }

    private fun swatch(title: String, description: String, selected: Boolean, key: String,
                       hold: (() -> Unit)?, develop: (IntArray) -> IntArray, click: () -> Unit): View {
        val width = ((act.resources.displayMetrics.widthPixels - dp(20)) / 5).coerceIn(dp(61), dp(78))
        val side = minOf(width - dp(5), dp(64))
        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(width, dp(98))
            displayDescription = "$title, $description"
            isSelected = selected
            setBackgroundResource(R.drawable.filter_tile)
            isFocusable = true
            setOnClickListener { click() }
            if (hold != null) setOnLongClickListener { hold(); true }
            val thumb = PaperThumb(act).apply {
                setBackgroundColor(color(R.color.field_disabled))
                paperCorners(dp(8))
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(thumb, LinearLayout.LayoutParams(side, side))
            strip.bind(this, key, thumb, develop)
            addView(TextView(act).apply {
                text = if (key.startsWith("user/")) title else uiText(title)
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTextColor(color(R.color.ice_ink))
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                includeFontPadding = false
            }, LinearLayout.LayoutParams(-1, dp(31)))
        }
    }

    // Toque num item para ligar; toque de novo no mesmo item para desligar.
    private fun pick(i: Int) {
        if (released) return
        val ticket = ++selectionRevision
        val offset = i - 1 - FilmCatalog.films.size
        if ((cat == 2 || cat == 7) && offset >= 0) {
            val thumb = LutStore.all().getOrNull(offset) ?: return
            if (selectedCube?.name != thumb.name) {
                // Keep the last valid look until the new full table is available.
                val category = cat
                documents.execute {
                    val result = runCatching { LutStore.open(act,thumb.name) }
                    act.runOnUiThread {
                        if (released || ticket != selectionRevision || cat != category ||
                            LutStore.all().getOrNull(offset) !== thumb || (act as? MainActivity)?.recording == true)
                            return@runOnUiThread
                        selectedCube = result.getOrElse {
                            localizedToast(act, "Não consegui ler a LUT: ${it.message}",Toast.LENGTH_LONG).show()
                            return@runOnUiThread
                        }
                        pick(i)
                    }
                }
                return
            }
        }
        if (cat == 9) {
            val a = act as? MainActivity
            if (a != null && (a.recording || a.settingsLocked)) return
            film.selectVideoLut(film.videoLutModes[i])
            push()
            refreshCats()
            refreshSelection(true)
            film.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            return
        }
        when (cat) {
            0 -> { bodyIdx = if (bodyIdx == i) -1 else i; prefs.edit().putInt("body", bodyIdx).apply() }
            1 -> {
                lensIdx = if (lensIdx == i) -1 else i
                prefs.edit().putInt("lens", lensIdx).apply()
                onLensPicked(lens)
            }
            2, 7 -> {
                val nf = FilmCatalog.films.size
                if (i == 0) { onImportLut?.invoke(); return }
                val fromEditor = retinal || editor.active
                setRetinal(false)
                editor.active = false
                editor.close()
                if (i <= nf) {
                    filmIdx = if (!fromEditor && filmIdx == i - 1 && lutName == null) -1 else i - 1
                    lutName = null
                    prefs.edit().putInt("film", filmIdx).remove("lut").apply()
                } else {
                    val name = LutStore.all()[i - 1 - nf].name
                    lutName = if (!fromEditor && lutName == name && (act as? MainActivity)?.lutBrowsing != true) null else name
                    if (lutName == null) openLibrary() else useLut()
                    if (lutName != null) prefs.edit().putString("lut", lutName).apply() else prefs.edit().remove("lut").apply()
                }
            }
            3 -> { frameIdx = if (frameIdx == i) 0 else i; prefs.edit().putInt("frame", frameIdx).apply() }
            4 -> return
            else -> {
                // FPS: "Normal" (índice 1) = desligado
                fpsIdx = if (fpsIdx == i && FilmCatalog.fpsOptions[i].value != 0) 1 else i
                prefs.edit().putInt("fps", fpsIdx).apply()
            }
        }
        push()
        refreshCats()
        refreshSelection(true)
        film.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun chip(title: String, sub: String, selected: Boolean, onLong: (() -> Unit)?, onClick: () -> Unit): View {
        val ink = color(R.color.ice_ink)
        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            displayDescription = "$title, $sub"
            layoutParams = LinearLayout.LayoutParams(dp(94), dp(76)).also {
                it.marginStart = dp(5)
                it.marginEnd = dp(5)
            }
            setBackgroundResource(R.drawable.filter_tile)
            isSelected = selected
            isFocusable = true
            setOnClickListener { onClick() }
            if (onLong != null) setOnLongClickListener { onLong(); true }
            addView(TextView(act).apply {
                displayText = title
                textSize = 12f
                gravity = Gravity.CENTER
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
                maxLines = 2
            })
            addView(TextView(act).apply {
                displayText = sub
                textSize = 12f
                gravity = Gravity.CENTER
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(if (selected) ink else color(R.color.text_secondary))
                maxLines = 1
            })
        }
    }
}
