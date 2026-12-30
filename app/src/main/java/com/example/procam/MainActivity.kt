package com.example.procam

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.hardware.display.DisplayManager
import android.hardware.camera2.*
import android.animation.ValueAnimator
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.RggbChannelVector
import android.graphics.Bitmap
import android.os.Looper
import android.media.MediaRecorder
import android.content.Intent
import android.view.View
import android.os.Bundle
import android.os.SystemClock
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import java.util.*
import android.graphics.ImageFormat
import android.media.ImageReader
import android.media.Image
import android.view.OrientationEventListener
import android.view.KeyEvent
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    internal lateinit var texture: TextureView
    internal lateinit var film: FilmView // preview do modo Analógico (shader de filme)
    internal val updates by lazy { UpdateController(this) }
    internal val videoStab = VideoStabilization(this)
    internal val postProfile = PostProfile(this)
    internal val calibration = SteadyCalibration(this)
    internal var steadyFpsLimit = false
    @Volatile internal var steadyEnabled = false
    internal var steadyMode = 0
    internal var steadyResumed = false
    internal var filmPanel: FilmPanel? = null
    internal var shotFilm: FilmParams? = null // look do fotograma que acabou de ser disparado
    internal lateinit var btnRec: android.widget.ImageButton
    // Modern UX mode / zoom
    internal var currentMode = MODE_PHOTO
    internal var useFront = false          // false = traseira, true = frontal
    internal var photoAspect = PhotoAspect.STANDARD
    internal var videoAspect = PhotoAspect.WIDE
    internal var recordedSize: Size? = null
    internal var shotAspect = PhotoAspect.STANDARD
    internal var gridMode = 0              // 0 off, 1 terços, 2 4x4, 3 proporção áurea
    internal var timerSecs = 0             // 0 / 3 / 10
    internal var photoFlash = 0            // 0 desligado, 1 automático, 2 ligado
    internal var torchOn = false           // lanterna (modos de vídeo)
    internal var flashOk = false
    internal var userZoom = 1f             // zoom do usuário (pinça) em cima da lente escolhida
    internal var zoomMin = 1f
    internal var zoomMax = 1f
    internal var afModesAvail: IntArray = intArrayOf()
    internal var imageReader: ImageReader? = null
    internal var jpegSize: Size? = null
    @Volatile internal var photoBusy = false
    @Volatile internal var aeState = -1
    internal var countdownRunning = false
    internal var countdownLeft = 0
    internal var countdownAction: (() -> Unit)? = null
    internal var galleryGeneration = 0
    internal val ioExec = Executors.newSingleThreadExecutor()
    // pós-processamento da selfie (filtro, grão, JPEG): fila própria, para não travar miniatura/histograma que usam o ioExec
    internal val procExec = Executors.newSingleThreadExecutor()
    internal val pendingJobs = java.util.concurrent.atomic.AtomicInteger(0)
    // "Pipeline de foto" (JPEG, proporção 4:3/16:9, flash): modo Foto e também o modo Manual da selfie,
    // que na frontal tira fotos manuais (ISO / shutter / EV / WB / foco) em vez de gravar vídeo.
    internal fun isPhotoMode() = currentMode == MODE_PHOTO || (currentMode == MODE_ANALOG && filmPanel?.kindVideo != true)
    internal fun sdrNow() = hdrMode == 0 || isPhotoMode() // foto sempre em SDR (JPEG não aceita 10-bit)
    internal lateinit var tvRecTimer: TextView // cronômetro em pílula sobre o preview
    internal lateinit var swManual: Switch
    internal lateinit var swManualFocus: Switch
    internal lateinit var spNr: Spinner
    internal lateinit var spEdge: Spinner
    internal lateinit var sbWbShift: SeekBar
    internal lateinit var tvWbShift: TextView
    internal lateinit var swAeLock: Switch
    internal lateinit var swPortraitMeter: Switch
    internal lateinit var portraitGuide: PortraitGuide
    internal lateinit var portraitLabel: TextView
    @Volatile internal var meterTarget: MeterTarget? = null
    @Volatile internal var meterEnabled = false
    internal val meterSmoother = MeterSmoother()
    internal val meterFinder = MeterFaceFinder()
    internal var analysisGeneration = 0
    internal lateinit var swHist: Switch
    internal lateinit var swPeaking: Switch
    internal lateinit var spPeakColor: Spinner
    internal lateinit var tvPeak: TextView
    internal lateinit var sbPeak: SeekBar
    internal lateinit var peakView: PeakingView
    internal lateinit var spHdr: Spinner
    internal lateinit var tvHdr: TextView
    internal lateinit var btnPull: Button
    internal lateinit var btnMarkA: Button
    internal lateinit var btnMarkB: Button
    internal lateinit var tvPull: TextView
    internal lateinit var tvPullDur: TextView
    internal lateinit var sbPullDur: SeekBar
    internal lateinit var swEase: Switch
    internal var hdr: HdrSupport? = null
    internal var hdrModes: List<Int> = listOf(0)
    internal var hdrMode = 0
    internal var pendingHdr = 0
    internal var focusA = 0
    internal var focusB = 1000
    internal var pullAnimator: ValueAnimator? = null
    internal var lumBuf = IntArray(0)
    internal lateinit var swZebra: Switch
    internal lateinit var sbZebra: SeekBar
    internal lateinit var tvZebra: TextView
    internal lateinit var histView: HistogramView
    internal lateinit var zebraView: ZebraView
    internal lateinit var sbIso: SeekBar
    internal lateinit var sbShutter: SeekBar
    internal lateinit var sbFocus: SeekBar
    internal lateinit var sbBitrate: SeekBar
    internal lateinit var tvIso: TextView
    internal lateinit var tvShutter: TextView
    internal lateinit var tvFocus: TextView
    internal lateinit var tvBitrate: TextView
    internal lateinit var tvInfo: TextView
    internal lateinit var sbEv: SeekBar
    internal lateinit var tvEv: TextView
    internal lateinit var spWb: Spinner
    internal lateinit var spFps: Spinner
    internal lateinit var spCodec: Spinner
    internal lateinit var swMoreCodecs: Switch   // liga a lista de codecs extras (AV1, VP9, APV) que o aparelho suportar
    internal lateinit var tvMoreCodecs: TextView
    internal var extraCodecs: List<Pair<String, String>> = emptyList() // (mime, rótulo) hoje visíveis no seletor
    internal var moreCodecsAvailable = false
    internal lateinit var spProfile: Spinner
    internal lateinit var adv: AdvancedPanel
    internal lateinit var btnSun: Button
    internal lateinit var btnLock: android.widget.ImageButton
    internal var settingsLocked = false
    internal var advRec: AdvancedRecorder? = null
    internal lateinit var tvLive: TextView

    // ---- gravação em andamento ----
    internal var recCodec = ""
    internal var recFps = 0
    internal var recBitrate = 0
    @Volatile internal var pendingClipStop: Runnable? = null
    @Volatile internal var repeatingSequence = -1
    @Volatile internal var clipSaving = false
    internal var detachingClip = false
    internal var recStartElapsedNs = 0L
    internal var previewRateSuffix = ""
    internal var recEndElapsedNs = 0L

    // ---- painel ao vivo, resumo da última gravação e controles que aparecem só gravando ----
    internal lateinit var spLive: Spinner
    internal lateinit var tvLast: TextView
    internal lateinit var controlsPane: View
    internal var sidePane: View? = null
    internal lateinit var floatGroup: View
    internal lateinit var fabIso: Button
    internal lateinit var fabShutter: Button
    internal lateinit var fabEv: Button
    internal lateinit var fabAe: Button
    internal lateinit var fabLock: Button
    internal lateinit var floatPanel: View
    internal lateinit var tvFloat: TextView
    internal lateinit var sbFloat: SeekBar
    internal var floatTarget = FLOAT_NONE
    internal var recordingControlBatch = false
    @Volatile internal var liveRecordingSample: RecordingControlSample? = null
    internal var autoEvBeforeManual: Int? = null
    internal var alternateCameraPresent = false

    @Volatile internal var camera: CameraDevice? = null
    @Volatile internal var session: CameraCaptureSession? = null
    internal var recorder: MediaRecorder? = null
    @Volatile internal var recording = false
    @Volatile internal var currentTargets: List<Surface> = emptyList()

    internal lateinit var chars: CameraCharacteristics
    internal lateinit var cameraId: String
    internal lateinit var previewSize: Size
    internal lateinit var videoSize: Size

    internal var thread: HandlerThread? = null
    internal var handler: Handler? = null

    internal val sliderMax = 1000          // resolução fina dos sliders de ISO e shutter
    internal val shutterSlowest = 24.0      // 1/24 (esquerda)
    internal val shutterFastest = 1000.0    // 1/1000 (direita)
    // fps e resoluções oferecidos são recalculados com o que a câmera e o encoder aceitam (ver rebuildFps / setupResolutionSpinner)
    internal var fpsOptions: List<Int> = listOf(24, 25, 30)
    internal val fpsCandidates = listOf(24, 25, 30, 60)
    internal var resOptions: List<Size> = emptyList()
    internal var pendingRes = 1920   // largura da resolução salva, aplicada quando a câmera for conhecida
    internal var pendingFps = 30
    internal var oisOk = false

    // ---- lentes e toque para focar ----
    internal class Lens(val id: String, val zoom: Float, val label: String, val rel: Float = zoom) { val key: String get() = "$id|$zoom" }
    internal var lenses: List<Lens> = emptyList()
    internal var lensKey: String? = null
    internal var defaultLensKey = ""
    internal var lensZoom = 1f
    internal val sessions = CameraSessions(this)
    internal var maxAfRegions = 0
    internal var maxAeRegions = 0
    internal var aeRegion: MeteringRectangle? = null // selfie: área tocada para medir a exposição
    internal var afRegion: MeteringRectangle? = null
    internal var afLocked = false          // foco travado pelo toque (modo AF "auto" de disparo único)
    internal var afAutoOk = false
    internal var faceMode = -1             // modo de detecção de rostos disponível (-1 = nenhum)
    internal lateinit var swTapLock: Switch
    internal lateinit var swFace: Switch
    // leituras ao vivo do foco (vêm dos resultados de cada quadro, em outra thread)
    @Volatile internal var afState = -1
    @Volatile internal var focusDist = 0f
    @Volatile internal var faceCount = 0
    @Volatile internal var afScans = 0
    internal lateinit var spLens: Spinner
    internal lateinit var focusRing: View
    internal lateinit var spRes: Spinner
    internal lateinit var swOis: Switch
    internal lateinit var spLowLight: Spinner
    internal var lowLight = LOW_OFF
    internal var lowLightModes = listOf(LOW_OFF)
    internal var nightPhotoConfig: NightPhotoConfig? = null
    internal var pendingMotion: Runnable? = null
    internal var cancelNightPhoto: (() -> Unit)? = null
    internal lateinit var sbDenoise: SeekBar
    internal lateinit var tvDenoise: TextView
    @Volatile internal var denoiseStrength = 0f // 0 = desligado, 1 = padrão, 2 = máximo
    internal lateinit var sbTexture: SeekBar
    internal lateinit var tvTexture: TextView
    internal lateinit var spStillFmt: Spinner
    internal lateinit var tvFmtHint: TextView
    @Volatile internal var textureAmount = 0.3f // 0..1: detalhe fino devolvido depois do filtro
    internal lateinit var swAutoNr: Switch
    // Forçar resolução / fps (com volta automática se a câmera ou o codificador recusarem)
    internal lateinit var spForceRes: Spinner
    internal lateinit var spForceFps: Spinner
    internal lateinit var tvForceInfo: TextView
    internal var forcedRes: Size? = null
    @Volatile internal var forcedFps = 0
    internal var origVideoSize: Size? = null
    internal var pendingRevert: String? = null
    internal val forceFpsValues = intArrayOf(0, 48, 50, 60, 90, 100, 120, 240)
    internal var probeToken = 0
    @Volatile internal var probeActive = false
    @Volatile internal var probeCount = 0
    @Volatile internal var probeFirst = 0L
    @Volatile internal var probeLast = 0L
    // Cinema
    internal lateinit var swAngle: Switch
    internal lateinit var sbAngle: SeekBar
    internal lateinit var tvAngle: TextView
    internal lateinit var swFlicker: Switch
    internal lateinit var spMains: Spinner
    internal lateinit var swMonLut: Switch
    internal val klog by lazy { KLogController(this) }
    internal var kLogReady = false
    internal lateinit var swLupa: Switch
    internal lateinit var spLupa: Spinner
    internal var lastTapX = Float.NaN
    internal var lastTapY = Float.NaN
    // Áudio
    internal lateinit var audioMeterView: AudioMeterView
    internal lateinit var audioOverlay: AudioMeterView
    internal lateinit var tvAudMeter: TextView
    internal lateinit var spAudMic: Spinner
    internal lateinit var spAudSource: Spinner
    internal lateinit var spAudChannels: Spinner
    internal lateinit var spAudRate: Spinner
    internal lateinit var spAudBitrate: Spinner
    internal lateinit var spAudLowCut: Spinner
    internal lateinit var sbAudGain: SeekBar
    internal lateinit var tvAudGain: TextView
    internal lateinit var swAudLimiter: Switch
    internal lateinit var swAudMonitor: Switch
    internal var micDevices: List<android.media.AudioDeviceInfo> = emptyList()
    internal var audioMeter: AudioTools.Meter? = null
    internal lateinit var sbGrain: SeekBar
    internal lateinit var tvGrain: TextView
    internal lateinit var sbUpscale: SeekBar
    internal lateinit var tvUpscale: TextView
    @Volatile internal var autoNoise = false   // força automática: mede o ruído na foto
    @Volatile internal var grainAmount = 0f  // 0..1: grão fino no fim
    @Volatile internal var shotFmtLabel = "JPEG"
    internal var rawAvail = false
    internal var legacyToastShown = false
    internal val FMT_JPEG = 0
    internal val FMT_YUV = 1
    internal val FMT_RAW = 2
    @Volatile internal var shotOri = 0
    internal val shotMeta = java.util.concurrent.ConcurrentHashMap<Long, LongArray>() // timestamp -> [ISO, exposição ns]
    internal val rawLock = Any()
    internal var rawImage: Image? = null
    internal var rawResult: TotalCaptureResult? = null

    internal data class RawCapture(
        val characteristics: CameraCharacteristics,
        val orientation: Int,
        val mirror: Boolean,
        val reader: ImageReader
    )
    internal val codecOptions = arrayOf("HEVC (H.265)", "H.264")
    internal val wbNames = arrayOf("Auto", "Luz do dia", "Nublado", "Incandescente", "Fluorescente", "Sombra", "Travar (atual)")
    internal val wbModes = intArrayOf(
        CameraMetadata.CONTROL_AWB_MODE_AUTO,
        CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
        CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
        CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT,
        CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT,
        CameraMetadata.CONTROL_AWB_MODE_SHADE,
        CameraMetadata.CONTROL_AWB_MODE_AUTO
    )

    internal var isoMin = 100
    internal var isoMax = 800
    internal var minFocusDist = 0f

    // Perfis de imagem "flat": curva de tom logarítmica aplicada pelo ISP antes da compressão
    internal class FlatParams(val k: Double, val black: Double, val white: Double)
    internal val profileNames = arrayOf("Padrão (automático)", "Flat suave", "Flat forte", "Sol (luzes protegidas)")
    internal val flatParams = arrayOf<FlatParams?>(null, FlatParams(20.0, 0.04, 0.92), FlatParams(60.0, 0.06, 0.88), null)
    internal var tonemapOk = false
    internal var support = CameraSupport()
    internal var recordOrientation = 0
    internal var recordStartHint = 0
    internal var cameraFlipped = false
    internal var manualPost = false

    internal val nrNames = arrayOf("Padrão do driver", "Desligado", "Mínimo", "Rápido", "Alta qualidade")
    internal val nrModes = arrayOf<Int?>(null, CameraMetadata.NOISE_REDUCTION_MODE_OFF, CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL,
        CameraMetadata.NOISE_REDUCTION_MODE_FAST, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
    internal val edgeNames = arrayOf("Padrão do driver", "Desligada", "Rápida", "Alta qualidade")
    internal val edgeModes = arrayOf<Int?>(null, CameraMetadata.EDGE_MODE_OFF, CameraMetadata.EDGE_MODE_FAST, CameraMetadata.EDGE_MODE_HIGH_QUALITY)

    internal val WB_LOCK = 6
    @Volatile internal var lastGains: RggbChannelVector? = null
    @Volatile internal var lastTransform: ColorSpaceTransform? = null
    internal var lockedGains: RggbChannelVector? = null
    internal var lockedTransform: ColorSpaceTransform? = null
    internal var curvePoints = 0
    internal var pendingEv: Int? = null
    internal var expMin = 1L
    internal var expMax = Long.MAX_VALUE
    internal var evMin = 0
    internal var evMax = 0
    internal var evStep = 0f

    // ISO em escala logarítmica: cada passo muda ~0,5%, então o ajuste é suave
    internal val iso get() = if (postProfile.active) postProfile.isoUsed else (isoMin * Math.pow(isoMax.toDouble() / isoMin, sbIso.progress.toDouble() / sliderMax))
        .toInt().coerceIn(isoMin, isoMax)
    // Shutter também em escala logarítmica, nunca mais lento que o FPS escolhido
    internal val shutterDenom get() = if (postProfile.active) PlusMath.DENOM else Math.round(
        shutterSlowest * Math.pow(shutterFastest / shutterSlowest, sbShutter.progress.toDouble() / sliderMax)
    ).toInt().coerceAtLeast(fps)
    internal val exposureNs get() = if (swAngle.isChecked) angleExposureNs() else (1_000_000_000L / shutterDenom).coerceIn(expMin, expMax)
    internal val evValue get() = sbEv.progress + evMin
    internal val effectiveEv get() = if (kLogReady && film.logLook!=null && !swManual.isChecked)
        klog.ev(evValue) else evValue

    /**
     * Com AE desligado o Android ignora a compensação de EV. Aqui ela vira um multiplicador (2^EV) aplicado
     * ao ISO e ao shutter escolhidos: sobe/desce o ISO primeiro (mantém o shutter, importante no vídeo) e só
     * o que sobrar por limite do sensor vai para o tempo de exposição (nunca mais lento que 1/fps).
     */
    internal fun manualExposure(): Pair<Int, Long> {
        if (postProfile.active) return postProfile.isoUsed to PlusMath.EXP_NS
        val f = Math.pow(2.0, (evValue * evStep).toDouble())
        val isoE = Math.round(iso * f).toInt().coerceIn(isoMin, isoMax)
        val resid = f * iso / isoE // o que o ISO não conseguiu absorver
        val maxExp = minOf(expMax, 1_000_000_000L / fps)
        val expE = Math.round(exposureNs * resid).coerceIn(expMin, maxOf(expMin, maxExp))
        return Pair(isoE, expE)
    }
    internal val selectedFps get() = if (forcedFps > 0) forcedFps else fpsOptions.getOrElse(spFps.selectedItemPosition) { 30 }
    internal val fps: Int get() {
        val base = selectedFps
        if (!steadyFpsLimit || base <= 30) return base
        return PlusMath.fps(base, true, steadyActive(), DeviceProfile.tier == DeviceProfile.Tier.FULL)
    }
    internal val bitrate get() = (10 + 5 * sbBitrate.progress) * 1_000_000
    internal val focusDiopters get() = minFocusDist * sbFocus.progress / 1000f

    // modo ajuda ("?"): explica cada botão em vez de executá-lo (veja HelpMode.kt)
    internal val help by lazy { HelpController(this) }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        if (help.handleTouch(ev)) true else super.dispatchTouchEvent(ev)

    @Volatile internal var kncs = Kncs.OFF
    internal val kncsActive get()=kncs.enabled && !DeviceProfile.safeMode && sdrNow()

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(UiLanguage.context(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        val splashStartTime = SystemClock.uptimeMillis()
        splashScreen.setKeepOnScreenCondition {
            SystemClock.uptimeMillis() - splashStartTime < 1000L
        }
        super.onCreate(savedInstanceState)
        DeviceProfile.init(this)
        KncsNatural.load(resources)
        setContentView(R.layout.activity_main)
        installPaper()
        setupLanguageSwitch()
        help.attach()
        if (DeviceProfile.safeMode) localizedToast(this, "Modo seguro: o app fechou sozinho nas últimas vezes. Recursos pesados ficam desligados por enquanto.", Toast.LENGTH_LONG).show()
        // enfeites do visor: sem "alpha em camada" (evita redesenhar tudo a cada quadro da câmera)
        listOf(R.id.filigreeTL, R.id.filigreeTR, R.id.filigreeBL, R.id.filigreeBR, R.id.filigreeFrame, R.id.nouveauOverlay)
            .forEach { findViewById<View>(it)?.forceHasOverlappingRendering(false) }
        // A superfície do disparador continua sob a navegação por gestos.

        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false
        findViewById<View>(android.R.id.content).let { content ->
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
                val b = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, 0)
                val bi = b.bottom
                navInset = bi
                findViewById<View>(R.id.capturePaper)?.setPadding(0, 0, 0, dpPx(4) + bi)
                fitCaptureArea()
                findViewById<View>(R.id.dock)?.let { it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, bi) }
                insets
            }
            androidx.core.view.ViewCompat.requestApplyInsets(content)
        }
        // Efeitos são opt-in por sessão. Só restaure se o Android recriar a mesma atividade.
        savedInstanceState?.let {
            kncs=Kncs.OFF // KNCS removido
        }
        steadyEnabled = savedInstanceState?.getBoolean("steadyEnabled") == true
        steadyMode = if (!steadyEnabled) 0 else (savedInstanceState?.getInt("sessionSteady") ?: 0).coerceIn(0,steadyLabels.lastIndex)
        selfie.restoreSession(savedInstanceState)
        savedInstanceState?.getString("templateCaptureId")?.let { id ->
            templateCapture = id to savedInstanceState.getInt("templateCaptureSlot",-1)
        }
        bindViews()
        setupControls()
        setupModernUx(savedInstanceState)
        updates.setup()
        restoreState(savedInstanceState)
        setupNewUi()
        btnSun.setOnClickListener { applySunMode() }
        btnLock.setOnClickListener { setLocked(!settingsLocked) }
        adv = AdvancedPanel(this)
        adv.restore(savedInstanceState)
        setupFloating()
        setupFocusTap()
        setupSections(savedInstanceState)
        setupProTools()
        setLocked(savedInstanceState?.getBoolean("locked") ?: false)
        setupCinemaAudio()
        kLogReady = true
        postProfile.load()
        videoStab.setup(savedInstanceState)
        setupSteady()
        setupKitsuPanel()
        klog.setup(savedInstanceState)
        setupForceSelectors()
        // quando o painel de controles some (gravando) o preview cresce: reencaixa a imagem no novo tamanho
        findViewById<FrameLayout>(R.id.previewContainer).addOnLayoutChangeListener { _, l, t, r, b, oL, oT, oR, oB ->
            if ((r - l != oR - oL || b - t != oB - oT) && ::previewSize.isInitialized) fitPreview()
        }
        ensurePermissions()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        saveState(out)
        postProfile.saveOriginal(out)
        klog.save(out)
        out.putBoolean("kncsOn",kncs.enabled)
        out.putInt("kncsTone",kncs.curve)
        out.putInt("kncsInput",kncs.input)
        out.putBoolean("kncsLog2",kncs.log2)
        out.putBoolean("kncsFaith",kncs.faithful)
        out.putBoolean("steadyEnabled",steadyEnabled)
        out.putInt("sessionSteady",steadyMode)
        videoStab.saveSession(out)
        selfie.saveSession(out)
        templateCapture?.let { (id,slot) ->
            out.putString("templateCaptureId",id);out.putInt("templateCaptureSlot",slot)
        }
    }

    internal var cleanView = false
    internal var filmPanelCollapsed = false
    internal var lutBrowsing = false
    internal var dockShortcut = View.NO_ID

    private var templateCapture: Pair<String,Int>? = null
    private var templateReturnGeneration=0
    internal fun openTemplate(id:String?,nextSlot:Int=-1,afterCapture:Boolean=false) {
        if(recording || clipSaving || photoBusy || countdownRunning || pendingJobs.get()>0 || selfie.processing || cancelNightPhoto!=null || (kLogReady && klog.busy)) {
            toast("Aguarde a captura atual para abrir Template");return
        }
        templateCapture=null
        templateReturnGeneration++
        startActivityForResult(Intent(this,TemplateActivity::class.java).putExtra("template",id)
            .putExtra("nextSlot",nextSlot).putExtra("autoNext",afterCapture),TemplateActivity.REQUEST)
    }
    internal fun offerTemplatePhoto(uri:android.net.Uri,suffix:String) {
        if(suffix.endsWith("_REF"))return
        val request=templateCapture ?: return
        templateCapture=null
        try {
            if(TemplateDraftStore.captured(this,request.first,request.second,uri)){
                val draft=TemplateDraftStore.load(this,request.first)
                if(draft!=null){
                    val next=(1..draft.photos.size).map{(request.second+it)%draft.photos.size}
                        .firstOrNull{draft.photos[it].uri.isBlank()} ?: request.second
                    val gen=++templateReturnGeneration
                    toast("Foto adicionada. Voltando ao Template.")
                    // A gravação da imagem pode terminar antes da limpeza do worker HDR.
                    // Só retorne quando o pipeline estiver ocioso e a Activity visível.
                    val returnToEditor=object:Runnable{
                        var attempts=0
                        override fun run(){
                            if(gen!=templateReturnGeneration||isDestroyed||isFinishing||!steadyResumed)return
                            if(!recording&&!clipSaving&&!photoBusy&&!countdownRunning&&pendingJobs.get()==0&&!selfie.processing&&cancelNightPhoto==null&&(!kLogReady||!klog.busy)){
                                openTemplate(request.first,next,true)
                            }else if(++attempts<60)ui.postDelayed(this,100L)
                            else toast("Foto adicionada. Abra Template e toque em Continuar.")
                        }
                    }
                    ui.postDelayed(returnToEditor,120L)
                }
            }
        } catch(_:Exception) {toast("Foto salva. Adicione-a pela galeria do Template.")}
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if(requestCode==TemplateActivity.REQUEST && resultCode==RESULT_OK) {
            val id=data?.getStringExtra("captureId")
            val slot=data?.getIntExtra("captureSlot",-1) ?: -1
            val draft=TemplateDraftStore.load(this,id)
            if(id!=null && draft?.id==id && slot in draft.photos.indices){
                templateCapture=id to slot
                chooseCaptureKind(false)
                if(stillFormat()==FMT_RAW && !selfie.active())selectMode(MODE_ANALOG,analogVideo=false)
                toast("Capture uma foto. Ela será adicionada ao Template.")
            }
        }
        if (requestCode == REQ_LUT && resultCode == RESULT_OK) data?.data?.let { filmPanel?.importLut(it) }
        if (requestCode in LutEditor.DOC_CODES) filmPanel?.lutDocument(requestCode,if(resultCode==RESULT_OK) data?.data else null)
    }

    override fun onDestroy() {
        try {
            updates.destroy()
            filmPanel?.releaseEditor()
        } finally {
            // Do not interrupt an in-progress JPEG, DNG or MediaStore commit.
            ioExec.shutdown()
            procExec.shutdown()
            super.onDestroy()
        }
    }

    // ---------- Nova tela (visual da referência) ----------
    @Volatile internal var liveIso = 0
    @Volatile internal var liveExpNs = 0L

    // ---------- Comando de voz ("foto") ----------
    internal val voice by lazy { VoiceTrigger(this, { !recording && !clipSaving && !photoBusy && !countdownRunning }) { ui.post { onVoiceCommand() } } }
    internal var voiceOn = false

    internal val countdownTick = object : Runnable {
        override fun run() {
            val tv = findViewById<TextView>(R.id.tvCountdown)
            if (countdownLeft <= 0) {
                tv?.visibility = View.GONE
                countdownRunning = false
                val act = countdownAction
                countdownAction = null
                act?.invoke()
                return
            }
            tv?.displayText = countdownLeft.toString()
            tv?.visibility = View.VISIBLE
            countdownLeft--
            ui.postDelayed(this, 1000)
        }
    }

    // Botões de volume também disparam (como em qualquer app de câmera)
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event?.repeatCount == 0) onShutter()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true
        return super.onKeyUp(keyCode, event)
    }

    internal val hudRunnable = object : Runnable {
        override fun run() { updateHud(); ui.postDelayed(this, 15000) }
    }

    @Volatile internal var shutterRecording = false
    internal var shutterBackground = 0

    // ---------- Foto ----------
    internal val selfie by lazy { SelfieController(this) }
    internal val busyGuard = Runnable { photoBusy = false }

    // ---------- Ícones acompanham a rotação do aparelho ----------
    @Volatile internal var deviceOri = 0     // 0 / 90 / 180 / 270, sentido horário a partir do retrato
    internal var iconAngle = 0f
    internal var flipSpin = 0f               // giro extra do botão virar câmera
    internal val rotatableIds = intArrayOf(
        R.id.btnFlash, R.id.btnGuides, R.id.btnAspect, R.id.btnClean, R.id.btnOptions, R.id.btnHelp,
        R.id.btnAudio, R.id.btnLight, R.id.btnFocus, R.id.modeManual, R.id.modeAnalog,
        R.id.btnTimer, R.id.btnFlip, R.id.btnGallery, R.id.btnLock,
        R.id.toolPeak, R.id.toolHist, R.id.zoom06, R.id.zoom1x, R.id.zoom2x, R.id.tvRecTimer, R.id.tvCountdown)

    internal val orientationListener by lazy {
        object : OrientationEventListener(this@MainActivity) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                if (!recording) FrameTurn.quarter = deviceOri / 90 // travada durante a gravação
                // histerese: só troca quando passa bem de 45° (evita piscar perto da diagonal)
                val diff = Math.abs(((o - deviceOri + 540) % 360) - 180)
                if (diff <= 60) return
                deviceOri = ((o + 45) / 90 * 90) % 360
                rotateIcons(true)
                if (!recording) FrameTurn.quarter = deviceOri / 90
            }
        }
    }

    @Volatile internal var lastShotFront = false
    @Volatile internal var shotScale = SelfiePlan()
    internal val stackFrames = ArrayList<ByteArray>()
    @Volatile internal var stackExpected = 1
    @Volatile internal var feedbackDone = false
    internal val STACK_N = 6

    internal val stillCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureStarted(s: CameraCaptureSession, req: CaptureRequest, timestamp: Long, frameNumber: Long) {
            (req.tag as? SelfieShot)?.let { selfie.started(it,timestamp) }
            if (!feedbackDone) { feedbackDone = true; runOnUiThread { shutterFeedback() } } // um pisca só, mesmo em rajada
        }
        override fun onCaptureCompleted(s: CameraCaptureSession, req: CaptureRequest, result: TotalCaptureResult) {
            val ts = result.get(CaptureResult.SENSOR_TIMESTAMP)
            if (ts != null) shotMeta[ts] = longArrayOf(
                (result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0).toLong(),
                result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L)
            (req.tag as? SelfieShot)?.let { selfie.metadata(it, result) }
            val rawCapture = req.tag as? RawCapture
            if (rawCapture != null && rawCapture.reader === imageReader) {
                synchronized(rawLock) { rawResult = result }
                tryWriteRaw()
            }
        }
        override fun onCaptureFailed(s: CameraCaptureSession, req: CaptureRequest, failure: CaptureFailure) {
            if (req.tag is SelfieShot) { selfie.failed(req.tag as SelfieShot); return }
            // em rajada, um quadro perdido só reduz o total esperado
            var partial = false
            var ready: List<ByteArray>? = null
            synchronized(stackFrames) {
                if (stackExpected > 1) {
                    partial = true
                    stackExpected--
                    if (stackFrames.size >= stackExpected) { ready = ArrayList(stackFrames); stackFrames.clear() }
                }
            }
            if (partial) { ready?.let { r -> runProcess(r) }; return }
            runOnUiThread { photoBusy = false; toast("Falha ao capturar a foto") }
        }
    }

    internal val imageListener = ImageReader.OnImageAvailableListener { r ->
        val img = try { r.acquireNextImage() } catch (e: Exception) { null } ?: return@OnImageAvailableListener
        when (r.imageFormat) {
            ImageFormat.RAW_SENSOR -> { // guarda o quadro; o DNG é gravado quando o resultado da captura também chegar
                if (r !== imageReader) { img.close(); return@OnImageAvailableListener }
                if (selfie.rawReader === r) {
                    try { selfie.raw(r,img) } finally { img.close() }
                    return@OnImageAvailableListener
                }
                synchronized(rawLock) { rawImage?.close(); rawImage = img }
                tryWriteRaw()
                return@OnImageAvailableListener
            }
            ImageFormat.YUV_420_888 -> { // copia os planos e libera o buffer logo; o JPEG é montado fora desta thread
                val w = img.width
                val h = img.height
                val ts = img.timestamp
                val ori = shotOri
                val nv21 = try {
                    if (r !== imageReader || selfie.receiveHdr(r,img)) return@OnImageAvailableListener
                    yuvToNv21(img)
                } catch(e:OutOfMemoryError) {
                    if(selfie.memoryFailure(r)) return@OnImageAvailableListener
                    runOnUiThread { photoBusy=false;toast("Memória insuficiente para a foto") }
                    return@OnImageAvailableListener
                } finally { img.close() }
                if (r !== imageReader || selfie.receive(r, ts, nv21)) return@OnImageAvailableListener
                ioExec.trySubmit { offerFrame(nv21ToJpeg(nv21, w, h, ts, ori)) }
                return@OnImageAvailableListener
            }
        }
        val bytes = try {
            val buf = img.planes[0].buffer
            ByteArray(buf.remaining()).also { buf.get(it) }
        } finally { img.close() }
        if (!lastShotFront) {
            val aspect = shotAspect
            val look = shotFilm
            ioExec.trySubmit { savePhoto(bytes, aspect, look, mirror = false) }
            return@OnImageAvailableListener
        }
        offerFrame(bytes)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        val camIdx = perms.indexOf(Manifest.permission.CAMERA)
        if (camIdx >= 0 && res.getOrNull(camIdx) == PackageManager.PERMISSION_GRANTED) prepareTexture()
        else localizedToast(this, "A permissão da câmera é necessária para usar o app", Toast.LENGTH_LONG).show()
    }

    // O TextureView já entrega a imagem "em pé" para o celular na posição natural (retrato),
    // esticada para o tamanho da view. Aqui desfazemos o esticamento e giramos para a tela atual.
    internal var navInset = 0
    // Tamanho de buffer que a câmera deve receber no TextureView. O TextureView redefine o tamanho padrão do
    // buffer para o da própria view sempre que ela muda de tamanho (fitPreview faz isso ao gravar); sem este
    // valor a sessão, criada de forma assíncrona, pode abrir o fluxo com o tamanho errado e a imagem sai esticada.
    @Volatile internal var textureBuffer: android.util.Size? = null
    internal var previewImgW = 0f
    internal var previewImgH = 0f

    internal val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { if (::previewSize.isInitialized) fitPreview() }
    }

    // Guarda os ganhos e a matriz de cor do último quadro: é o que o balanço de branco "Travar (atual)" usa
    internal val captureCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureSequenceCompleted(s: CameraCaptureSession, sequenceId: Int, frameNumber: Long) {
            finishStoppedSequence(s, sequenceId)
        }
        override fun onCaptureSequenceAborted(s: CameraCaptureSession, sequenceId: Int) {
            finishStoppedSequence(s, sequenceId)
        }
        private var lastPreview=java.lang.ref.WeakReference<CameraCaptureSession>(null)
        override fun onCaptureCompleted(s: CameraCaptureSession, req: CaptureRequest, r: TotalCaptureResult) {
            if (s === session) videoStab.observe(s, req, r)
            if (s === session && shutterRecording && isFilmReady) {
                film.rates.captured.incrementAndGet()
                film.rates.probe?.let { probe ->
                    val ae = req.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)
                    probe.capture(s,r.get(CaptureResult.SENSOR_TIMESTAMP),r.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                        ae?.lower,ae?.upper)
                }
            }
            if (s===session && isFilmReady && film.steady.enabled) {
                r.get(CaptureResult.SENSOR_TIMESTAMP)?.let { film.steady.captured(s,it) }
            }
            if (s===session && !recording && s!==lastPreview.get()) {
                lastPreview=java.lang.ref.WeakReference(s)
                ui.post {
                    sessions.previewHealthy(s)
                    postProfile.previewReady(s)
                }
            }
            if (s === session && kLogReady && film.logLook != null) {
                if (recording) klog.onRecordResult(s,req,r) else klog.checkPreview(s,req,r)
            }
            if (probeActive) { // mede o fps que a câmera realmente entrega (usado só ao forçar fps)
                val ts = r.get(CaptureResult.SENSOR_TIMESTAMP)
                if (ts != null) { if (probeCount == 0) probeFirst = ts; probeLast = ts; probeCount++ }
            }
            val gains=r.get(CaptureResult.COLOR_CORRECTION_GAINS)
            if(gains!=null) lastGains=gains
            if(s===session && isFilmReady && !photoBusy && film.kncs.enabled &&
                film.kncs.curve==0 && film.logLook==null) {
                film.naturalLight.observe(SystemClock.elapsedRealtimeNanos(),
                    r.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0,gains?.red ?: 0f,gains?.blue ?: 0f)
            }
            r.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.let { lastTransform = it }
            r.get(CaptureResult.CONTROL_AF_STATE)?.let { st ->
                // conta cada vez que o foco ENTRA em busca: mostra se ele está "caçando" na cena
                if ((st == CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN || st == CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN) && st != afState) afScans++
                afState = st
            }
            r.get(CaptureResult.CONTROL_AE_STATE)?.let { aeState = it }
            r.get(CaptureResult.LENS_FOCUS_DISTANCE)?.let { focusDist = it }
            val faces = r.get(CaptureResult.STATISTICS_FACES)
            faceCount = faces?.size ?: 0
            if (selfie.active() && s === session) {
                val f = faces?.maxByOrNull { it.bounds.width().toLong()*it.bounds.height() }
                if (f != null) selfie.track(MeterTarget(s,f.bounds,r.get(CaptureResult.SCALER_CROP_REGION),SystemClock.elapsedRealtime()))
            }
            if (meterEnabled && s === session) {
                val largest = faces?.maxByOrNull { it.bounds.width().toLong() * it.bounds.height() }
                // Há câmeras que alternam quadros com e sem metadados de rosto.
                // O último alvo válido expira em meterArea e nunca passa para outra sessão.
                if (largest != null && !largest.bounds.isEmpty) {
                    val previous = meterTarget
                    val now = SystemClock.elapsedRealtime()
                    if (previous == null || previous.session !== s || now - previous.time >= 90L) {
                        val target = MeterTarget(s, largest.bounds, r.get(CaptureResult.SCALER_CROP_REGION), now)
                        meterTarget = target
                        // O ponto acompanha o rosto mesmo quando o executor está salvando uma foto.
                        ui.post {
                            if (meterEnabled && meterTarget === target && session === s) {
                                meterArea()?.let { portraitGuide.follow(it) }
                            }
                        }
                    }
                }
            }
            if (s === session) {
                val measuredIso = r.get(CaptureResult.SENSOR_SENSITIVITY)
                val measuredExp = r.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                liveIso = measuredIso ?: liveIso
                liveExpNs = measuredExp ?: liveExpNs
                if (recording) liveRecordingSample = RecordingControlSample(
                    s, measuredIso, measuredExp, r.get(CaptureResult.LENS_FOCUS_DISTANCE))
            }
        }
    }

    // ---------- Codecs extras (AV1, VP9, APV) ----------
    // posição 0 = HEVC, 1 = H.264 (como sempre); 2+ = extras que o aparelho tem encoder para gravar
    internal val extraDefs = listOf(
        Triple(EncoderScanner.AV1, "AV1", 34),                              // MP4, Android 14+
        Triple(EncoderScanner.VP9, "VP9 (Google, grava em .webm)", 24),     // WebM
        Triple(EncoderScanner.APV, "APV (codec intermediário profissional)", 36)   // MP4, Android 16+
    )

    internal var extraAvail: List<Pair<String, String>> = emptyList()
    internal var pendingMoreCodecs = false
    internal var pendingCodecPos = 1

    // ---------- Gravação ----------
    internal var outUri: Uri? = null
    internal var outPfd: ParcelFileDescriptor? = null

    // ---------- Trava dos controles e modo Sol ----------
    internal val lockSections = listOf(R.id.secVideo, R.id.secAdv, R.id.secExp, R.id.secFoco, R.id.secCor,
        R.id.secAudio, R.id.secFerr, R.id.secInfo, R.id.secKitsu)

    // Toast = pílula de vidro no topo (ToastBanner do protótipo): entra deslizando, some após 1,7 s
    internal val toastHide = Runnable {
        findViewById<View>(R.id.tvToast)?.let { v ->
            v.animate().alpha(0f).translationY(-dpPx(8).toFloat()).setDuration(180).withEndAction { v.visibility = View.GONE }.start()
        }
    }
    // ---------- Gravando: abas escondidas e botões flutuantes de exposição ----------
    // Gravando: só o botão de gravar, ISO e shutter ficam; o resto some e a câmera ocupa a tela toda.

    internal val closeFloatRunnable = Runnable { closeFloat() }

    internal enum class CameraSettings {
        EXPOSURE, FOCUS, AUDIO, GUIDES, ASPECT
    }

    internal var cameraSettings: CameraSettings? = null
    internal var cameraSettingsBack: androidx.activity.OnBackPressedCallback? = null

    // ---------- Painel ao vivo (vale para qualquer gravação, com ou sem codificador avançado) ----------
    // Cronômetro na pílula do preview sempre; o painel de informações só aparece se "Painel ao vivo" estiver ligado.
    internal val liveRunnable = object : Runnable {
        override fun run() {
            if (!recording || pendingClipStop != null) { tvLive.visibility = View.GONE; return }
            val now = SystemClock.elapsedRealtimeNanos()
            val elapsed = (now - recStartElapsedNs).coerceAtLeast(0L)
            val sec = elapsed / 1_000_000_000L
            val clock = "%02d:%02d".format(sec / 60, sec % 60)
            val previous = film.rates.sample
            val current = film.rates.poll(now, advRec?.frames)
            if (current !== previous && current != null) {
                previewRateSuffix = " · " + uiText("Visor") + " %.1f fps".format(current.preview)
            }
            if (!pro.timecode) tvRecTimer.displayText = klog.timer + clock + previewRateSuffix
            refreshFloat()
            if (shutterRecording && thermalCritical()) {
                requestClipStop()
                toast("Temperatura crítica. Gravação interrompida para esfriar.")
                return
            }
            val display = spLive.selectedItemPosition
            if (display == 2 || (display == 1 && elapsed < 1_000_000_000L)) {
                val rates = panelReading("Taxas") {
                    val mode = if (film.encoderAttached && film.showLook) "\n" + film.rates.mode else ""
                    mode + (current?.panel() ?: "")
                }
                tvLive.displayText = panelReading("Gravação") { liveText(clock) } + rates +
                    (if (steadyEnabled) panelReading("Estabilização") { "\n" + videoStab.live() + film.steady.stats() } else "") +
                    panelReading("Foco") { "\n" + focusText() } +
                    panelReading("Temperatura") { "\n" + thermalInfo() }
                tvLive.visibility = View.VISIBLE
            } else {
                tvLive.visibility = View.GONE
            }
            ui.postDelayed(this, 500)
        }
    }

    internal val meterRunnable = object : Runnable {
        override fun run() {
            if (recording && advRec == null) { // gravação padrão: o MediaRecorder só informa o pico, sem ganho nem filtros
                try {
                    val a = recorder?.maxAmplitude ?: 0
                    AudioTools.peakDb = if (a > 0) (20.0 * Math.log10(a / 32768.0)).toFloat() else -90f
                } catch (_: Exception) {}
            }
            val db = AudioTools.peakDb
            audioMeterView.setLevel(db)
            audioOverlay.setLevel(db)
            tvAudMeter.displayText = if (db <= -89f) "Pico: sem sinal" else ("Pico: %.1f dBFS".format(db) + (if (db > -6f) "  (alto demais)" else ""))
            ui.postDelayed(this, 50)
        }
    }

    // ---------- Seções em abas (uma visível por vez) ----------
    // Índices estáveis para o estado salvo, independentes da ordem visual.
    internal val sectionDefs = listOf(
        R.id.hdrVideo to R.id.secVideo,
        R.id.hdrExp to R.id.secExp,
        R.id.hdrFoco to R.id.secFoco,
        R.id.hdrCor to R.id.secCor,
        R.id.hdrAudio to R.id.secAudio,
        R.id.hdrFerr to R.id.secFerr,
        R.id.hdrAdv to R.id.secAdv,
        R.id.hdrInfo to R.id.secInfo
    )
    internal var selectedSection = 0
    internal var sheetOpen = false // retrato: a folha de ajustes começa fechada e abre sobre o visor

    // retrato = folha sobre o visor; paisagem (tem sidePane) = coluna lateral sempre aberta
    internal val sheetMode get() = findViewById<View>(R.id.sidePane) == null

    // ---------- Ferramentas de exposição ----------
    internal val ui = Handler(Looper.getMainLooper())
    internal var analysisRequestId = 0L
    internal var analysisLastGoodAt = 0L
    internal var analysisFallbackAt = 0L
    internal var analysisCopyFailedUntil = 0L
    internal var analysisCopyFailedSurface = 0
    internal var analysisPixels = IntArray(0)
    internal var analysisLuma = IntArray(0)
    @Volatile internal var analysisBusy = false
    internal val pro = ProTools()
    internal val proTick: Runnable = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            ui.postDelayed(this, proTickOnce())
        }
    }

    internal val analysisRunnable = object : Runnable {
        override fun run() {
            try { analyzeFrame() } catch (_: Exception) {}
            scheduleAnalysis()
        }
    }

    // ---------- Ciclo de vida ----------
    override fun onResume() {
        if (pro.isReady) ui.post(proTick)
        super.onResume()
        steadyResumed = true
        filmPanel?.resumeStrip()
        syncSteady()
        sessions.resume()
        (getSystemService(DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displayListener, null)
        if (orientationListener.canDetectOrientation()) orientationListener.enable()
        ui.removeCallbacks(hudRunnable); ui.post(hudRunnable)
        refreshAudioMeter()
        startAnalysis()
        applyMonitorLut()
        thread = HandlerThread("cam").also { it.start(); handler = Handler(it.looper) }
        if (texture.isAvailable && camera == null &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera()
        }
        refreshGalleryThumb()
        if (voiceOn) voice.start()
        updates.resume()
    }

    override fun onPause() {
        updates.pause()
        clearKncsCompare()
        steadyResumed = false
        calibration.cancel(false)
        film.steady.configure(0,false)
        selfie.cancel()
        if (kLogReady) klog.cancelMeasurement()
        cancelNightPhoto?.invoke()
        pullAnimator?.cancel()
        closeCameraSettings()
        voice.stop()
        orientationListener.disable()
        audioMeter?.stop(); audioMeter = null
        ui.removeCallbacks(meterRunnable)
        ui.removeCallbacks(hudRunnable)
        cancelCountdown()
        ui.removeCallbacks(busyGuard)
        photoBusy = false
        torchOn = false
        updateFlashUi()
        ui.removeCallbacks(proTick)
        ui.removeCallbacks(analysisRunnable)
        analysisGeneration++
        meterEnabled = false
        meterTarget = null
        ui.removeCallbacks(liveRunnable)
        ui.removeCallbacks(closeFloatRunnable)
        pullAnimator?.cancel()
        (getSystemService(DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener)
        filmPanel?.pauseStrip()
        sessions.pause()
        postProfile.leave()
        imageReader?.close(); imageReader = null; jpegSize = null
        film.releaseCamera()
        thread?.quitSafely(); thread = null; handler = null
        super.onPause()
    }

    // usados pelas extensões (isInitialized só é acessível dentro da classe)
    internal val isAdvReady get() = ::adv.isInitialized
    internal val isAudioMeterViewReady get() = ::audioMeterView.isInitialized
    internal val isCharsReady get() = ::chars.isInitialized
    internal val isFabIsoReady get() = ::fabIso.isInitialized
    internal val isFilmReady get() = ::film.isInitialized
    internal val isFloatPanelReady get() = ::floatPanel.isInitialized
    internal val isPreviewSizeReady get() = ::previewSize.isInitialized
    internal val isSpAudMicReady get() = ::spAudMic.isInitialized
    internal val isSpCodecReady get() = ::spCodec.isInitialized
    internal val isSpForceResReady get() = ::spForceRes.isInitialized
    internal val isSpFpsReady get() = ::spFps.isInitialized
    internal val isSpHdrReady get() = ::spHdr.isInitialized
    internal val isSpResReady get() = ::spRes.isInitialized
    internal val isSwHistReady get() = ::swHist.isInitialized
    internal val isSwManualReady get() = ::swManual.isInitialized
    internal val isSwMonLutReady get() = ::swMonLut.isInitialized
    internal val isSwPeakingReady get() = ::swPeaking.isInitialized
    internal val isTvForceInfoReady get() = ::tvForceInfo.isInitialized
    internal val isVideoSizeReady get() = ::videoSize.isInitialized

    internal companion object {
        const val LOW_OFF = 0
        const val LOW_STACK = 1
        const val LOW_NIGHT = 2
        const val MODE_PHOTO = 0
        const val MODE_VIDEO = 1
        const val LEGACY_MODE_MANUAL = 2
        const val MODE_ANALOG = 3
        const val REQ_LUT = 7301
        const val FLOAT_NONE = 0
        const val FLOAT_ISO = 1
        const val FLOAT_SHUTTER = 2
        const val FLOAT_EV = 3
    }
}
