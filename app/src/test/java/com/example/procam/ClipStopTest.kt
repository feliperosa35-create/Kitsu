package com.example.procam

import android.content.*
import android.media.MediaRecorder
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ClipStopTest {
    private class SlowRecorder : MediaRecorder() {
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val releases = AtomicInteger()
        val stops = AtomicInteger()
        @Volatile var thread: Thread? = null
        override fun stop() {
            stops.incrementAndGet()
            thread = Thread.currentThread()
            entered.countDown()
            if (!proceed.await(5, TimeUnit.SECONDS)) error("A interface não respondeu")
        }
        override fun release() { releases.incrementAndGet() }
    }

    @Test fun responsiveDuringSlowStop() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        a.findViewById<View>(R.id.modeVideo).performClick()
        val recorder = SlowRecorder()
        val uri = Uri.parse("content://kitsutest/videos/1")
        val updates = AtomicInteger()
        val wrongThread = AtomicInteger()
        val provider = object: ContentProvider() {
            override fun onCreate() = true
            override fun query(u: Uri,p: Array<out String>?,s: String?,v: Array<out String>?,o: String?) = null
            override fun getType(u: Uri) = "video/mp4"
            override fun insert(u: Uri,v: ContentValues?) = null
            override fun delete(u: Uri,s: String?,v: Array<out String>?) = 0
            override fun update(u: Uri,v: ContentValues?,s: String?,args: Array<out String>?): Int {
                if (Looper.myLooper() === Looper.getMainLooper()) wrongThread.incrementAndGet()
                if (u == uri && v?.getAsInteger(MediaStore.MediaColumns.IS_PENDING) == 0) updates.incrementAndGet()
                return 1
            }
        }
        provider.attachInfo(a,android.content.pm.ProviderInfo().apply { authority="kitsutest" })
        ShadowContentResolver.registerProviderInternal("kitsutest",provider)
        val file=File.createTempFile("clip", ".mp4", a.cacheDir).apply { writeBytes(ByteArray(400)) }
        a.outUri=uri
        a.outPfd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_WRITE)
        a.recording=true
        a.shutterRecording=true
        a.recorder=recorder
        a.setRecordingUi(true)
        try {
            a.onShutter()
            assertTrue(recorder.entered.await(3,TimeUnit.SECONDS))
            assertNotSame(Thread.currentThread(), recorder.thread)
            // A fila principal precisa responder mesmo com o gravador parado na barreira.
            var responsive = false
            a.ui.post { responsive = true }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(responsive)
            assertTrue(a.clipSaving)
            assertFalse(a.detachingClip)
            assertFalse(a.btnRec.isEnabled)
            assertEquals("Salvando…",a.tvRecTimer.text.toString())
            assertNull(a.outUri)
            assertNull(a.recorder)
            assertEquals(0,updates.get())
            a.onShutter()
            a.stopRecording()
            assertEquals(1,recorder.stops.get())
        } finally {
            recorder.proceed.countDown()
        }
        clipFinalizer.submit {}.get(5,TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1,recorder.releases.get())
        assertEquals(1,updates.get())
        assertEquals(0,wrongThread.get())
        assertFalse(a.clipSaving)
        assertTrue(a.btnRec.isEnabled)
        assertEquals("Gravar vídeo",a.btnRec.contentDescription)
        assertEquals(View.GONE,a.tvRecTimer.visibility)
        file.delete()
        controller.destroy()
    }

    @Test fun cancelBeforeRecorderStarts() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        val recorder = SlowRecorder()
        a.recorder=recorder
        a.recording=true
        a.shutterRecording=false
        a.requestClipStop()
        a.stopRecording()
        controller.destroy()
        clipFinalizer.submit {}.get(5,TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0,recorder.stops.get())
        assertEquals(1,recorder.releases.get())
        assertNull(a.recorder)
    }
}
