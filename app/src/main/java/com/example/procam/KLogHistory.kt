package com.example.procam

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.util.Size
import androidx.appcompat.app.AlertDialog

/** Local hints only. A successful preflight never bypasses the next one. */
internal class KLogHistory(private val a:MainActivity, private val out:Size) {
    private val prefs=a.getSharedPreferences("klog-probes-13",0)
    private val id=listOf(Build.FINGERPRINT,a.cameraId,a.lensKey,a.videoSize,out,a.fps,
        a.codecMime(a.spCodec.selectedItemPosition),a.swManual.isChecked).joinToString("|")
    private val good="good.$id"
    private val bad="failed.$id"
    val preferred get()=prefs.getString(good,null)
    val cooling get()=KLogPolicy.cooling(System.currentTimeMillis(),prefs.getLong(bad,0))
    fun accepted(stream:RawStream,detail:String) {
        prefs.edit().putString(good,stream.id).remove(bad).apply()
    }
    fun rejected(detail:String) {
        prefs.edit().remove(good).putLong(bad,System.currentTimeMillis()).apply()
    }
}
