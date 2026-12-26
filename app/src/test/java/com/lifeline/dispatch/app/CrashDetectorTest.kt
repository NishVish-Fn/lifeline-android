package com.lifeline.dispatch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashDetectorTest {

    @Test
    fun synthetic5_2gTraceDetectsCrashAndScoresHigh() {
        val detector = CrashDetector(SensitivityProfile.ROAD_MODE)
        val trace = CrashDetector.syntheticCrashTrace(1_700_000_000_000L)

        var detected: DetectionResult? = null
        for (sample in trace) {
            val (_, res) = detector.onSample(sample)
            if (res != null && res.detected) {
                detected = res
                break
            }
        }

        assertNotNull("Expected 5.2g crash trace to trigger detection", detected)
        assertTrue(detected!!.peakG >= 4.5)
        assertTrue(detected.score >= 80)
        assertTrue(detected.reasonCodes.contains("IMPACT_HIGH_G"))
    }

    @Test
    fun normalDrivingAndGentleTapDoNotTriggerCrash() {
        val detector = CrashDetector(SensitivityProfile.DESK_TEST)
        val base = 1_700_000_000_000L
        val normalSamples = listOf(
            SensorSample(base, 0.2, 0.1, 9.81),
            SensorSample(base + 20, 1.5, 0.4, 10.2),
            SensorSample(base + 40, -1.2, 0.8, 11.4),
            SensorSample(base + 60, 0.4, -0.5, 9.9),
            SensorSample(base + 80, 0.1, 0.0, 9.81),
        )

        for (sample in normalSamples) {
            val (_, res) = detector.onSample(sample)
            assertNull("Normal motion under 2.4g should not alert", res)
        }
    }

    @Test
    fun roadModeIgnores2_6gBumpThatDeskTestAccepts() {
        val base = 1_700_000_000_000L
        val bump = listOf(
            SensorSample(base, 0.0, 0.0, 9.81),
            SensorSample(base + 20, 0.2, 0.0, 9.81),
            SensorSample(base + 40, 26.5, 0.0, 0.0), // ~2.70g
            SensorSample(base + 60, 0.0, 0.0, 9.81),
        )

        val roadDetector = CrashDetector(SensitivityProfile.ROAD_MODE)
        for (sample in bump) {
            val (_, res) = roadDetector.onSample(sample)
            assertNull("Road mode (3.8g) should filter 2.7g bump", res)
        }

        val deskDetector = CrashDetector(SensitivityProfile.DESK_TEST)
        var deskTriggered = false
        for (sample in bump) {
            val (_, res) = deskDetector.onSample(sample)
            if (res != null && res.detected) deskTriggered = true
        }
        assertTrue("Desk test mode (2.4g) should trigger on 2.7g shake", deskTriggered)
    }

    @Test
    fun notifyClientNormalizesUrlsAndSerializesContractJson() {
        assertEquals(
            "http://192.168.29.4:5173",
            NotifyClient.normalizeBaseUrl(" 192.168.29.4:5173/notify/ "),
        )
        assertEquals(
            "https://example.workers.dev",
            NotifyClient.normalizeBaseUrl("https://example.workers.dev/"),
        )

        val payload = NotifyPayload(
            incidentId = "AND-1234",
            userId = "phone-rohan",
            displayName = "Rohan \"K\"",
            score = 92,
            priority = "P0",
            userResponse = "NO_RESPONSE_AFTER_COUNTDOWN",
            state = "ESCALATING",
            eventTimestampIso = "2026-12-26T12:00:00Z",
            escalationTimestampIso = "2026-12-26T12:00:10Z",
            latitude = 12.9716,
            longitude = 77.5946,
            locationAccuracyMeters = 12.5,
            locationTimestampEpochMs = 1_700_000_000_000L,
            reasonCodes = listOf("IMPACT_HIGH_G", "JERK_SPIKE"),
        )

        val json = NotifyClient.buildNotifyJson(payload)
        assertTrue(json.contains("\"incidentId\":\"AND-1234\""))
        assertTrue(json.contains("\"displayName\":\"Rohan \\\"K\\\"\""))
        assertTrue(json.contains("\"userResponse\":\"NO_RESPONSE_AFTER_COUNTDOWN\""))
        assertTrue(json.contains("\"state\":\"ESCALATING\""))
        assertTrue(json.contains("\"latitude\":12.971600"))
        assertFalse(json.contains("\n"))
    }
}
