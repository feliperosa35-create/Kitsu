package com.example.procam

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView

internal class CaptureOptionAdapter(a: MainActivity, options: List<String>) :
    LocalizedArrayAdapter<String>(a, R.layout.spinner_item, options) {
    override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
        return (super.getView(position, recycled, parent) as TextView).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            val description = getItem(position).orEmpty()
            displayText = description.substringBefore(" (")
            displayDescription = description
            setTextColor(context.getColor(R.color.ice_ink))
        }
    }
}
