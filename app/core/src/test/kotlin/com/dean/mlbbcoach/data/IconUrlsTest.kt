package com.dean.mlbbcoach.data

import org.junit.Assert.assertEquals
import org.junit.Test

class IconUrlsTest {
    private val urls = IconUrls.default()

    @Test fun `slugs match the picture site`() {
        assertEquals("https://mlbbhub.com/images/items/blade-of-despair.png", urls.url(IconKind.ITEM, "Blade of Despair"))
        assertEquals("https://mlbbhub.com/images/items/athenas-shield.png", urls.url(IconKind.ITEM, "Athena's Shield"))
        assertEquals("https://mlbbhub.com/images/emblems/marksman.png", urls.url(IconKind.EMBLEM, "Marksman Emblem"))
        assertEquals("https://mlbbhub.com/images/emblems/common.png", urls.url(IconKind.EMBLEM, "Basic Common Emblem"))
        assertEquals("https://mlbbhub.com/images/spells/flicker.png", urls.url(IconKind.SPELL, "Flicker"))
    }
}
