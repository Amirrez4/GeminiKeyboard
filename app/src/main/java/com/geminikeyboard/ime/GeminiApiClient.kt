package com.geminikeyboard.ime

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

sealed class TranscriptionResult {
    data class Success(val text: String) : TranscriptionResult()
    data class Error(val message: String) : TranscriptionResult()
}

object GeminiApiClient {

    suspend fun transcribeAudio(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        prompt: String,
        wavBytes: ByteArray
    ): TranscriptionResult = sendInlineMedia(
        apiKey = apiKey,
        modelId = modelId,
        baseUrl = baseUrl,
        prompt = prompt,
        mimeType = "audio/wav",
        mediaBytes = wavBytes,
        emptyMediaError = "صدایی ضبط نشد."
    )

    suspend fun extractTextFromImage(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        jpegBytes: ByteArray,
        prompt: String = PrefsManager.DEFAULT_OCR_PROMPT
    ): TranscriptionResult = sendInlineMedia(
        apiKey = apiKey,
        modelId = modelId,
        baseUrl = baseUrl,
        prompt = prompt,
        mimeType = "image/jpeg",
        mediaBytes = jpegBytes,
        emptyMediaError = "تصویری برای استخراج متن انتخاب نشد."
    )

    private suspend fun sendInlineMedia(
        apiKey: String,
        modelId: String,
        baseUrl: String,
        prompt: String,
        mimeType: String,
        mediaBytes: ByteArray,
        emptyMediaError: String
    ): TranscriptionResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext TranscriptionResult.Error("کلید API گوگل استودیو در تنظیمات وارد نشده است.")
        }
        if (mediaBytes.isEmpty()) {
            return@withContext TranscriptionResult.Error(emptyMediaError)
        }

        val mediaBase64 = Base64.encodeToString(mediaBytes, Base64.NO_WRAP)
        val endpoint = "${baseUrl.trimEnd('/')}/v1beta/models/$modelId:generateContent"

        val partsArray = JSONArray().apply {
            if (prompt.isNotBlank()) {
                put(JSONObject().put("text", prompt))
            }
            put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", mimeType)
                        .put("data", mediaBase64)
                )
            )
        }

        val requestBody = JSONObject().put(
            "contents",
            JSONArray().put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", partsArray)
            )
        )

        executeGenerateContent(endpoint, apiKey, requestBody)
    }

    suspend fun testConnection(
        apiKey: String,
        modelId: String,
        baseUrl: String
    ): TranscriptionResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext TranscriptionResult.Error("لطفاً ابتدا کلید API را وارد کنید.")
        }
        val endpoint = "${baseUrl.trimEnd('/')}/v1beta/models/$modelId:generateContent"
        val requestBody = JSONObject().put(
            "contents",
            JSONArray().put(
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", "Reply with OK only."))
                )
            )
        )
        executeGenerateContent(endpoint, apiKey, requestBody)
    }

    private fun executeGenerateContent(
        endpoint: String,
        apiKey: String,
        requestBody: JSONObject
    ): TranscriptionResult {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(endpoint)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 45000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(requestBody.toString())
                writer.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }

            if (code !in 200..299) {
                val apiError = parseErrorMessage(responseText)
                val friendly = when (code) {
                    400 -> "درخواست نامعتبر (400): $apiError"
                    401, 403 -> "کلید API نامعتبر یا بدون دسترسی است ($code)."
                    404 -> "مدل انتخاب‌شده یافت نشد (404). نام مدل را بررسی کنید."
                    429 -> "محدودیت تعداد درخواست API (429). کمی بعد تلاش کنید."
                    else -> "خطای سرور ($code): $apiError"
                }
                return TranscriptionResult.Error(friendly)
            }

            val text = extractTranscriptText(responseText)
            if (text.isBlank()) {
                TranscriptionResult.Error("متنی استخراج نشد.")
            } else {
                TranscriptionResult.Success(text.trim())
            }
        } catch (e: Exception) {
            TranscriptionResult.Error("خطای اتصال به اینترنت/API: ${e.localizedMessage ?: "نامشخص"}")
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractTranscriptText(rawJson: String): String {
        val root = JSONObject(rawJson)
        val candidates = root.optJSONArray("candidates") ?: return ""
        if (candidates.length() == 0) return ""
        val content = candidates.getJSONObject(0).optJSONObject("content") ?: return ""
        val parts = content.optJSONArray("parts") ?: return ""

        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            if (part.optBoolean("thought", false)) continue
            val t = part.optString("text", "")
            if (t.isNotEmpty()) sb.append(t)
        }
        return sb.toString()
    }

    private fun parseErrorMessage(rawJson: String): String {
        return try {
            val err = JSONObject(rawJson).optJSONObject("error")
            err?.optString("message")?.take(160) ?: rawJson.take(160)
        } catch (_: Exception) {
            rawJson.take(160)
        }
    }
}
