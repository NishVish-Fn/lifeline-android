package com.lifeline.dispatch.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class SensitivityProfile(
    val label: String,
    val impactThresholdG: Double,
    val jerkThresholdGPerSec: Double,
) {
    DESK_TEST("Desk Test (2.4 g)", 2.4, 20.0),
    ROAD_MODE("Road Mode (3.8 g)", 3.8, 32.0),
}

data class SensorSample(
    val timestampMs: Long,
    val axMs2: Double,
    val ayMs2: Double,
    val azMs2: Double,
    val gxRadS: Double = 0.0,
    val gyRadS: Double = 0.0,
    val gzRadS: Double = 0.0,
    val gpsSpeedMs: Double = 0.0,
)

data class TelemetrySnapshot(
    val currentG: Double,
    val peakG: Double,
    val currentJerkGPerSec: Double,
    val currentGyroDps: Double,
)

data class DetectionResult(
    val detected: Boolean,
    val score: Int,
    val peakG: Double,
    val maxJerkGPerSec: Double,
    val gyroPeakDps: Double,
    val reasonCodes: List<String>,
)

/**
 * Pure Kotlin two-stage crash detector matching LIFELINE /notify scoring semantics.
 * Stage A gates on g-force + jerk magnitude; Stage B scores tumble, stillness, and severity.
 */
class CrashDetector(
    private var profile: SensitivityProfile = SensitivityProfile.DESK_TEST,
) {
    private val window = ArrayDeque<InternalPoint>()
    private var lastSample: InternalPoint? = null
    private var sessionPeakG = 1.0
    private var lastTriggerMs = Long.MIN_VALUE

    private data class InternalPoint(
        val timestampMs: Long,
        val magG: Double,
        val jerkGPerSec: Double,
        val gyroDps: Double,
        val speedMs: Double,
    )

    fun setProfile(newProfile: SensitivityProfile) {
        profile = newProfile
    }

    fun getProfile(): SensitivityProfile = profile

    fun reset() {
        window.clear()
        lastSample = null
        sessionPeakG = 1.0
        lastTriggerMs = Long.MIN_VALUE
    }

    fun onSample(sample: SensorSample): Pair<TelemetrySnapshot, DetectionResult?> {
        val magG = sqrt(
            sample.axMs2 * sample.axMs2 +
                sample.ayMs2 * sample.ayMs2 +
                sample.azMs2 * sample.azMs2,
        ) / GRAVITY_MS2

        val gyroDps = sqrt(
            sample.gxRadS * sample.gxRadS +
                sample.gyRadS * sample.gyRadS +
                sample.gzRadS * sample.gzRadS,
        ) * RAD_TO_DEG

        val prev = lastSample
        val jerkGPerSec = if (prev != null && sample.timestampMs > prev.timestampMs) {
            val dtSec = (sample.timestampMs - prev.timestampMs) / 1000.0
            abs(magG - prev.magG) / dtSec.coerceAtLeast(0.005)
        } else {
            0.0
        }

        val point = InternalPoint(
            timestampMs = sample.timestampMs,
            magG = magG,
            jerkGPerSec = jerkGPerSec,
            gyroDps = gyroDps,
            speedMs = sample.gpsSpeedMs,
        )

        lastSample = point
        if (magG > sessionPeakG) {
            sessionPeakG = magG
        }

        window.addLast(point)
        while (window.isNotEmpty() && sample.timestampMs - window.first().timestampMs > WINDOW_MS) {
            window.removeFirst()
        }

        val snapshot = TelemetrySnapshot(
            currentG = magG,
            peakG = sessionPeakG,
            currentJerkGPerSec = jerkGPerSec,
            currentGyroDps = gyroDps,
        )

        if (lastTriggerMs != Long.MIN_VALUE && sample.timestampMs - lastTriggerMs < COOLDOWN_MS) {
            return snapshot to null
        }

        val detection = evaluateWindow(point)
        if (detection != null && detection.detected) {
            lastTriggerMs = sample.timestampMs
            return snapshot to detection
        }
        return snapshot to null
    }

    private fun evaluateWindow(latest: InternalPoint): DetectionResult? {
        if (window.size < MIN_SAMPLES_FOR_EVAL) return null

        val peakG = window.maxOf { it.magG }
        val maxJerk = window.maxOf { it.jerkGPerSec }
        val gyroPeakDps = window.maxOf { it.gyroDps }

        // Stage A: Hard impact + abrupt jerk gate
        if (peakG < profile.impactThresholdG || maxJerk < profile.jerkThresholdGPerSec) {
            return null
        }

        // Stage B: Multi-feature evidence scoring
        val reasons = mutableListOf("IMPACT_HIGH_G")
        var score = 50.0

        if (peakG >= 3.8) {
            score += 18.0
        } else if (peakG >= 2.8) {
            score += 10.0
        }

        if (peakG >= 5.0) {
            score += 10.0
            reasons.add("SEVERE_PEAK_5G_PLUS")
        }

        if (maxJerk >= profile.jerkThresholdGPerSec * 1.4) {
            score += 12.0
            reasons.add("JERK_SPIKE")
        }

        if (gyroPeakDps >= 180.0) {
            score += 12.0
            reasons.add("ROTATION_TUMBLE")
        } else if (gyroPeakDps >= 90.0) {
            score += 6.0
        }

        val firstSpeed = window.first().speedMs
        val lastSpeed = latest.speedMs
        if (firstSpeed >= 6.0 && lastSpeed <= 1.5) {
            score += 10.0
            reasons.add("SPEED_DROP")
        }

        val tail = window.toList().takeLast(6)
        val tailSpread = tail.maxOf { it.magG } - tail.minOf { it.magG }
        if (tailSpread < 0.45 && abs(tail.last().magG - 1.0) < 0.35 && peakG > latest.magG + 1.2) {
            score += 6.0
            reasons.add("POST_IMPACT_STILLNESS")
        }

        val clampedScore = score.roundToInt().coerceIn(55, 99)
        return DetectionResult(
            detected = true,
            score = clampedScore,
            peakG = peakG,
            maxJerkGPerSec = maxJerk,
            gyroPeakDps = gyroPeakDps,
            reasonCodes = reasons,
        )
    }

    companion object {
        private const val GRAVITY_MS2 = 9.80665
        private const val RAD_TO_DEG = 180.0 / PI
        private const val WINDOW_MS = 2500L
        private const val COOLDOWN_MS = 4000L
        private const val MIN_SAMPLES_FOR_EVAL = 3

        /** Deterministic synthetic ~5.2g crash trace for bench / demo verification. */
        fun syntheticCrashTrace(startMs: Long): List<SensorSample> = listOf(
            SensorSample(startMs, 0.2, 0.1, 9.8, 0.02, 0.01, 0.0, 12.5),
            SensorSample(startMs + 20, 0.3, 0.2, 9.9, 0.05, 0.03, 0.02, 12.4),
            SensorSample(startMs + 40, 41.0, 26.5, 16.0, 2.8, 1.9, 1.4, 3.2),
            SensorSample(startMs + 60, 28.0, 19.0, 12.5, 3.9, 2.2, 1.7, 0.5),
            SensorSample(startMs + 80, 2.0, 1.0, 10.1, 0.15, 0.10, 0.05, 0.0),
            SensorSample(startMs + 100, 0.3, 0.2, 9.8, 0.02, 0.01, 0.0, 0.0),
            SensorSample(startMs + 120, 0.2, 0.2, 9.8, 0.01, 0.01, 0.0, 0.0),
        )
    }
}
