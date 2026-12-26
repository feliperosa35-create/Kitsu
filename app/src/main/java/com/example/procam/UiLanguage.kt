package com.example.procam

import android.content.Context
import android.content.DialogInterface
import android.content.res.Configuration
import android.os.LocaleList
import android.text.Spanned
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale

/**
 * Presentation-only localization. Camera options, preset keys, filenames and saved indices
 * retain their original identity. XML uses Android resources; dynamic labels use the
 * bundled dictionary (including indexed, reorderable placeholders).
 */
internal object UiLanguage {
    private const val PREF = "kitsu_ui_language"
    private const val KEY = "language"
    @Volatile var english = false
        private set
    @Volatile private var catalog: TranslationCatalog? = null

    fun context(base: Context): Context {
        english = base.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "pt") == "en"
        if (english) {
            // A translation asset or malformed rule must never prevent the camera opening.
            try {
                load(base)
            } catch (error: Exception) {
                Log.e("KitsuLanguage", "Could not initialize English catalog; restoring Portuguese", error)
                english = false
                base.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString(KEY, "pt").apply()
            }
        }
        val locale = if (english) Locale.ENGLISH else Locale.forLanguageTag("pt-BR")
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }
    fun toggle(context: Context) {
        context.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit()
            .putString(KEY, if (english) "pt" else "en").apply()
    }
    @Synchronized private fun load(context: Context) {
        if (catalog != null) return
        val json = JSONObject(context.assets.open("kitsu_en.json").bufferedReader().use { it.readText() })
        val entries = LinkedHashMap<String, String>()
        for (key in json.keys()) entries[key] = json.getString(key)
        catalog = TranslationCatalog(entries)
    }

    fun text(value: String): String {
        if (!english || value.isEmpty()) return value
        val data = catalog ?: return value
        return try {
            data.text(value)
        } catch (error: RuntimeException) {
            Log.w("KitsuLanguage", "Could not translate a UI label; retaining original", error)
            value
        }
    }
}

internal fun uiText(value: String): String = UiLanguage.text(value)
internal fun uiText(value: CharSequence?): CharSequence? = when(value) {
    null -> null
    is Spanned -> value // styled messages localize their individual spans before styling
    else -> uiText(value.toString())
}
internal var TextView.displayText: CharSequence?
    get() = text
    set(value) { text = uiText(value) }
internal var View.displayDescription: CharSequence?
    get() = contentDescription
    set(value) { contentDescription = uiText(value) }
internal var EditText.displayHint: CharSequence?
    get() = hint
    set(value) { hint = uiText(value) }
internal var TextView.displayError: CharSequence?
    get() = error
    set(value) { error = uiText(value) }

internal fun localizedToast(context: Context,value: CharSequence?,duration: Int): Toast =
    Toast.makeText(context,uiText(value),duration)

/** Preserve adapter items and selection indices; translate only rendered rows. */
internal open class LocalizedArrayAdapter<T> : ArrayAdapter<T> {
    constructor(context: Context, layout: Int, items: List<T>) : super(context,layout,items)
    constructor(context: Context, layout: Int, items: Array<T>) : super(context,layout,items)
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
        super.getView(position,convertView,parent).also { (it as? TextView)?.let { row -> row.displayText=row.text } }
    override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
        super.getDropDownView(position,convertView,parent).also { (it as? TextView)?.let { row -> row.displayText=row.text } }
}

internal fun android.app.AlertDialog.Builder.setUiTitle(value: CharSequence?) = setTitle(uiText(value))

internal fun android.app.AlertDialog.Builder.setUiMessage(value: CharSequence?) = setMessage(uiText(value))

internal fun android.app.AlertDialog.Builder.setUiPositiveButton(value: CharSequence?,listener: DialogInterface.OnClickListener?) = setPositiveButton(uiText(value),listener)

internal fun android.app.AlertDialog.Builder.setUiNegativeButton(value: CharSequence?,listener: DialogInterface.OnClickListener?) = setNegativeButton(uiText(value),listener)

internal fun android.app.AlertDialog.Builder.setUiNeutralButton(value: CharSequence?,listener: DialogInterface.OnClickListener?) = setNeutralButton(uiText(value),listener)

internal fun android.app.AlertDialog.Builder.setUiItems(items: Array<out CharSequence>,listener: DialogInterface.OnClickListener?) = setItems(items.map { uiText(it) ?: "" }.toTypedArray(),listener)

internal fun android.app.AlertDialog.Builder.setUiSingleChoiceItems(items: Array<out CharSequence>,checked: Int,listener: DialogInterface.OnClickListener?) = setSingleChoiceItems(items.map { uiText(it) ?: "" }.toTypedArray(),checked,listener)

internal fun androidx.appcompat.app.AlertDialog.Builder.setUiTitle(value: CharSequence?) = setTitle(uiText(value))

internal fun androidx.appcompat.app.AlertDialog.Builder.setUiMessage(value: CharSequence?) = setMessage(uiText(value))

internal fun androidx.appcompat.app.AlertDialog.Builder.setUiPositiveButton(value: CharSequence?,listener: DialogInterface.OnClickListener?) = setPositiveButton(uiText(value),listener)

internal fun androidx.appcompat.app.AlertDialog.Builder.setUiNegativeButton(value: CharSequence?,listener: DialogInterface.OnClickListener?) = setNegativeButton(uiText(value),listener)

internal fun androidx.appcompat.app.AlertDialog.Builder.setUiNeutralButton(value: CharSequence?,listener: DialogInterface.OnClickListener?) = setNeutralButton(uiText(value),listener)

internal fun androidx.appcompat.app.AlertDialog.Builder.setUiItems(items: Array<out CharSequence>,listener: DialogInterface.OnClickListener?) = setItems(items.map { uiText(it) ?: "" }.toTypedArray(),listener)

internal fun androidx.appcompat.app.AlertDialog.Builder.setUiSingleChoiceItems(items: Array<out CharSequence>,checked: Int,listener: DialogInterface.OnClickListener?) = setSingleChoiceItems(items.map { uiText(it) ?: "" }.toTypedArray(),checked,listener)

internal fun MainActivity.setupLanguageSwitch() {
    val control = findViewById<TextView>(R.id.btnLanguage)
    control.setText(R.string.language_code)
    control.contentDescription = uiText(if (UiLanguage.english) "Idioma: inglês. Toque para português." else "Idioma: português. Toque para inglês.")
    control.setOnClickListener {
        if (recording || clipSaving || photoBusy || countdownRunning || calibration.running ||
            (kLogReady && klog.busy)) {
            toast("Aguarde a captura terminar para mudar o idioma.")
            return@setOnClickListener
        }
        control.isEnabled = false
        UiLanguage.toggle(this)
        recreate()
    }
}
