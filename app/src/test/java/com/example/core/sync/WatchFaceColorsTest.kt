package com.example.core.sync

import org.junit.Assert.*
import org.junit.Test

class WatchFaceColorsTest {
    @Test fun previewUpdatesOnlyTheChosenChannelAndCanBeReplacedByAPreset() {
        var config = WatchFaceConfig()
        config = WatchFaceColors.preview(config, "Hour", "AABBCC")
        config = WatchFaceColors.preview(config, "Minute", "ddEEff")
        config = WatchFaceColors.preview(config, "Second", "#400000ff")
        assertEquals(WatchFaceConfig("#ffaabbcc", "#ffddeeff", "#400000ff", preset = "custom"), config)
        assertThrows(IllegalArgumentException::class.java) { WatchFaceColors.preview(config, "Hour", "#invalid") }
    }
    @Test fun normalizesHexAndRgbWithoutAcceptingInvalidChannels() {
        assertEquals("#ffaabbcc", WatchFaceColors.hex(" AABBCC "))
        assertEquals("#80aabbcc", WatchFaceColors.hex("#80AABBCC"))
        assertEquals("#ffaabbcc", WatchFaceColors.rgb("170, 187, 204"))
        listOf("#abc", "blue", "#fffffffff").forEach { assertNull(WatchFaceColors.hex(it)) }
        listOf("1,2", "256,0,0", "-1,0,0", "1.5,2,3", "1,2,3,4").forEach { assertNull(WatchFaceColors.rgb(it)) }
    }

    @Test fun contrastIncludesTransparencyAndRecentColorsAreNormalizedOrderedAndBounded() {
        assertEquals(21.0, WatchFaceColors.contrastOnBlack("#ffffff")!!, 0.001)
        assertEquals(1.0, WatchFaceColors.contrastOnBlack("#00ffffff")!!, 0.001)
        assertTrue(WatchFaceColors.contrastOnBlack("#80ffffff")!! < 6)
        assertEquals(listOf("#ffaabbcc", "#ffffffff"), WatchFaceColors.recent(listOf("AABBCC", "#ffffffff", "#FFAABBCC", "bad")))
        assertEquals(8, WatchFaceColors.recent((0..20).map { "%06x".format(it) }).size)
    }
}
