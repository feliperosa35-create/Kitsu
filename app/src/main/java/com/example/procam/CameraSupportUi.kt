package com.example.procam

import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter

/** Lista de balanço de branco que apaga as opções que a câmera atual não oferece. */
internal fun MainActivity.whiteBalanceAdapter() =
    object : LocalizedArrayAdapter<String>(this, R.layout.spinner_item, wbNames.toList()) {
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = whiteBalanceAllowed(position)
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
            super.getDropDownView(position, convertView, parent).apply { alpha = if (isEnabled(position)) 1f else 0.35f }
    }

internal fun MainActivity.whiteBalanceAllowed(position: Int): Boolean =
    if (position == WB_LOCK) support.awbLock || manualPost
    else wbModes.getOrNull(position)?.let { support.awb(it) } ?: true

/** Chamada a cada câmera aberta, depois de [manualPost] ser lido. */
internal fun MainActivity.applyCameraSupport() {
    support = CameraSupport.read(chars)
    if (!support.aeLock) swAeLock.isChecked = false
    (spWb.adapter as? ArrayAdapter<*>)?.notifyDataSetChanged()
    if (!whiteBalanceAllowed(spWb.selectedItemPosition))
        spWb.setSelection(wbModes.indexOf(CameraSupport.AWB_FALLBACK).coerceAtLeast(0))
}
