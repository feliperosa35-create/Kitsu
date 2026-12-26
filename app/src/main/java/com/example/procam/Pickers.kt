package com.example.procam

import android.os.Build
import android.view.View
import android.widget.PopupMenu
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

fun AppCompatActivity.pickPhotoAspect(options: List<Int>, current: Int, onPick: (Int) -> Unit) {
    val labels = options.map<Int, CharSequence> { if (it == 0) "4:3" else "16:9" }.toTypedArray()
    AlertDialog.Builder(this).setUiTitle("Proporção da foto")
        .setUiSingleChoiceItems(labels, options.indexOf(current)) { d, i ->
            d.dismiss()
            if (options[i] != current) onPick(options[i])
        }.show()
}

/** Menu aberto sobre o visor: resoluções e taxas juntas, um toque para escolher. */
fun AppCompatActivity.pickVideoQuality(anchor: View) {
    val res = findViewById<Spinner>(R.id.spRes)
    val fps = findViewById<Spinner>(R.id.spFps)
    if (res?.adapter == null || fps?.adapter == null || !res.isEnabled || !fps.isEnabled) {
        localizedToast(this, "Indisponível agora", Toast.LENGTH_SHORT).show()
        return
    }
    val menu = PopupMenu(this, anchor)
    listOf(res, fps).forEachIndexed { group, sp ->
        for (i in 0 until sp.adapter.count) {
            menu.menu.add(group + 1, group * 100 + i, group * 100 + i, uiText(sp.adapter.getItem(i).toString()))
                .isChecked = i == sp.selectedItemPosition
        }
        menu.menu.setGroupCheckable(group + 1, true, true)
        menu.menu.getItem(menu.menu.size() - sp.adapter.count + sp.selectedItemPosition.coerceAtLeast(0)).isChecked = true
    }
    if (Build.VERSION.SDK_INT >= 28) menu.menu.setGroupDividerEnabled(true)
    menu.setOnMenuItemClickListener {
        (if (it.itemId < 100) res else fps).setSelection(it.itemId % 100, true)
        true
    }
    menu.show()
}

