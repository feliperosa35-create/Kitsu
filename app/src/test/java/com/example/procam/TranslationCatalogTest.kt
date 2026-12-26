package com.example.procam

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure JVM regression tests, independent of camera hardware and Robolectric downloads. */
class TranslationCatalogTest {
    private val catalog = TranslationCatalog(
        linkedMapOf(
            "Guias" to "Guides",
            "Salvando…" to "Saving…",
            "Temporizador: {0} segundos" to "Timer: {0} seconds",
            "Câmera {0}: {1}" to "{1} on camera {0}",
            "Instantânea clássica" to "Classic instant",
            "Instantânea compacta" to "Compact instant",
            "Lente (+): {0} [mm]" to "Lens (+): {0} [mm]",
            "Ligado" to "On",
            "Limite: {0}" to "Limit: {0}"
        )
    )

    @Test fun literalLabels() {
        assertEquals("Guides", catalog.text("Guias"))
        assertEquals("Saving…", catalog.text("Salvando…"))
        assertEquals("Classic instant", catalog.text("Instantânea clássica"))
        assertEquals("Compact instant", catalog.text("Instantânea compacta"))
        assertEquals("LUT .cube — user name", catalog.text("LUT .cube — user name"))
    }

    @Test fun placeholderMatchingAndOrdering() {
        assertEquals("Timer: 10 seconds", catalog.text("Temporizador: 10 segundos"))
        assertEquals("On on camera 1", catalog.text("Câmera 1: Ligado"))
        assertEquals("Lens (+): 35 [mm]", catalog.text("Lente (+): 35 [mm]"))
        assertEquals("Limit: 24", catalog.text("Limite: 24"))
    }

    @Test fun compoundLabelsAndUserData() {
        assertEquals("Guides · Saving…", catalog.text("Guias · Salvando…"))
        assertEquals("Guides\nSaving…", catalog.text("Guias\nSalvando…"))
        assertEquals("my {custom} name", catalog.text("my {custom} name"))
        assertEquals("", catalog.text(""))
    }
}
