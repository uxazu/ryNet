package dev.yzewe.rynet.vpn

import dev.yzewe.rynet.data.Selection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlapsTest {
    private val de = Selection("a", "de")
    private val nl = Selection("a", "nl")

    @Test
    fun aSecondFailureAfterAnAnswerIsBelieved() {
        val f = Flaps()
        assertFalse(f.repeated(de, 0))
        f.answered(de, 1_000)
        assertTrue(f.repeated(de, 200_000))
        assertFalse(f.repeated(nl, 200_000))
        assertFalse(f.repeated(de, 1_000 + Flaps.AGAIN_MS))
    }

    @Test
    fun recoveryForgetsTheAnswer() {
        val f = Flaps()
        f.answered(de, 0)
        f.back()
        assertFalse(f.repeated(de, 1))
    }

    @Test
    fun aFailedServerIsAvoidedForHalfAnHourOrUntilTheNetworkChanges() {
        val f = Flaps()
        f.failed(de, 0)
        f.failed(nl, 60_000)
        assertEquals(setOf(de, nl), f.avoid(60_000))
        assertEquals(setOf(nl), f.avoid(Flaps.AVOID_MS))
        f.clear()
        assertEquals(emptySet<Selection>(), f.avoid(60_000))
    }
}
