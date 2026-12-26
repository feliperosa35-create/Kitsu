package com.example.procam

import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.*
import android.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@Config(sdk=[35], qualifiers="w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class GalleryTest {
    private fun layout(root: View) {
        repeat(3) {
            root.forceLayout()
            root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
            root.layout(0,0,720,1600)
        }
    }
    private fun View.tree(): List<View> = listOf(this) +
        if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).tree() } else emptyList()

    @Test fun galleryFlow() {
        val dir = File(System.getenv("ICE_CHECKS") ?: "build/reports/kitsu-gallery").also { it.mkdirs() }
        val src = File(dir, "sea.webp")
        val sea = if (src.exists()) requireNotNull(BitmapFactory.decodeFile(src.path)) else
            Bitmap.createBitmap(1536,1152,Bitmap.Config.ARGB_8888).apply {
                Canvas(this).drawPaint(Paint().apply {
                    shader = LinearGradient(0f,0f,0f,1152f,0xFFE5DFCF.toInt(),0xFF213851.toInt(),Shader.TileMode.CLAMP)
                })
            }
        fun sample(i: Int) = when (i) {
            6 -> Bitmap.createBitmap(sea,296,270,420,420)
            7 -> Bitmap.createBitmap(sea,290,475,315,315)
            else -> Bitmap.createBitmap(sea,843 + i%2*232,240 + i/2*233,226,226)
        }
        val output = Bitmap.createBitmap(1536,1664,Bitmap.Config.ARGB_8888)
        output.eraseColor(Color.rgb(230,220,211))
        val board = Canvas(output)
        fun draw(root: View, x: Float) {
            board.save()
            board.translate(x,32f)
            board.clipPath(Path().apply { addRoundRect(0f,0f,720f,1600f,46f,46f,Path.Direction.CW) })
            root.draw(board)
            board.restore()
        }

        val camera = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = camera.get()
        val view = a.findViewById<FrameLayout>(android.R.id.content)
        val image = ImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(Bitmap.createBitmap(sea,289,244,471,553))
        }
        a.findViewById<FrameLayout>(R.id.previewContainer).addView(image,2,FrameLayout.LayoutParams(-1,-1))
        val button = a.findViewById<ImageView>(R.id.btnGallery)
        a.bindGalleryThumb(sample(0))
        layout(view)
        assertTrue(button.clipToOutline)
        assertEquals(96,button.width)
        assertEquals(ImageView.ScaleType.CENTER_CROP,button.scaleType)
        draw(view,32f)
        button.performClick()
        assertEquals(GalleryActivity::class.java.name,shadowOf(a).nextStartedActivity.component?.className)
        a.bindGalleryThumb(null)
        assertEquals(ImageView.ScaleType.CENTER_INSIDE,button.scaleType)
        camera.destroy()

        val controller = Robolectric.buildActivity(GalleryActivity::class.java).create().start()
        val g = controller.get()
        val root = g.findViewById<FrameLayout>(android.R.id.content)
        val grid = g.grid
        fun text(name: String) = root.tree().filterIsInstance<TextView>().first { it.text.toString()==name }
        fun tap(pos: Int) { grid.performItemClick(grid.getChildAt(pos),pos,pos.toLong()) }
        val items = (0..7).map { i ->
            val uri = Uri.parse("content://test/kitsu/$i")
            g.thumbs.put(uri,sample(i))
            GalleryItem(uri,i==1,100L-i,10L-i)
        }
        // Imagem horizontal no provedor de teste, diferente da miniatura quadrada.
        val stream = java.io.ByteArrayOutputStream()
        Bitmap.createBitmap(sea,300,480,400,200).compress(Bitmap.CompressFormat.PNG,100,stream)
        shadowOf(g.contentResolver).registerInputStream(items.first().uri,stream.toByteArray().inputStream())
        g.renderItems(items)
        layout(root)
        assertEquals(2,grid.numColumns)
        assertEquals(8,grid.count)
        assertEquals(grid.getChildAt(0).width, grid.getChildAt(0).height)
        assertTrue(grid.getChildAt(0).width > 300)
        draw(root,784f)
        File(dir,"Kitsu_Paper_Galeria.png").outputStream().use { output.compress(Bitmap.CompressFormat.PNG,100,it) }
        tap(0)
        layout(root)
        assertEquals(View.GONE, (grid.parent.parent as View).visibility)
        assertEquals("1 / 8",text("1 / 8").text)
        val full = root.tree().filterIsInstance<ImageView>().first { it.contentDescription=="Foto" }
        assertEquals(ImageView.ScaleType.FIT_CENTER,full.scaleType)
        val until = System.nanoTime() + 3_000_000_000L
        while (full.drawable.intrinsicWidth == full.drawable.intrinsicHeight && System.nanoTime() < until) {
            Thread.sleep(15)
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        assertEquals(full.drawable.intrinsicWidth,2*full.drawable.intrinsicHeight)
        root.tree().first { it.contentDescription=="Item 2" }.performClick()
        assertEquals(View.VISIBLE,root.tree().first { it.contentDescription=="Reproduzir vídeo" }.visibility)
        g.onBackPressedDispatcher.onBackPressed()
        layout(root)
        assertEquals(View.VISIBLE,(grid.parent.parent as View).visibility)
        text("Selecionar").performClick()
        assertFalse(text("Enviar").isEnabled)
        tap(0)
        tap(1)
        assertTrue(text("Enviar").isEnabled)
        text("Enviar").performClick()
        val intent = shadowOf(g).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT,Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE,intent.action)
        assertEquals(2,intent.clipData?.itemCount)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        text("Cancelar").performClick()
        g.changeFilter(1)
        assertEquals(7,grid.count)
        g.changeFilter(2)
        assertEquals(1,grid.count)
        g.renderItems(emptyList())
        assertEquals(0,grid.count)
        assertEquals(View.VISIBLE,text("Seus vídeos do Kitsu aparecem aqui.").visibility)
        controller.stop().destroy()
    }
}
