package com.example.procam

import android.widget.LinearLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class FilmSelectionTest {
    @Test fun frameSelectionsKeepExistingCards() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        activity.toggleAnalogMode()
        val categories = activity.findViewById<LinearLayout>(R.id.analogCats)
        val items = activity.findViewById<LinearLayout>(R.id.analogItems)
        // catOrder = 2,1,6,7,8,0,3,4,9,5
        categories.getChildAt(6).performClick()
        assertTrue(items.childCount >= 3)
        val cards = (0 until items.childCount).map { items.getChildAt(it) }
        cards[1].performClick()
        assertTrue(cards[1].isSelected)
        assertFalse(cards[0].isSelected)
        cards[2].performClick()
        assertTrue(cards[2].isSelected)
        assertFalse(cards[1].isSelected)
        cards.forEachIndexed { i,v -> assertSame(v,items.getChildAt(i)) }
        cards[2].performClick()
        assertTrue(cards[0].isSelected)
        assertFalse(cards[2].isSelected)
        controller.destroy()
    }
}
