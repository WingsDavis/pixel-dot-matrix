package com.example.wear

import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class WatchFaceSessionColorsTest {
    private val face by lazy { parseXml("watchface/src/main/res/raw/watchface.xml") }
    private val tags = listOf("PPFOCUS", "PPSHORT", "PPLONG", "PPPANIC")
    private val texts = listOf("Focus", "Short Break", "Long Break", "Panic")
    private val colors = listOf("#ff42a5f5", "#ffffca28", "#ff81c784", "#ffef5350")
    private val progress get() = named("ActiveProgress")
    private val timer get() = named("SessionTimerGroup")

    @Test fun allPhaseColorsLabelsAndCountdownsUseExclusiveTagsNotDurationThresholds() {
        val selectors = progress.descendants() + timer.descendants()
        val phaseSelectors = selectors.filter { element ->
            element.children().any {
                it.tagName == "Transform" && it.getAttribute("target") == "alpha" &&
                    it.getAttribute("value").contains("[COMPLICATION.TITLE]")
            }
        }
        assertEquals(16, phaseSelectors.size)
        for (index in tags.indices) {
            // A nonempty title wins over legacy text, so conflicting fields cannot show two phases.
            val predicate = "[COMPLICATION.TITLE] == \"${tags[index]}\" || " +
                "([COMPLICATION.TITLE] == \"\" && [COMPLICATION.TEXT] == \"${texts[index]}\") ? 255 : 0"
            val matching = phaseSelectors.filter { it.alphaExpression() == predicate }
            assertEquals("${tags[index]}: progress, seconds, label, countdown", 4, matching.size)
            matching.forEach { assertFalse(it.alphaExpression().contains("RANGED_VALUE_MAX")) }
            val phaseColors = matching.flatMap { it.descendants() }.filter {
                it.tagName == "Font" || it.tagName == "Stroke"
            }.map { it.getAttribute("color") }
            assertEquals(4, phaseColors.count { it == colors[index] })
        }
        val alphaWithMaximum = face.descendants().filter {
            it.tagName == "Transform" && it.getAttribute("target") == "alpha" &&
                it.getAttribute("value").contains("RANGED_VALUE_MAX")
        }
        assertEquals("Only bounded active/idle guards may use the maximum", 6, alphaWithMaximum.size)
    }

    @Test fun idleMissingAndUnknownProvidersKeepNativeColorsAndCannotMaskTheClock() {
        val active = activeCondition()
        assertEquals("$active ? 255 : 0", progress.alphaExpression())
        assertEquals("$active ? 255 : 0", timer.alphaExpression())
        val idle = "${active.replace("[COMPLICATION.", "[COMPLICATION.103.")} ? 0 : 255"
        val clock = named("IdleClockContent")
        assertEquals(idle, clock.alphaExpression())
        assertEquals(listOf("[CONFIGURATION.hour_color]", "[CONFIGURATION.minute_color]"),
            clock.descendants().filter { it.tagName == "Font" }.map { it.getAttribute("color") })
        assertEquals(listOf("[HOUR_1_12_Z]", "[MINUTE_Z]"),
            clock.descendants().filter { it.tagName == "Parameter" }.map { it.getAttribute("expression") })
        val nativeSeconds = named("SecondsArcGroup").children().single { it.tagName == "PartDraw" }
        assertEquals(idle, nativeSeconds.alphaExpression())
        val leftText = face.descendants().single {
            it.tagName == "ComplicationSlot" && it.getAttribute("slotId") == "102"
        }.descendants().filter { it.tagName == "PartText" }
        assertEquals(2, leftText.size)
        leftText.forEach { assertEquals(idle, it.alphaExpression()) }
        assertTrue(progress.descendants().any { it.tagName == "Rectangle" })
    }

    @Test fun defaultProgressBindingAndWffVersionStayCompatible() {
        val slot = face.descendants().single {
            it.tagName == "ComplicationSlot" && it.getAttribute("slotId") == "103"
        }
        assertEquals("RANGED_VALUE", slot.getAttribute("supportedTypes"))
        val policy = slot.children().single { it.tagName == "DefaultProviderPolicy" }
        assertEquals("com.aistudio.panicpomodoro.tkrxql/com.example.wear.PomodoroProgressComplicationService",
            policy.getAttribute("primaryProvider"))
        assertEquals("EMPTY", policy.getAttribute("defaultSystemProvider"))
        val version = parseXml("watchface/src/main/AndroidManifest.xml").descendants().single {
            it.tagName == "property" && it.getAttributeNS(ANDROID, "name") == "com.google.wear.watchface.format.version"
        }
        assertEquals("2", version.getAttributeNS(ANDROID, "value"))
    }

    private fun activeCondition(): String {
        val knownTitles = tags.joinToString(" || ") { "[COMPLICATION.TITLE] == \"$it\"" }
        val legacyTexts = texts.joinToString(" || ") { "[COMPLICATION.TEXT] == \"$it\"" }
        return "[COMPLICATION.RANGED_VALUE_MIN] == -1 && [COMPLICATION.RANGED_VALUE_MAX] > 0 && " +
            "[COMPLICATION.RANGED_VALUE_VALUE] >= 0 && " +
            "[COMPLICATION.RANGED_VALUE_VALUE] <= [COMPLICATION.RANGED_VALUE_MAX] && " +
            "($knownTitles || ([COMPLICATION.TITLE] == \"\" && ($legacyTexts)))"
    }

    private fun named(name: String) = face.descendants().single { it.getAttribute("name") == name }

    private fun Element.alphaExpression(): String = children().single {
        it.tagName == "Transform" && it.getAttribute("target") == "alpha"
    }.getAttribute("value")

    private fun Element.children(): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    private fun Element.descendants(): List<Element> = getElementsByTagName("*").let { nodes ->
        (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun parseXml(path: String): Element {
        val source = listOf(File(path), File("../$path")).first { it.isFile }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            isExpandEntityReferences = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        return factory.newDocumentBuilder().parse(source).documentElement
    }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
    }
}
