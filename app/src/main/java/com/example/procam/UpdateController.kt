package com.example.procam

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.Locale

/** A read-only checker on its own worker. Never launches another app automatically. */
internal class UpdateController(private val act:MainActivity) {
    private val prefs=act.getSharedPreferences("kitsu_updates",0)
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor { task -> Thread(task,"kitsu-update").apply { isDaemon=true } }
    private val button get()=act.findViewById<TextView>(R.id.btnUpdate)
    private var resumed=false
    private var destroyed=false
    private var checking=false
    private var attempted=false
    private var failed=false
    private var candidate:UpdatePolicy.Candidate?=null
    private var dialog:AlertDialog?=null
    private var status:TextView?=null
    private var installed:UpdatePolicy.Installed?=null
    private var versionName=""
    private var autoRetries=0
    private val autoCheck=object:Runnable {
        override fun run() {
            if(!resumed || !prefs.getBoolean("automatic",true)) return
            if(idle()) check(false)
            else if(autoRetries++<6) main.postDelayed(this,10_000)
        }
    }

    @Suppress("DEPRECATION")
    fun setup() {
        val info=runCatching { act.packageManager.getPackageInfo(act.packageName,PackageManager.GET_SIGNING_CERTIFICATES) }.getOrNull()
        versionName=info?.versionName.orEmpty()
        val signer=info?.signingInfo?.apkContentsSigners?.singleOrNull()
        installed=if(info!=null && signer!=null && UpdatePolicy.channel(act.packageName)!=null) {
            val digest=MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).joinToString("") {
                "%02x".format(Locale.ROOT,it.toInt() and 255)
            }
            UpdatePolicy.Installed(act.packageName,info.longVersionCode,digest)
        } else null
        // Retain a verified, recent notice across activity recreation without re-querying.
        val i=installed
        val age=System.currentTimeMillis()-prefs.getLong("cache_time",0)
        if(i!=null && age in 0 until 24*60*60*1000L &&
            prefs.getString("cache_package",null)==i.applicationId &&
            prefs.getString("cache_signer",null)==i.signer &&
            prefs.getLong("cache_installed",-1)==i.versionCode) {
            candidate=UpdatePolicy.restore(i,prefs.getLong("cache_code",-1),prefs.getString("cache_name","").orEmpty(),
                prefs.getString("cache_page","").orEmpty(),prefs.getString("cache_sha","").orEmpty())
        }
        button.setOnClickListener {
            if(!idle()) {
                android.widget.Toast.makeText(act,R.string.update_busy,android.widget.Toast.LENGTH_SHORT).show()
            } else openDialog()
        }
        refreshButton()
    }

    private fun idle()=resumed && !act.recording && !act.clipSaving && !act.photoBusy &&
        !act.countdownRunning && !act.calibration.running && !act.selfie.processing &&
        act.pendingJobs.get()==0 && !(act.kLogReady && act.klog.busy)
    fun resume() {
        resumed=true
        // No work on camera/GL threads. Do not interrupt the first preview.
        autoRetries=0
        main.removeCallbacks(autoCheck)
        main.postDelayed(autoCheck,3000)
    }
    fun pause() {
        resumed=false
        main.removeCallbacks(autoCheck)
        dialog?.dismiss()
    }
    fun destroy() {
        destroyed=true
        pause()
        worker.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }

    private fun text(id:Int,vararg args:Any)=act.getString(id,*args)
    private fun refreshButton() {
        val hasUpdate=candidate!=null
        button.setText(if(hasUpdate) R.string.update_short_available else R.string.update_short)
        button.contentDescription=text(if(hasUpdate) R.string.update_available else R.string.update_title)
        button.isSelected=hasUpdate
    }
    private fun openDialog() {
        if(destroyed || !resumed) return
        dialog?.dismiss()
        val density=act.resources.displayMetrics.density
        val container=LinearLayout(act).apply {
            orientation=LinearLayout.VERTICAL
            setPadding((24*density).toInt(),(8*density).toInt(),(24*density).toInt(),(8*density).toInt())
        }
        status=TextView(act).apply {
            textSize=15f
            setPadding(0,0,0,(10*density).toInt())
            container.addView(this)
        }
        val checkBox=CheckBox(act).apply {
            setText(R.string.update_auto)
            isChecked=prefs.getBoolean("automatic",true)
            isEnabled=installed!=null
            setOnCheckedChangeListener { _, enabled ->
                prefs.edit().putBoolean("automatic",enabled).apply()
                if(enabled && idle()) main.post(autoCheck) else main.removeCallbacks(autoCheck)
            }
            container.addView(this)
        }
        val d=AlertDialog.Builder(act).setTitle(R.string.update_title).setView(container)
            .setPositiveButton(R.string.update_check,null)
            .setNeutralButton(R.string.update_download,null)
            .setNegativeButton(R.string.update_close,null).create()
        dialog=d
        d.setOnDismissListener { if(dialog===d) {dialog=null;status=null} }
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { check(true) }
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            if(idle()) candidate?.let {
                // Only a user request opens the official release page. Android independently
                // verifies signatures when installing an APK; Kitsu never installs silently.
                try {
                    act.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(it.pageUrl)))
                    d.dismiss()
                } catch(_:Exception) {
                    android.widget.Toast.makeText(act,R.string.update_browser_error,android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        refreshDialog()
        if(!attempted && candidate==null) check(true)
    }

    private fun refreshDialog() {
        val d=dialog ?: return
        val channel=UpdatePolicy.channel(act.packageName)
        val title=text(R.string.update_installed,versionName,installed?.versionCode ?: 0)
        val c=candidate
        val state=when {
            installed==null -> text(R.string.update_unsupported)
            checking -> text(R.string.update_checking)
            failed -> text(R.string.update_error)
            c!=null -> text(R.string.update_found,c.versionName,c.versionCode)
            attempted -> text(R.string.update_none)
            else -> text(R.string.update_not_checked)
        }
        status?.text="$title\n"+text(if(channel==UpdatePolicy.Channel.STABLE) R.string.update_stable else R.string.update_testing)+"\n\n$state\n\n"+text(R.string.update_privacy)
        d.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=!checking && installed!=null
        d.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled=!checking && c!=null && !failed
    }

    private fun check(manual:Boolean) {
        val i=installed ?: return
        if(destroyed || checking || !idle()) return
        val now=System.currentTimeMillis()
        val last=prefs.getLong("last_attempt",0)
        if(!manual && now>=last && now-last<24*60*60*1000L && last!=0L) return
        prefs.edit().putLong("last_attempt",now).apply()
        checking=true
        refreshDialog()
        worker.submit {
            val result=runCatching { GithubUpdateClient().find(i) }
            main.post {
                if(destroyed) return@post
                val previous=candidate?.versionCode
                checking=false
                attempted=true
                failed=result.isFailure
                candidate=result.getOrNull()
                val editor=prefs.edit().remove("cache_time")
                candidate?.let {
                    editor.putLong("cache_time",System.currentTimeMillis()).putString("cache_package",i.applicationId)
                        .putString("cache_signer",i.signer).putLong("cache_installed",i.versionCode)
                        .putLong("cache_code",it.versionCode).putString("cache_name",it.versionName)
                        .putString("cache_page",it.pageUrl).putString("cache_sha",it.sha256)
                }
                editor.apply()
                refreshButton()
                refreshDialog()
                val update=candidate
                if(!manual && update!=null && previous!=update.versionCode && idle() && dialog==null && !act.cleanView) {
                    android.widget.Toast.makeText(act,text(R.string.update_toast,update.versionName),android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
