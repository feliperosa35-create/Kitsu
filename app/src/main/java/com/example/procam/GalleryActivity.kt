package com.example.procam

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.Executors
import kotlin.math.abs

/** Galeria própria: grade de miniaturas e visor em tela cheia, só com os arquivos criados pelo app. */
class GalleryActivity : AppCompatActivity() {

    private var items = listOf<GalleryItem>()
    private var current = -1          // -1 = grade
    private var cropped = false
    private var library = emptyList<GalleryItem>()
    private var filter = 0
    private val filters = listOf("Recentes", "Fotos", "Vídeos")
    private val selected = linkedSetOf<Uri>()
    private var selecting = false
    private var generation = 0
    private lateinit var left: TextView
    private lateinit var titleView: TextView
    private lateinit var right: TextView
    private lateinit var stage: FrameLayout
    private var player: VideoView? = null
    private var controls: MediaController? = null
    private var restoreUri: String? = null

    private val io = Executors.newFixedThreadPool(3)
    private var fullImage: java.util.concurrent.Future<*>? = null
    private val tileLoads = java.util.WeakHashMap<ImageView, java.util.concurrent.Future<*>>()
    internal val thumbs: LruCache<Uri, Bitmap> = object : LruCache<Uri, Bitmap>(minOf(20L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: Uri, value: Bitmap) = value.byteCount
    }

    internal lateinit var grid: GridView
        private set
    private lateinit var empty: TextView
    private lateinit var gridPage: LinearLayout
    private lateinit var viewer: LinearLayout
    private lateinit var photo: ImageView
    private lateinit var play: TextView
    private lateinit var counter: TextView
    private lateinit var viewerTop: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var stripScroll: HorizontalScrollView

