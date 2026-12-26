package com.example.procam

import android.content.*
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class MediaOrderTest {
    @Test fun newestFirst() {
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun insert(uri: Uri, values: ContentValues?) = null
            override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
            override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
            override fun getType(uri: Uri) = null
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                               args: Array<out String>?, order: String?): MatrixCursor {
                assertEquals("is_pending = 0", selection)
                assertEquals("date_added DESC, _id DESC", order)
                return MatrixCursor(arrayOf("_id","date_added")).apply {
                    if (uri == MediaStore.Video.Media.EXTERNAL_CONTENT_URI) {
                        addRow(arrayOf(29,180))
                        addRow(arrayOf(24,101))
                    } else {
                        addRow(arrayOf(28,180))
                        addRow(arrayOf(27,173))
                    }
                }
            }
        }
        val app = RuntimeEnvironment.getApplication()
        provider.attachInfo(app,android.content.pm.ProviderInfo().apply { authority="media" })
        ShadowContentResolver.registerProviderInternal("media",provider)
        val list = app.contentResolver.kitsuMedia()
        assertEquals(listOf(29L,28L,27L,24L),list.map { it.id })
        assertTrue(list.first().video)
        assertEquals(list.take(1),app.contentResolver.kitsuMedia(latest=true))
    }
}
