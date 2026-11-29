package com.arenavpn.android.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ConnectionCoordinatorTest {
    @Test fun successfulStartupMustStillPassTrafficVerification() = runTest {
        val opened = mutableListOf<Int>()
        val verified = mutableListOf<Int>()
        val closed = mutableListOf<Int>()
        val result = ConnectionCoordinator().connect(listOf(1, 2, 3), start = { route, _ ->
            opened += route; "session-$route"
        }, verify = { route, session, _ ->
            verified += route
            assertEquals("session-$route", session)
            check(route != 1) { "Tunnel exists but carries no traffic" }
        }, failed = { route, _, _ -> closed += route })
        assertEquals(2, result?.route)
        assertEquals("session-2", result?.session)
        assertEquals(listOf(1, 2), opened)
        assertEquals(listOf(1, 2), verified)
        assertEquals(listOf(1), closed)
    }

    @Test fun cannotVerifyWhenEngineStartupFailed() = runTest {
        var checks = 0
        val result = ConnectionCoordinator().connect(listOf(1), start = { _, _ -> error("bad account") },
            verify = { _, _, _ -> checks++ }, failed = { _, _, _ -> })
        assertNull(result)
        assertEquals(0, checks)
    }

    @Test fun cancellationDoesNotAcceptOrTryNextRoute() = runTest {
        val phases = mutableListOf<ConnectionCoordinator.Phase>()
        var starts = 0
        try {
            ConnectionCoordinator().connect(listOf(1, 2), start = { _, _ -> starts++; Unit },
                verify = { _, _, _ -> throw CancellationException("user stop") },
                failed = { _, _, _ -> fail("Cancellation is not a failed route") },
                progress = { phase, _, _ -> phases += phase })
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
        assertEquals(1, starts)
        assertFalse(phases.contains(ConnectionCoordinator.Phase.ACCEPTED))
        assertEquals(ConnectionCoordinator.Phase.CANCELLED, phases.last())
    }

    @Test fun emptyPlanHasNoNativeSideEffects() = runTest {
        val result = ConnectionCoordinator().connect(emptyList<Int>(), start = { _, _ -> fail("No route"); Unit },
            verify = { _, _, _ -> fail("No route") }, failed = { _, _, _ -> fail("No route") })
        assertNull(result)
    }
}
