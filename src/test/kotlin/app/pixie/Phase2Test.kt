package app.pixie

import app.pixie.agent.ArgValidator
import app.pixie.agent.ModelRouter
import app.pixie.agent.Risk
import app.pixie.agent.RunControl
import app.pixie.agent.ToolRegistry
import app.pixie.ai.ErrorKind
import app.pixie.ai.ToolCall
import app.pixie.ai.ToolDef
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2RouterTest {
    private fun input(
        mode: String = "cloud", online: Boolean = true, cloud: List<String> = listOf("gemini", "groq"), local: Boolean = true,
        fallback: Boolean = true, auto: Boolean = true, bg: Boolean = false, bgCloud: Boolean = false,
    ) = ModelRouter.Input(mode, online, cloud, local, fallback, auto, bg, bgCloud)

    @Test fun cloudFirstThenLocal() = assertEquals(listOf("gemini", "groq", "local"), ModelRouter.route(input()).order)
    @Test fun noAutoFallbackTakesFirstOnly() = assertEquals(listOf("gemini", "local"), ModelRouter.route(input(auto = false)).order)
    @Test fun localModeNeedsModel() {
        assertEquals(listOf("local"), ModelRouter.route(input(mode = "local")).order)
        assertEquals(ErrorKind.LocalMissing, ModelRouter.route(input(mode = "local", local = false)).error)
    }
    @Test fun offlineUsesLocalOrFails() {
        assertEquals(listOf("local"), ModelRouter.route(input(online = false)).order)
        assertEquals(ErrorKind.Offline, ModelRouter.route(input(online = false, local = false)).error)
    }
    @Test fun noKeyAndNoLocal() = assertEquals(ErrorKind.NoKey, ModelRouter.route(input(cloud = emptyList(), local = false)).error)
    @Test fun backgroundStaysLocalWithoutConsent() {
        assertEquals(listOf("local"), ModelRouter.route(input(bg = true)).order)
    }
    @Test fun backgroundWithoutLocalIsPrivacyError() {
        assertEquals(ErrorKind.Privacy, ModelRouter.route(input(bg = true, local = false)).error)
    }
    @Test fun backgroundWithConsentMayUseCloud() = assertEquals(listOf("gemini", "groq", "local"), ModelRouter.route(input(bg = true, bgCloud = true)).order)
    @Test fun backgroundLocalEvenIfFallbackOff() = assertEquals(listOf("local"), ModelRouter.route(input(bg = true, fallback = false)).order)
}

class Phase2ValidatorTest {
    private fun def(required: List<String>, props: Map<String, JsonObject>) = ToolDef(
        "t", "x", JsonObject(mapOf("type" to JsonPrimitive("object"), "properties" to JsonObject(props), "required" to JsonArray(required.map { JsonPrimitive(it) }))),
    )
    private fun call(vararg a: Pair<String, String>) = ToolCall("1", "t", JsonObject(a.associate { it.first to JsonPrimitive(it.second) }))
    private val str = JsonObject(mapOf("type" to JsonPrimitive("string")))

    @Test fun missingRequired() = assertTrue(ArgValidator.validate(def(listOf("a"), mapOf("a" to str)), call())!!.contains("„a“"))
    @Test fun blankRequired() = assertNotNull(ArgValidator.validate(def(listOf("a"), mapOf("a" to str)), call("a" to "  ")))
    @Test fun okCall() = assertNull(ArgValidator.validate(def(listOf("a"), mapOf("a" to str)), call("a" to "x")))
    @Test fun numberChecked() {
        val d = def(emptyList(), mapOf("n" to JsonObject(mapOf("type" to JsonPrimitive("integer")))))
        assertNotNull(ArgValidator.validate(d, call("n" to "abc")))
        assertNull(ArgValidator.validate(d, call("n" to "5")))
    }
    @Test fun enumChecked() {
        val d = def(emptyList(), mapOf("k" to JsonObject(mapOf("type" to JsonPrimitive("string"), "enum" to JsonArray(listOf(JsonPrimitive("work"), JsonPrimitive("leave")))))))
        assertNotNull(ArgValidator.validate(d, call("k" to "holiday")))
        assertNull(ArgValidator.validate(d, call("k" to "WORK")))
    }
}

