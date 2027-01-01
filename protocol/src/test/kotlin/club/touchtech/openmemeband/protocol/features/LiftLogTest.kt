package club.touchtech.openmemeband.protocol.features

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiftLogTest {
    private val squat = """{"n":"Squat","k":"w","res":"weighted","inc":"2.5","u":"kg","sets":[{"r":8,"t":"8","tm":8,"w":"100","p":7},{"r":null,"t":"6-8","tm":8,"w":"100","p":null}]}"""
    private val press = """{"n":"Press","k":"w","res":"weighted","inc":"1","u":"kg","sets":[{"r":null,"t":"5","tm":5,"w":"40","p":null}]}"""
    private val run = """{"n":"Run","k":"c","cd":0,"ct":1}"""

    private fun state(
        exercises: List<String> = listOf(squat, press, run),
        next: String = """{"e":0,"s":1}""",
        rest: String = """{"start":1767180000000,"min":1767180090000,"max":1767180180000}""",
    ) = """{"v":1,"active":true,"id":"s1","name":"Workout A","next":$next,"rest":$rest,"ex":[${exercises.joinToString(",")}]}"""

    private fun active(json: String) = assertIs<LiftLogState.Active>(LiftLogState.parse(json))

    /** What a diff sends for [json] and remembers as sent. */
    private fun LiftLogBandDiff.send(json: String): List<String> {
        val out = changed(LiftLogBand.messages(active(json)))
        out.forEach(::sent)
        return out.map { it.key }
    }

    @Test
    fun `reads idle, unknown versions and broken text`() {
        assertEquals(LiftLogState.Idle, LiftLogState.parse("""{"v":1,"active":false}"""))
        assertNull(LiftLogState.parse("""{"v":2,"active":true,"id":"s1","ex":[]}"""))
        assertNull(LiftLogState.parse("""{"v":1,"active":true,"ex":[]}"""))
        assertNull(LiftLogState.parse("not json"))
    }

    @Test
    fun `splits the workout into a header and one message per exercise`() {
        val m = LiftLogBand.messages(active(state()))
        assertEquals(listOf("w", "x0", "x1", "x2"), m.map { it.key })
        assertEquals(
            """{"t":"w","id":"s1","name":"Workout A","next":{"e":0,"s":1},"rest":{"start":1767180000000,"min":1767180090000,"max":1767180180000},"c":3}""",
            m[0].json,
        )
        assertEquals(
            """{"t":"x","i":0,"n":"Squat","k":"w","res":"weighted","inc":"2.5","u":"kg","sets":[{"r":8,"t":"8","tm":8,"w":"100","p":7},{"r":null,"t":"6-8","tm":8,"w":"100","p":null}]}""",
            m[1].json,
        )
        assertEquals("""{"t":"x","i":2,"n":"Run","k":"c","cd":0,"ct":1}""", m[3].json)
        val none = LiftLogBand.messages(active(state(next = "null", rest = "null")))[0].json
        assertTrue(none.contains(""""next":null,"rest":null"""))
    }

    @Test
    fun `sends only the exercise that changed`() {
        val diff = LiftLogBandDiff()
        assertEquals(listOf("w", "x0", "x1", "x2"), diff.send(state()))
        assertEquals(emptyList(), diff.send(state()))
        assertEquals(listOf("x1"), diff.send(state(listOf(squat, press.replace("\"r\":null", "\"r\":5"), run))))
    }

    @Test
    fun `a header change alone sends only the header`() {
        val diff = LiftLogBandDiff()
        diff.send(state())
        assertEquals(listOf("w"), diff.send(state(next = """{"e":1,"s":0}""")))
        assertEquals(listOf("w"), diff.send(state(next = """{"e":1,"s":0}""", rest = "null")))
    }

    @Test
    fun `a shrinking exercise count sends the header and forgets the dropped exercises`() {
        val diff = LiftLogBandDiff()
        diff.send(state())
        assertEquals(listOf("w"), diff.send(state(listOf(squat, press))))
        // The band dropped Run with the shorter header: it goes again when it comes back.
        assertEquals(listOf("w", "x2"), diff.send(state()))
    }

    @Test
    fun `hello resets what was sent`() {
        val diff = LiftLogBandDiff()
        diff.send(state())
        diff.reset()
        assertEquals(listOf("w", "x0", "x1", "x2"), diff.send(state()))
    }

    @Test
    fun `none replaces the workout and a later workout goes whole`() {
        val diff = LiftLogBandDiff()
        diff.send(state())
        val idle = LiftLogBand.none(LiftLogBand.WHY_IDLE)
        assertEquals("""{"t":"none","why":"idle"}""", idle.json)
        assertEquals(listOf(idle), diff.changed(listOf(idle)))
        diff.sent(idle)
        assertEquals(emptyList(), diff.changed(listOf(idle)))
        assertEquals(listOf("w", "x0", "x1", "x2"), diff.send(state()))
        assertEquals(listOf(idle), diff.changed(listOf(idle)))
    }

    @Test
    fun `opens the band app when a workout starts`() {
        val s1 = active(state())
        val s2 = active(state().replace("\"id\":\"s1\"", "\"id\":\"s2\""))
        assertTrue(LiftLogAutoOpen.shouldOpen(LiftLogState.Idle, s1, null, null, 100_000))
        assertTrue(LiftLogAutoOpen.shouldOpen(s1, s2, "s1", null, 100_000))
        assertFalse(LiftLogAutoOpen.shouldOpen(s1, s1, null, null, 100_000))
        assertFalse(LiftLogAutoOpen.shouldOpen(s1, LiftLogState.Idle, null, null, 100_000))
    }

    @Test
    fun `a restart doesn't open the workout it already opened`() {
        val s1 = active(state())
        assertFalse(LiftLogAutoOpen.shouldOpen(null, s1, "s1", null, 100_000))
        assertTrue(LiftLogAutoOpen.shouldOpen(null, s1, "s0", null, 100_000))
    }

    @Test
    fun `the answer to a sync is no start`() {
        val s1 = active(state())
        // The user opened the band app (its hello asked LiftLog to sync), or just granted the permission.
        assertFalse(LiftLogAutoOpen.shouldOpen(null, s1, null, 100_000, 100_300))
        assertFalse(LiftLogAutoOpen.shouldOpen(LiftLogState.Idle, s1, null, 100_000, 104_999))
        assertTrue(LiftLogAutoOpen.shouldOpen(LiftLogState.Idle, s1, null, 100_000, 105_000))
    }

    @Test
    fun `repeated hellos of one launch count once`() {
        val h = HelloDebounce()
        assertTrue(h.isNewLaunch("a", 1_000))
        assertFalse(h.isNewLaunch("a", 1_400))
        assertFalse(h.isNewLaunch("a", 2_499))
        assertTrue(h.isNewLaunch("a", 2_500))
    }

    @Test
    fun `a quick relaunch is a new launch`() {
        val h = HelloDebounce()
        assertTrue(h.isNewLaunch("a", 1_000))
        assertTrue(h.isNewLaunch("b", 1_200))
        assertFalse(h.isNewLaunch("b", 1_300))
    }

    @Test
    fun `hellos without a launch id are debounced by time`() {
        val h = HelloDebounce()
        assertTrue(h.isNewLaunch(null, 1_000))
        assertFalse(h.isNewLaunch(null, 2_000))
        assertTrue(h.isNewLaunch(null, 2_500))
        h.reset()
        assertTrue(h.isNewLaunch(null, 2_600))
    }

    @Test
    fun `writes text the band app can read back`() {
        val text = LiftLogBand.write(mapOf("n" to "Bench \"heavy\"\n\\", "w" to 2.5, "c" to 3.0, "l" to listOf(true, null)))
        assertEquals("""{"n":"Bench \"heavy\"\n\\","w":2.5,"c":3,"l":[true,null]}""", text)
    }
}
