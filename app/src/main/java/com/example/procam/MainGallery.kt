package com.example.procam

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.widget.ImageView

internal data class GalleryItem(val uri: Uri, val video: Boolean, val date: Long, val id: Long)

// O app não solicita acesso geral à biblioteca. O MediaStore restringe as consultas
// às capturas acessíveis a esta instalação. Nunca anunciar arquivos ainda em gravação.
internal fun ContentResolver.kitsuMedia(latest: Boolean = false): List<GalleryItem> {
    val items = mutableListOf<GalleryItem>()
    val id = MediaStore.MediaColumns._ID
    val date = MediaStore.MediaColumns.DATE_ADDED
    val args = Bundle().apply {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.IS_PENDING} = 0")
        putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "$date DESC, $id DESC")
        if (latest) putInt(ContentResolver.QUERY_ARG_LIMIT, 1)
    }
    fun read(base: Uri, video: Boolean) {
        try {
            query(base, arrayOf(id, date), args, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val key = cursor.getLong(0)
                    items.add(GalleryItem(ContentUris.withAppendedId(base, key), video, cursor.getLong(1), key))
                    if (latest) break
                }
            }
        } catch (_: RuntimeException) { /* Uma coleção pode estar desmontada. */ }
    }
    read(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false)
    read(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
    items.sortWith(compareByDescending<GalleryItem> { it.date }.thenByDescending { it.id })
    return if (latest) items.take(1) else items
}

internal fun MainActivity.refreshGalleryThumb() = setGalleryThumb(null)

internal fun MainActivity.setGalleryThumb(uri: Uri?) {
    runOnUiThread {
        if (isDestroyed || isFinishing || ioExec.isShutdown) return@runOnUiThread
        val generation = ++galleryGeneration
        ioExec.execute {
            val target = uri ?: contentResolver.kitsuMedia(latest = true).firstOrNull()?.uri
            val bitmap = try {
                target?.let { contentResolver.loadThumbnail(it, Size(192, 192), null) }
            } catch (_: Exception) { null }
            runOnUiThread {
                if (!isDestroyed && !isFinishing && generation == galleryGeneration) bindGalleryThumb(bitmap)
            }
        }
    }
}

internal fun MainActivity.bindGalleryThumb(bitmap: Bitmap?) {
    val image = findViewById<ImageView>(R.id.btnGallery) ?: return
    val inset = if (bitmap == null) dpPx(9) else 0
    image.setPadding(inset, inset, inset, inset)
    image.scaleType = if (bitmap == null) ImageView.ScaleType.CENTER_INSIDE else ImageView.ScaleType.CENTER_CROP
    if (bitmap == null) image.setImageResource(R.drawable.ic_gallery_placeholder) else image.setImageBitmap(bitmap)
    image.displayDescription = if (bitmap == null) "Galeria" else "Última captura, abrir galeria"
}

internal fun MainActivity.openGallery() {
    if (recording) { toast("Pare a gravação para abrir a galeria"); return }
    startActivity(Intent(this, GalleryActivity::class.java))
}