    private val deleteRequest = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) load()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(UiLanguage.context(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreUri = savedInstanceState?.getString("open")
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = FrameLayout(this)
        root.background = paperTexture()
        filter = (savedInstanceState?.getInt("filter") ?: 0).coerceIn(filters.indices)
        selecting = savedInstanceState?.getBoolean("selecting") ?: false
        savedInstanceState?.getStringArrayList("selection")?.forEach { selected.add(Uri.parse(it)) }
        buildGrid()
        buildViewer()
        root.addView(gridPage, FrameLayout.LayoutParams(-1, -1))
        root.addView(viewer, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            gridPage.setPadding(b.left, b.top, b.right, b.bottom)
            viewerTop.setPadding(dp(8) + b.left, b.top, dp(8) + b.right, 0)
            panel.setPadding(b.left, dp(12), b.right, dp(8) + b.bottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    current >= 0 -> showGrid()
                    selecting -> cancelSelection()
                    else -> finish()
                }
            }
        })
        showGrid()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("filter", filter)
        outState.putBoolean("selecting", selecting)
        outState.putStringArrayList("selection", ArrayList(selected.map { it.toString() }))
        items.getOrNull(current)?.let { outState.putString("open", it.uri.toString()) }
    }

    override fun onPause() {
        stopVideo()
        super.onPause()
    }

    override fun onDestroy() {
        generation++
        stopVideo()
        thumbs.evictAll()
        io.shutdownNow()
        super.onDestroy()
    }

    // ---------- Montagem ----------
    private fun label(text: String, size: Float, color: Int) = TextView(this).apply {
        this.displayText = text
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        minWidth = dp(48)
        minHeight = dp(48)
    }

    private fun buildGrid() {
        gridPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val ink = getColor(R.color.ice_ink)
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        fun action(name: String, alignment: Int) = label(name, 14f, getColor(R.color.ice_note)).apply {
            gravity = alignment or Gravity.CENTER_VERTICAL
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        left = action("Voltar", Gravity.START).apply {
            setOnClickListener { if (selecting) cancelSelection() else finish() }
        }
        titleView = label("", 17f, ink).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(11, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            setOnClickListener {
                PopupMenu(this@GalleryActivity, this, Gravity.CENTER).apply {
                    this@GalleryActivity.filters.forEachIndexed { i, text -> menu.add(0, i, i, uiText(text)) }
                    setOnMenuItemClickListener { changeFilter(it.itemId); true }
                    show()
                }
            }
        }
        right = action("Selecionar", Gravity.END).apply {
            setOnClickListener {
                if (selecting) share(items.filter { it.uri in selected })
                else { selecting = true; updateBar() }
            }
        }
        bar.addView(left, LinearLayout.LayoutParams(dp(82), dp(48)))
        bar.addView(titleView, LinearLayout.LayoutParams(0, dp(48), 1f))
        bar.addView(right, LinearLayout.LayoutParams(dp(82), dp(48)))
        gridPage.addView(bar)

        grid = GridView(this).apply {
            numColumns = 2
            horizontalSpacing = dp(5)
            verticalSpacing = dp(5)
            setPadding(dp(10), dp(2), dp(10), dp(12))
            isVerticalScrollBarEnabled = false
            selector = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            adapter = object : BaseAdapter() {
                override fun getCount() = items.size
                override fun getItem(position: Int) = items[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, old: View?, parent: ViewGroup): View {
                    val tile = old as? Tile ?: Tile()
                    tile.bind(items[position])
                    return tile
                }
            }
            setOnItemClickListener { _, _, position, _ ->
                if (selecting) toggle(position) else open(position)
            }
            setOnItemLongClickListener { _, _, position, _ ->
                selecting = true
                toggle(position)
                true
            }
        }
        empty = label("Suas fotos e vídeos do Kitsu aparecem aqui", 14f, getColor(R.color.ice_note))
        empty.visibility = View.GONE
        empty.setPadding(dp(24),0,dp(24),0)
        updateBar()
        val holder = FrameLayout(this)
        holder.addView(grid, FrameLayout.LayoutParams(-1, -1))
        holder.addView(empty, FrameLayout.LayoutParams(-1, -1))
        gridPage.addView(holder, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun buildViewer() {
        viewer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.ice_bg_deep))
            isClickable = true
        }
        val white = getColor(R.color.ice_white)
        stage = FrameLayout(this)
        photo = ImageView(this)
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val item = items.getOrNull(current) ?: return true
                if (item.video) playVideo(item) else {
                    cropped = !cropped
                    photo.scaleType = if (cropped) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                }
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (abs(vx) > abs(vy)) {
                    val next = current + if (vx < 0) 1 else -1
                    if (next in items.indices) open(next)
                }
                return true
            }
        })
        photo.setOnTouchListener { _, e -> gestures.onTouchEvent(e) }
        stage.addView(photo, FrameLayout.LayoutParams(-1, -1))

        play = label("▶", 28f, white).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99201D1A.toInt()) }
            displayDescription = "Reproduzir vídeo"
            setOnClickListener { items.getOrNull(current)?.let { playVideo(it) } }
        }
        stage.addView(play, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))

        viewerTop = LinearLayout(this)
        viewerTop.addView(label("‹", 30f, white).apply {
            setShadowLayer(6f, 0f, 1f, 0x99000000.toInt())
            displayDescription = "Voltar à grade"
            setOnClickListener { showGrid() }
        })
        counter = label("", 13f, white).apply { setShadowLayer(6f, 0f, 1f, 0x99000000.toInt()) }
        viewerTop.addView(counter, LinearLayout.LayoutParams(0, dp(48), 1f))
        viewerTop.addView(View(this), LinearLayout.LayoutParams(dp(48), dp(48)))
        stage.addView(viewerTop, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        viewer.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        val ink = getColor(R.color.ice_ink)
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = paperTexture()
        }
        strip = LinearLayout(this).apply { setPadding(dp(10), 0, dp(10), 0) }
        stripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        }
        panel.addView(stripScroll, LinearLayout.LayoutParams(-1, dp(56)))

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun slot(view: View, width: Int, height: Int) {
            val box = FrameLayout(this)
            box.addView(view, FrameLayout.LayoutParams(width, height, Gravity.CENTER))
            actions.addView(box, LinearLayout.LayoutParams(0, dp(84), 1f))
        }
        slot(label("Compartilhar", 13f, ink).apply { setOnClickListener { share() } }, -2, dp(48))
        slot(ImageView(this).apply {
            setImageResource(R.drawable.ic_camera_photo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ink) }
            displayDescription = "Voltar à câmera"
            setOnClickListener { finish() }
        }, dp(60), dp(60))
        slot(label("Excluir", 13f, ink).apply { setOnClickListener { confirmDelete() } }, -2, dp(48))
        panel.addView(actions)
        viewer.addView(panel)
    }

    /** Miniatura quadrada de cantos arredondados. */
    private inner class Tile : FrameLayout(this@GalleryActivity) {
        private val image = PaperThumb(context)
        private val check = label("", 13f, getColor(R.color.ice_white)).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), getColor(R.color.ice_white))
            }
        }
        private val badge = label("▶", 14f, getColor(R.color.ice_white))

        init {
            image.scaleType = ImageView.ScaleType.CENTER_CROP
            image.setBackgroundColor(getColor(R.color.ice_frost))
            addView(image, LayoutParams(-1, -1))
            badge.setShadowLayer(6f, 0f, 1f, 0xCC000000.toInt())
            addView(badge, LayoutParams(dp(36), dp(36), Gravity.BOTTOM or Gravity.END))
            addView(check, LayoutParams(dp(27), dp(27), Gravity.TOP or Gravity.END).apply {
                setMargins(0,dp(8),dp(8),0)
            })
        }

        fun bind(item: GalleryItem) {
            badge.visibility = if (item.video) View.VISIBLE else View.GONE
            val chosen = item.uri in selected
            check.visibility = if (selecting) View.VISIBLE else View.GONE
            check.displayText = if (chosen) "✓" else ""
            (check.background as GradientDrawable).setColor(if (chosen) getColor(R.color.ice_ink) else 0x44000000)
            image.alpha = if (chosen) 0.77f else 1f
            displayDescription = (if (item.video) "Vídeo" else "Foto") +
                (if (chosen) ", seleção ativa" else "")
            thumbnail(image, item.uri)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            super.onMeasure(widthMeasureSpec, widthMeasureSpec)
    }

    private fun updateBar() {
        left.displayText = if (selecting) "Cancelar" else "Voltar"
        titleView.displayText = if (selecting) "${selected.size} de ${items.size}" else filters[filter] + "  ⌄"
        titleView.isEnabled = !selecting
        titleView.displayDescription = if (selecting) "${selected.size} selecionados" else "Filtrar, ${filters[filter]}"
        right.displayText = if (selecting) "Enviar" else "Selecionar"
        right.isEnabled = if (selecting) selected.isNotEmpty() else items.isNotEmpty()
        right.alpha = if (right.isEnabled) 1f else 0.45f
        (grid.adapter as BaseAdapter).notifyDataSetChanged()
    }

    private fun toggle(position: Int) {
        val uri = items.getOrNull(position)?.uri ?: return
        if (!selected.add(uri)) selected.remove(uri)
        updateBar()
    }

    private fun cancelSelection() {
        selecting = false
        selected.clear()
        updateBar()
    }

    internal fun changeFilter(index: Int) {
        filter = index
        renderItems(library)
        grid.setSelection(0)
    }

    private fun load() {
        if (io.isShutdown) return
        val request = ++generation
        io.execute {
            val found = contentResolver.kitsuMedia()
            runOnUiThread {
                if (!isDestroyed && !isFinishing && generation == request) renderItems(found)
            }
        }
    }

    internal fun renderItems(found: List<GalleryItem>) {
        val openUri = restoreUri ?: items.getOrNull(current)?.uri?.toString()
        val oldPosition = current
        restoreUri = null
        library = found
        items = when (filter) {
            1 -> found.filterNot { it.video }
            2 -> found.filter { it.video }
            else -> found
        }
        if (selecting) {
            selected.retainAll(items.mapTo(hashSetOf()) { it.uri })
            if (items.isEmpty()) selecting = false
        }
        updateBar()
        empty.displayText = when (filter) {
            1 -> "Suas fotos do Kitsu aparecem aqui."
            2 -> "Seus vídeos do Kitsu aparecem aqui."
            else -> "Suas fotos e vídeos do Kitsu aparecem aqui."
        }
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        val again = if (openUri == null) -1 else items.indexOfFirst { it.uri.toString() == openUri }
        when {
            again >= 0 -> open(again)
            openUri != null && items.isNotEmpty() -> open(oldPosition.coerceIn(0, items.lastIndex))
            else -> showGrid()
        }
    }

    private fun thumbnail(view: ImageView, uri: Uri) {
        tileLoads.remove(view)?.cancel(false)
        view.tag = uri
        val cached = thumbs.get(uri)
        view.scaleType = ImageView.ScaleType.CENTER_CROP
        view.setImageBitmap(cached)
        if (cached != null || io.isShutdown) return
        tileLoads[view] = io.submit {
            val bitmap = thumbs.get(uri) ?: try {
                contentResolver.loadThumbnail(uri, Size(384, 384), null)
            } catch (_: Exception) { null }
            if (bitmap != null) thumbs.put(uri, bitmap)
            runOnUiThread {
                if (!isDestroyed && view.tag == uri) {
                    if (bitmap != null) view.setImageBitmap(bitmap)
                    else {
                        view.scaleType = ImageView.ScaleType.CENTER_INSIDE
                        view.setImageResource(R.drawable.ic_gallery_placeholder)
                    }
                }
            }
        }
    }

    // A faixa usa só os vizinhos da imagem aberta, para não criar centenas de views.
    private fun buildStrip() {
        clearStrip()
        if (current !in items.indices) return
        for (i in maxOf(0, current - 12)..minOf(items.lastIndex, current + 12)) {
            val frame = FrameLayout(this)
            val image = PaperThumb(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            thumbnail(image, items[i].uri)
            if (i == current) frame.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setStroke(dp(2), getColor(R.color.ice_ink))
            }
            frame.addView(image, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER))
            frame.displayDescription = "Item ${i + 1}"
            frame.setOnClickListener { open(i) }
            strip.addView(frame, LinearLayout.LayoutParams(dp(54), dp(54)))
            if (i == current) frame.post {
                stripScroll.smoothScrollTo(frame.left - (stripScroll.width - frame.width) / 2, 0)
            }
        }
    }

    // ---------- Navegação ----------
    private fun systemBars(darkStatus: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run {
        isAppearanceLightStatusBars = darkStatus
        isAppearanceLightNavigationBars = true
    }

    private fun clearStrip() {
        for (i in 0 until strip.childCount) {
            val image = (strip.getChildAt(i) as FrameLayout).getChildAt(0) as ImageView
            tileLoads.remove(image)?.cancel(false)
        }
        strip.removeAllViews()
    }

    private fun showGrid() {
        stopVideo()
        fullImage?.cancel(false)
        clearStrip()
        current = -1
        viewer.visibility = View.GONE
        gridPage.visibility = View.VISIBLE
        photo.tag = null
        photo.setImageDrawable(null)
        systemBars(true)
    }

    private fun open(position: Int) {
        val item = items.getOrNull(position) ?: return showGrid()
        stopVideo()
        current = position
        cropped = false
        photo.scaleType = ImageView.ScaleType.FIT_CENTER
        gridPage.visibility = View.GONE
        viewer.visibility = View.VISIBLE
        systemBars(false)
        counter.displayText = "${position + 1} / ${items.size}"
        play.visibility = if (item.video) View.VISIBLE else View.GONE
        photo.displayDescription = if (item.video) "Vídeo" else "Foto"
        buildStrip()
        photo.tag = item.uri
        photo.setImageBitmap(thumbs.get(item.uri))   // prévia enquanto a imagem grande carrega
        val limit = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        fullImage?.cancel(false)
        fullImage = io.submit {
            val bitmap = try {
                if (item.video) contentResolver.loadThumbnail(item.uri, Size(limit, limit), null)
                else ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, item.uri)) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > limit) decoder.setTargetSize(
                        maxOf(1, info.size.width * limit / longest), maxOf(1, info.size.height * limit / longest))
                }
            } catch (_: Exception) { null }
            runOnUiThread {
                if (!isDestroyed && photo.tag == item.uri) {
                    if (bitmap != null) photo.setImageBitmap(bitmap)
                    else if (photo.drawable == null && !item.video)
                        localizedToast(this, "Prévia indisponível", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ---------- Ações ----------
    private fun mime(item: GalleryItem) = contentResolver.getType(item.uri) ?: if (item.video) "video/*" else "image/*"

    private fun stopVideo() {
        val video = player ?: return
        player = null
        controls?.hide()
        controls = null
        video.stopPlayback()
        stage.removeView(video)
        photo.visibility = View.VISIBLE
        play.visibility = View.VISIBLE
    }

    private fun playVideo(item: GalleryItem) {
        if (player != null) return
        val video = VideoView(this)
        player = video
        stage.addView(video, 1, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        photo.visibility = View.INVISIBLE
        play.visibility = View.GONE
        controls = MediaController(this)
        video.setMediaController(controls)
        video.setOnCompletionListener { if (player == video) stopVideo() }
        video.setOnErrorListener { _, _, _ ->
            video.post {
                if (player == video) {
                    stopVideo()
                    localizedToast(this, "Não foi possível reproduzir este vídeo", Toast.LENGTH_SHORT).show()
                }
            }
            true
        }
        try {
            video.setVideoURI(item.uri)
            video.start()
        } catch (_: RuntimeException) {
            stopVideo()
            localizedToast(this, "Não foi possível reproduzir este vídeo", Toast.LENGTH_SHORT).show()
        }
    }

    private fun share(files: List<GalleryItem> = listOfNotNull(items.getOrNull(current))) {
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { it.uri })
        val send = if (files.size == 1) {
            Intent(Intent.ACTION_SEND).setType(mime(files.first())).putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            val type = when {
                files.all { it.video } -> "video/*"
                files.none { it.video } -> "image/*"
                else -> "*/*"
            }
            Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        send.clipData = android.content.ClipData.newRawUri("Kitsu", uris.first()).apply {
            for (index in 1 until uris.size) addItem(android.content.ClipData.Item(uris[index]))
        }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(send, "Compartilhar"))
        } catch (_: RuntimeException) {
            localizedToast(this, "Não foi possível compartilhar a seleção", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDelete() {
        stopVideo()
        val item = items.getOrNull(current) ?: return
        AlertDialog.Builder(this)
            .setUiMessage(if (item.video) "Excluir este vídeo do aparelho?" else "Excluir esta foto do aparelho?")
            .setUiNegativeButton("Cancelar", null)
            .setUiPositiveButton("Excluir") { _, _ -> delete(item) }
            .show()
    }

    private fun delete(item: GalleryItem) {
        io.execute {
            var needsConsent = false
            val removed = try {
                contentResolver.delete(item.uri, null, null) > 0
            } catch (_: SecurityException) {
                needsConsent = true
                false
            } catch (_: RuntimeException) { false }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (removed) {
                    thumbs.remove(item.uri)
                    load()
                    return@runOnUiThread
                }
                if (needsConsent && Build.VERSION.SDK_INT >= 30) {
                    try {
                        val request = MediaStore.createDeleteRequest(contentResolver, listOf(item.uri))
                        deleteRequest.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        return@runOnUiThread
                    } catch (_: RuntimeException) { /* Arquivo indisponível. */ }
                }
                localizedToast(this, "Não foi possível excluir", Toast.LENGTH_SHORT).show()
                load()
            }
        }
    }
}
