package com.lifeline.dispatch.app

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

data class NotifyPayload(
    val incidentId: String,
    val userId: String,
    val displayName: String,
    val recipientUserIds: List<String> = listOf("local-dispatcher"),
    val score: Int,
    val priority: String,
    val userResponse: String,
    val deliveryStatus: String = "ALERT_QUEUED",
    val state: String,
    val eventTimestampIso: String,
    val escalationTimestampIso: String,
    val latitude: Double,
    val longitude: Double,
    val locationAccuracyMeters: Double,
    val locationTimestampEpochMs: Long,
    val reasonCodes: List<String>,
    val configVersion: String = "lifeline-android-1.0",
)

data class HttpResult(
    val ok: Boolean,
    val statusCode: Int,
    val body: String,
)

/**
 * Pure Kotlin HTTP client and JSON serializer for the LIFELINE Dispatch /health and /notify endpoints.
 */
object NotifyClient {

    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        return withScheme
            .trimEnd('/')
            .removeSuffix("/notify")
            .removeSuffix("/health")
            .trimEnd('/')
    }

    fun buildNotifyJson(payload: NotifyPayload): String {
        val recipientsJson = payload.recipientUserIds.joinToString(",") { jsonString(it) }
        val reasonsJson = payload.reasonCodes.joinToString(",") { jsonString(it) }
        return buildString {
            append('{')
            append("\"incidentId\":").append(jsonString(payload.incidentId)).append(',')
            append("\"userId\":").append(jsonString(payload.userId)).append(',')
            append("\"displayName\":").append(jsonString(payload.displayName)).append(',')
            append("\"recipientUserIds\":[").append(recipientsJson).append("],")
            append("\"score\":").append(payload.score).append(',')
            append("\"priority\":").append(jsonString(payload.priority)).append(',')
            append("\"userResponse\":").append(jsonString(payload.userResponse)).append(',')
            append("\"deliveryStatus\":").append(jsonString(payload.deliveryStatus)).append(',')
            append("\"state\":").append(jsonString(payload.state)).append(',')
            append("\"eventTimestampIso\":").append(jsonString(payload.eventTimestampIso)).append(',')
            append("\"escalationTimestampIso\":").append(jsonString(payload.escalationTimestampIso)).append(',')
            append("\"latitude\":").append(String.format(Locale.US, "%.6f", payload.latitude)).append(',')
            append("\"longitude\":").append(String.format(Locale.US, "%.6f", payload.longitude)).append(',')
            append("\"locationAccuracyMeters\":").append(String.format(Locale.US, "%.1f", payload.locationAccuracyMeters)).append(',')
            append("\"locationTimestampEpochMs\":").append(payload.locationTimestampEpochMs).append(',')
            append("\"reasonCodes\":[").append(reasonsJson).append("],")
            append("\"configVersion\":").append(jsonString(payload.configVersion))
            append('}')
        }
    }

    fun checkHealth(rawBaseUrl: String): HttpResult {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        if (baseUrl.isEmpty()) {
            return HttpResult(false, 0, "Empty endpoint URL")
        }
        return executeRequest(
            targetUrl = "$baseUrl/health",
            method = "GET",
            jsonBody = null,
        )
    }

    fun sendNotify(rawBaseUrl: String, payload: NotifyPayload): HttpResult {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        if (baseUrl.isEmpty()) {
            return HttpResult(false, 0, "Empty endpoint URL")
        }
        return executeRequest(
            targetUrl = "$baseUrl/notify",
            method = "POST",
            jsonBody = buildNotifyJson(payload),
        )
    }

    private fun executeRequest(targetUrl: String, method: String, jsonBody: String?): HttpResult {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(targetUrl)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/json")
                if (jsonBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (jsonBody != null) {
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                    writer.write(jsonBody)
                    writer.flush()
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.let {
                BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { reader ->
                    reader.readText()
                }
            } ?: ""
            HttpResult(ok = code in 200..299, statusCode = code, body = body)
        } catch (ex: Exception) {
            HttpResult(false, 0, "${ex.javaClass.simpleName}: ${ex.message ?: "Network error"}")
        } finally {
            conn?.disconnect()
        }
    }

    private fun jsonString(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
