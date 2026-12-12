package com.edde746.plezy.control

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.assertEquals

class WebUiSessionGateTest {
    @Test fun `PIN mode creates expiring sessions and revocation drops them`() = runTest {
        var now = 0L
        val gate = WebUiSessionGate({ "app_pin" }, { it == "2468" }, { false }, now = { now })
        assertIs<WebUiSessionGate.Result.Invalid>(gate.unlock("client", "bad", null))
        val granted = assertIs<WebUiSessionGate.Result.Granted>(gate.unlock("client", "2468", null))
        assertTrue(gate.allows(granted.session))
        now += 12 * 60 * 60 * 1000L
        assertFalse(gate.allows(granted.session))
        val fresh = assertIs<WebUiSessionGate.Result.Granted>(gate.unlock("client", "2468", null))
        gate.revokeAll()
        assertFalse(gate.allows(fresh.session))
    }

    @Test fun `password mode backs off then locks out one client only`() = runTest {
        var now = 0L
        val gate = WebUiSessionGate({ "password" }, { false }, { it == "correct" }, now = { now })
        repeat(5) { assertIs<WebUiSessionGate.Result.Invalid>(gate.unlock("one", null, "bad")) }
        assertIs<WebUiSessionGate.Result.Backoff>(gate.unlock("one", null, "bad"))
        assertIs<WebUiSessionGate.Result.Granted>(gate.unlock("two", null, "correct"))
        now += 60_000
        repeat(5) { gate.unlock("one", null, "bad"); now += 60_000 }
        assertIs<WebUiSessionGate.Result.Locked>(gate.unlock("one", null, "bad"))
    }

    @Test fun `TV lock routes are always recognized as session protected`() {
        assertTrue(ControlServer.isTvPinProtectedRoute("/lock"))
        assertTrue(ControlServer.isTvPinProtectedRoute("/profiles/switch"))
        assertFalse(ControlServer.isTvPinProtectedRoute("/status"))
    }

    @Test fun `none mode cannot mint a session from arbitrary input`() = runTest {
        val gate = WebUiSessionGate({ "none" }, { it == "2468" }, { false }, hasTvPin = { false })
        assertEquals(WebUiSessionGate.Result.NotRequired, gate.unlock("client", "anything", null))
    }

    @Test fun `none mode uses the real TV PIN for sensitive route sessions`() = runTest {
        val gate = WebUiSessionGate({ "none" }, { it == "2468" }, { false }, hasTvPin = { true })
        assertTrue(gate.requiresSensitiveSession())
        assertIs<WebUiSessionGate.Result.Invalid>(gate.unlock("client", "anything", null))
        assertIs<WebUiSessionGate.Result.Granted>(gate.unlock("client", "2468", null))
    }

    @Test fun `a web password session cannot stand in for a configured TV PIN`() = runTest {
        val gate = WebUiSessionGate({ "password" }, { it == "2468" }, { it == "password" }, hasTvPin = { true })
        val passwordSession = assertIs<WebUiSessionGate.Result.Granted>(gate.unlock("client", null, "password"))
        assertFalse(gate.allowsSensitive(passwordSession.session))
        val pinSession = assertIs<WebUiSessionGate.Result.Granted>(gate.unlock("client", "2468", "2468"))
        assertTrue(gate.allowsSensitive(pinSession.session))
    }

    @Test fun `sessions and failures are bounded and expired entries are evicted`() = runTest {
        var now = 0L
        val gate = WebUiSessionGate({ "app_pin" }, { it == "ok" }, { false }, now = { now }, maxSessions = 2, maxFailures = 2)
        val one = assertIs<WebUiSessionGate.Result.Granted>(gate.unlock("one", "ok", null)).session
        gate.unlock("two", "ok", null); gate.unlock("three", "ok", null)
        assertFalse(gate.allows(one))
        repeat(3) { gate.unlock("bad-$it", "bad", null) }
        now += 16 * 60 * 1000L
        assertIs<WebUiSessionGate.Result.Invalid>(gate.unlock("bad-fresh", "bad", null))
    }
}
