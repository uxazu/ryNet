package dev.yzewe.rynet.vpn

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenewTest {
    private val min = 60_000L
    private val now = 1_000_000 * min

    @Test
    fun a_dead_server_refreshes_the_subscription_once_in_half_an_hour() {
        assertTrue(renewDue(now - 6 * min, 0, now))
        assertFalse(renewDue(now - 4 * min, 0, now))
        assertFalse(renewDue(now - 60 * min, now - 29 * min, now))
        assertTrue(renewDue(now - 60 * min, now - 30 * min, now))
    }

    @Test
    fun a_clock_set_back_does_not_block_the_refresh() {
        assertTrue(renewDue(now + 60 * min, now + 60 * min, now))
    }

    @Test
    fun only_known_and_different_settings_count_as_new() {
        assertTrue(moved("vless://a@h:1", "vless://a@h:2"))
        assertFalse(moved("vless://a@h:1", "vless://a@h:1"))
        assertFalse(moved(null, "vless://a@h:1"))
        assertFalse(moved("vless://a@h:1", null))
    }
}