class Phase2RegistryTest {
    @Test fun risks() {
        assertEquals(Risk.DESTRUCTIVE, ToolRegistry.riskOf("delete_note"))
        assertEquals(Risk.EXTERNAL, ToolRegistry.riskOf("browser_submit"))
        assertEquals(Risk.WRITE, ToolRegistry.riskOf("create_note"))
        assertEquals(Risk.READ, ToolRegistry.riskOf("web_search"))
    }
    @Test fun timeouts() {
        assertTrue(ToolRegistry.timeoutOf("browser_show") > ToolRegistry.timeoutOf("create_note"))
    }
}

class Phase2RunControlTest {
    @Test fun gateBlocksUntilResume() = runBlocking {
        val c = RunControl()
        c.pause()
        val j = async { c.gate(); "done" }
        repeat(5) { yield() }
        assertFalse(j.isCompleted)
        c.resume()
        assertEquals("done", j.await())
    }
    @Test fun gateOpenPassesImmediately() = runBlocking { RunControl().gate(); assertTrue(true) }
}

class MascotTest {
    @Test fun internetToolsMoveTheFigure() {
        assertTrue(app.pixie.ui.components.Mascot.isInternetTool("web_search"))
        assertTrue(app.pixie.ui.components.Mascot.isInternetTool("browser_open"))
        assertFalse(app.pixie.ui.components.Mascot.isInternetTool("create_note"))
        assertFalse(app.pixie.ui.components.Mascot.isInternetTool(null))
    }
}

class CharacterTest {
    private val yellow = 2; private val teal = 6; private val pink = 3

    @Test fun mainIsBlueFlowerAndNobodyElse() {
        assertEquals(app.pixie.ui.components.Character(0, 0), app.pixie.ui.components.Mascot.character("main"))
        assertTrue((0 until 42).none { app.pixie.ui.components.FigurePool.figure(it).color == 0 })
    }
    @Test fun wishedColors() {
        val first = (0 until 6).map { app.pixie.ui.components.FigurePool.figure(it) }.associate { it.shape to it.color }
        assertEquals(6, first.size)
        assertEquals(yellow, first[2]); assertEquals(teal, first[3])
        assertEquals(listOf(pink, pink, pink), listOf(first[1], first[4], first[5]))
    }
    @Test fun noTwoAlike() = assertEquals(42, (0 until 42).map { app.pixie.ui.components.FigurePool.figure(it) }.toSet().size)
    @Test fun chatsKeepTheirFigure() {
        var saved = emptyMap<String, Int>()
        val pool = app.pixie.ui.components.FigurePool({ saved }, { saved = it })
        val a = pool.of("a"); pool.of("persona:x"); val b = pool.of("b"); val c = pool.of("c")
        assertEquals(3, setOf(a.shape, b.shape, c.shape).size)
        pool.keepOnly(setOf("a", "c", "persona:x"))
        val again = app.pixie.ui.components.FigurePool({ saved }, { saved = it })
        assertEquals(a, again.of("a")); assertEquals(c, again.of("c"))
        assertEquals("frei gewordene Figur wird neu vergeben", b, again.of("neu"))
    }
}

class GazeTest {
    @Test fun looksAroundSmoothlyAndDifferently() {
        val a = (0L..60_000L step 16).map { app.pixie.ui.components.Mascot.gaze(it + 3000, 1) }
        assertTrue("links und rechts", a.any { it.x < -0.7f } && a.any { it.x > 0.7f })
        assertTrue("oben und unten", a.any { it.y < -0.5f } && a.any { it.y > 0.5f })
        assertTrue("keine Sprünge", a.zipWithNext().all { (p, q) -> kotlin.math.abs(p.x - q.x) < 0.25f && kotlin.math.abs(p.y - q.y) < 0.25f })
        assertTrue("eigener Takt", a != (0L..60_000L step 16).map { app.pixie.ui.components.Mascot.gaze(it + 3000, 2) })
    }
}

class PreviewTextTest {
    @Test fun noMarkdownInList() {
        assertEquals("Suche nach ksfreak für dich geöffnet!", app.pixie.ui.screens.previewText("Suche nach **ksfreak** für\ndich geöffnet!"))
        assertEquals("Titel Punkt eins siehe Seite", app.pixie.ui.screens.previewText("# Titel\n- Punkt eins\nsiehe [Seite](https://a.de)"))
        assertEquals("2 * 3 = 6", app.pixie.ui.screens.previewText("2 * 3 = 6"))
    }
}
