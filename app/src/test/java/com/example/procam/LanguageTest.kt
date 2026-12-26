package com.example.procam

import android.content.Context
import android.widget.TextView
import org.junit.Assert.*
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LanguageTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @After fun reset() {
        app.getSharedPreferences("kitsu_ui_language", Context.MODE_PRIVATE).edit().clear().commit()
        UiLanguage.context(app)
    }
    @Test fun languagePersistsAndTranslatesDynamicLabels() {
        reset()
        val pt = UiLanguage.context(app)
        assertEquals("PT",pt.getString(R.string.language_code))
        assertEquals("Guias",uiText("Guias"))
        UiLanguage.toggle(pt)
        val en = UiLanguage.context(app)
        assertEquals("EN",en.getString(R.string.language_code))
        assertEquals("Guides",uiText("Guias"))
        assertEquals("Saving…",uiText("Salvando…"))
        assertEquals("Timer: 10 seconds",uiText("Temporizador: 10 segundos"))
        assertEquals("Classic instant",uiText(FilmCatalog.frames[1].name))
        assertEquals("Compact instant",uiText(FilmCatalog.frames[2].name))
        assertEquals("LUT .cube — user name",uiText("LUT .cube — user name"))
        UiLanguage.toggle(en)
        assertEquals("PT",UiLanguage.context(app).getString(R.string.language_code))
        assertEquals("Guias",uiText("Guias"))
    }
    @Test fun switchBlockedWhileSaving() {
        reset()
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val button = activity.findViewById<TextView>(R.id.btnLanguage)
        assertEquals("PT",button.text.toString())
        activity.clipSaving = true
        button.performClick()
        assertEquals("pt",app.getSharedPreferences("kitsu_ui_language", Context.MODE_PRIVATE).getString("language","pt"))
        activity.clipSaving = false
    }
}
