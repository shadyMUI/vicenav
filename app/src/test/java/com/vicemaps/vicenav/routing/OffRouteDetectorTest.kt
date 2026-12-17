package com.vicemaps.vicenav.routing

import org.junit.Assert.assertEquals
import org.junit.Test

class OffRouteDetectorTest {

    @Test
    fun `single spike does not trigger and returning on route resets streak`() {
        val detector = OffRouteDetector()

        assertEquals(OffRouteDecision.WAITING, detector.onFix(50.0, 5f, 1_000L, isRerouting = false))
        assertEquals(OffRouteDecision.WAITING, detector.onFix(55.0, 5f, 2_000L, isRerouting = false))
        assertEquals(OffRouteDecision.ON_ROUTE, detector.onFix(10.0, 5f, 3_000L, isRerouting = false))
        // Streak must start from zero again.
        assertEquals(OffRouteDecision.WAITING, detector.onFix(50.0, 5f, 4_000L, isRerouting = false))
        assertEquals(OffRouteDecision.WAITING, detector.onFix(50.0, 5f, 5_000L, isRerouting = false))
        assertEquals(OffRouteDecision.TRIGGER_REROUTE, detector.onFix(50.0, 5f, 6_000L, isRerouting = false))
    }

    @Test
    fun `poor accuracy fixes are ignored and moderate accuracy widens threshold`() {
        val detector = OffRouteDetector()

        // Accuracy above max (65 m) is ignored.
        assertEquals(OffRouteDecision.WAITING, detector.onFix(120.0, 80f, 1_000L, isRerouting = false))
        assertEquals(OffRouteDecision.WAITING, detector.onFix(120.0, 80f, 2_000L, isRerouting = false))
        assertEquals(OffRouteDecision.WAITING, detector.onFix(120.0, 80f, 3_000L, isRerouting = false))

        // Accuracy 40 m -> threshold = max(35, 40 + 10) = 50 m; 45 m offset is still on-route.
        assertEquals(OffRouteDecision.ON_ROUTE, detector.onFix(45.0, 40f, 4_000L, isRerouting = false))
    }

    @Test
    fun `in flight reroute waits while off route and reports on route if driver rejoins`() {
        val detector = OffRouteDetector()

        assertEquals(OffRouteDecision.WAITING, detector.onFix(60.0, 5f, 1_000L, isRerouting = true))
        assertEquals(OffRouteDecision.WAITING, detector.onFix(60.0, 5f, 2_000L, isRerouting = true))
        assertEquals(OffRouteDecision.ON_ROUTE, detector.onFix(12.0, 5f, 3_000L, isRerouting = true))
    }

    @Test
    fun `cooldown blocks immediate retries after success or failure`() {
        val detector = OffRouteDetector(
            successCooldownMillis = 8_000L,
            failureCooldownMillis = 10_000L,
        )

        detector.onRerouteFailed(1_000L)
        // Still inside 10s failure cooldown.
        for (t in listOf(2_000L, 5_000L, 10_999L)) {
            assertEquals(OffRouteDecision.WAITING, detector.onFix(80.0, 5f, t, isRerouting = false))
        }
        // Cooldown expired at 11_000L: needs 3 consecutive fixes.
        assertEquals(OffRouteDecision.WAITING, detector.onFix(80.0, 5f, 11_000L, isRerouting = false))
        assertEquals(OffRouteDecision.WAITING, detector.onFix(80.0, 5f, 12_000L, isRerouting = false))
        assertEquals(OffRouteDecision.TRIGGER_REROUTE, detector.onFix(80.0, 5f, 13_000L, isRerouting = false))

        detector.onRerouteSucceeded(14_000L)
        assertEquals(OffRouteDecision.WAITING, detector.onFix(80.0, 5f, 21_000L, isRerouting = false))
        assertEquals(OffRouteDecision.WAITING, detector.onFix(80.0, 5f, 22_000L, isRerouting = false))
        assertEquals(OffRouteDecision.WAITING, detector.onFix(80.0, 5f, 23_000L, isRerouting = false))
        assertEquals(OffRouteDecision.TRIGGER_REROUTE, detector.onFix(80.0, 5f, 24_000L, isRerouting = false))
    }
}
