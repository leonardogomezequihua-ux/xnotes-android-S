package com.xnotes.ai

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** The brief every chat starts with until the user writes their own. */
const val DEFAULT_AI_SYSTEM_PROMPT =
    "You are an expert math tutor (algebra, calculus, geometry). Answer clearly and concisely. " +
        "Format math in LaTeX: \\( ... \\) inline and \\[ ... \\] for display. " +
        "Be encouraging and explain the steps when helpful."

/**
 * A provider the assistant can talk to. The first four speak an OpenAI-compatible chat API except
 * Gemini and Anthropic, which have their own shapes; [ollama] is a local server and needs no key.
 */
enum class AiPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
) {
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    GEMINI("gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-2.5-flash"),
    ANTHROPIC("anthropic", "Anthropic", "https://api.anthropic.com/v1", "claude-sonnet-4-5"),
    NIM("nim", "NVIDIA NIM", "https://integrate.api.nvidia.com/v1", "meta/llama-3.1-70b-instruct"),
    OLLAMA("ollama", "Ollama", "http://localhost:11434/v1", "llama3.1");

    /** A local Ollama server keeps its own credentials; every hosted provider wants a key. */
    val needsKey: Boolean get() = this != OLLAMA

    companion object {
        fun byId(id: String?): AiPreset = entries.firstOrNull { it.id == id } ?: OPENAI
    }
}

/** One turn of a chat. [role] is "user" or "assistant"; the system prompt lives in [AiConfig]. */
data class AiMessage(val role: String, val content: String) {
    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
        fun user(text: String) = AiMessage(ROLE_USER, text)
        fun assistant(text: String) = AiMessage(ROLE_ASSISTANT, text)
    }
}

/** The assistant's BYOK settings, read from [com.xnotes.settings.Settings] by the UI. */
data class AiConfig(
    val provider: String = AiPreset.OPENAI.id,
    val baseUrl: String = AiPreset.OPENAI.baseUrl,
    val apiKey: String = "",
    val model: String = AiPreset.OPENAI.defaultModel,
    val systemPrompt: String = DEFAULT_AI_SYSTEM_PROMPT,
) {
    val preset: AiPreset get() = AiPreset.byId(provider)

    /** Whether there is enough here to make a request at all. */
    val configured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && (!preset.needsKey || apiKey.isNotBlank())
}

sealed interface AiResult {
    data class Success(val text: String) : AiResult
    data class Failure(val message: String) : AiResult
}

/**
 * Talks to one provider at a time over plain [HttpURLConnection]: no SDK, no streaming, one reply
 * per request. Every call runs on [Dispatchers.IO] and never throws to the caller; a failed request
 * is an [AiResult.Failure] carrying a message worth showing.
 */
object AiService {

    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 120_000
    private const val ANTHROPIC_VERSION = "2023-06-01"

    /**
     * Said when a provider refuses an image turn. The usual cause is a text-only model, and the
     * provider's own HTTP line never says which model to pick instead.
     */
    private const val VISION_UNSUPPORTED =
        "The configured model does not accept images. Use a multimodal model " +
            "(e.g. nvidia/nemotron-3.5-super-vl-120b-a12b or gpt-4o)."

    /** Chat with [messages], the last being the user's turn. */
    suspend fun chat(config: AiConfig, messages: List<AiMessage>): AiResult = request(config, messages)

    /**
     * Ask about [bitmap] with [prompt] appended after [history]. The image is sent as Base64 JPEG,
     * ready for handwriting-to-LaTeX: any provider that accepts images can read a page photo.
     */
    suspend fun chatWithImage(
        config: AiConfig,
        bitmap: Bitmap,
        prompt: String,
        history: List<AiMessage> = emptyList(),
    ): AiResult = request(config, history + AiMessage.user(prompt), bitmap)

    /** A tiny round trip for the Preferences "Test connection" button. */
    suspend fun testConnection(config: AiConfig): AiResult =
        request(config, listOf(AiMessage.user("Reply with exactly: OK")))

    private suspend fun request(
        config: AiConfig,
        history: List<AiMessage>,
        image: Bitmap? = null,
    ): AiResult = withContext(Dispatchers.IO) {
        validate(config)?.let { return@withContext AiResult.Failure(it) }
        try {
            val imageBase64 = image?.let { encodeJpeg(it) }
            when (config.preset) {
                AiPreset.GEMINI -> gemini(config, history, imageBase64)
                AiPreset.ANTHROPIC -> anthropic(config, history, imageBase64)
                else -> openAiCompatible(config, history, imageBase64)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiHttpException) {
            // A bad-request status on an image turn is how a text-only model says it cannot see;
            // repeating the provider's own HTTP line would leave the reader guessing.
            if (image != null && (e.status == 400 || e.status == 422)) AiResult.Failure(VISION_UNSUPPORTED)
            else AiResult.Failure(e.message?.takeIf { it.isNotBlank() } ?: "HTTP ${e.status}")
        } catch (e: Exception) {
            AiResult.Failure(e.message?.takeIf { it.isNotBlank() } ?: "Network error")
        }
    }

    private fun validate(c: AiConfig): String? = when {
        c.baseUrl.isBlank() -> "Set a base URL first."
        c.model.isBlank() -> "Set a model name first."
        c.preset.needsKey && c.apiKey.isBlank() -> "Add an API key for ${c.preset.label}."
        else -> null
    }

    // ---- OpenAI-compatible (OpenAI, NVIDIA NIM, Ollama, and most self-hosted servers) ----

    private fun openAiCompatible(c: AiConfig, history: List<AiMessage>, imageBase64: String?): AiResult {
        val messages = JSONArray()
        if (c.systemPrompt.isNotBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", c.systemPrompt))
        }
        plainTurns(history, imageBase64).forEach { m ->
            messages.put(JSONObject().put("role", m.role).put("content", m.content))
        }
        if (imageBase64 != null) {
            val parts = JSONArray()
                .put(JSONObject().put("type", "text").put("text", history.lastOrNull()?.content.orEmpty()))
                .put(
                    JSONObject().put("type", "image_url").put(
                        "image_url",
                        JSONObject().put("url", "data:image/jpeg;base64,$imageBase64"),
                    ),
                )
            messages.put(JSONObject().put("role", "user").put("content", parts))
        }
        val body = JSONObject()
            .put("model", c.model)
            .put("messages", messages)
            .put("stream", false)
        val headers = mutableMapOf<String, String>()
        if (c.apiKey.isNotBlank()) headers["Authorization"] = "Bearer ${c.apiKey}"
        val raw = post(endpoint(c.baseUrl, "chat/completions"), headers, body)
        val content = raw.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.opt("content")
        return contentResult(content)
    }

    // ---- Google Gemini, native generateContent API ----

    private fun gemini(c: AiConfig, history: List<AiMessage>, imageBase64: String?): AiResult {
        val contents = JSONArray()
        plainTurns(history, imageBase64).forEach { m ->
            contents.put(
                JSONObject()
                    .put("role", if (m.role == AiMessage.ROLE_ASSISTANT) "model" else "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", m.content))),
            )
        }
        if (imageBase64 != null) {
            contents.put(
                JSONObject().put("role", "user").put(
                    "parts",
                    JSONArray()
                        .put(JSONObject().put("text", history.lastOrNull()?.content.orEmpty()))
                        .put(
                            JSONObject().put(
                                "inline_data",
                                JSONObject().put("mime_type", "image/jpeg").put("data", imageBase64),
                            ),
                        ),
                ),
            )
        }
        val body = JSONObject().put("contents", contents)
        if (c.systemPrompt.isNotBlank()) {
            body.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", c.systemPrompt))),
            )
        }
        val model = c.model.trim().removePrefix("models/")
        val url = endpoint(c.baseUrl, "models/$model:generateContent") + "?key=" + c.apiKey
        val raw = post(url, emptyMap(), body)
        val blocked = raw.optJSONObject("promptFeedback")?.optString("blockReason", "").orEmpty()
        val candidate = raw.optJSONArray("candidates")?.optJSONObject(0)
        if (candidate == null) {
            return AiResult.Failure(
                if (blocked.isNotBlank()) "Blocked by Gemini: $blocked"
                else "The provider returned an empty response.",
            )
        }
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
        val text = buildString {
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i)?.optString("text", "").orEmpty()
                    if (part.isNotEmpty()) {
                        if (isNotEmpty()) append('\n')
                        append(part)
                    }
                }
            }
        }
        return textResult(text)
    }

    // ---- Anthropic Messages API ----

    private fun anthropic(c: AiConfig, history: List<AiMessage>, imageBase64: String?): AiResult {
        val messages = JSONArray()
        plainTurns(history, imageBase64).forEach { m ->
            messages.put(
                JSONObject()
                    .put("role", if (m.role == AiMessage.ROLE_ASSISTANT) "assistant" else "user")
                    .put("content", m.content),
            )
        }
        if (imageBase64 != null) {
            messages.put(
                JSONObject().put("role", "user").put(
                    "content",
                    JSONArray()
                        .put(JSONObject().put("type", "text").put("text", history.lastOrNull()?.content.orEmpty()))
                        .put(
                            JSONObject().put("type", "image").put(
                                "source",
                                JSONObject()
                                    .put("type", "base64")
                                    .put("media_type", "image/jpeg")
                                    .put("data", imageBase64),
                            ),
                        ),
                ),
            )
        }
        val body = JSONObject()
            .put("model", c.model)
            .put("max_tokens", 4096)
            .put("messages", messages)
        if (c.systemPrompt.isNotBlank()) body.put("system", c.systemPrompt)
        val headers = mapOf(
            "x-api-key" to c.apiKey,
            "anthropic-version" to ANTHROPIC_VERSION,
        )
        val base = c.baseUrl.trim().trimEnd('/')
        val url = when {
            base.endsWith("/messages") -> base
            base.endsWith("/v1") -> "$base/messages"
            else -> "$base/v1/messages"
        }
        val raw = post(url, headers, body)
        val blocks = raw.optJSONArray("content")
        val text = buildString {
            if (blocks != null) {
                for (i in 0 until blocks.length()) {
                    val block = blocks.optJSONObject(i) ?: continue
                    if (block.optString("type") != "text") continue
                    val part = block.optString("text", "")
                    if (part.isNotEmpty()) {
                        if (isNotEmpty()) append('\n')
                        append(part)
                    }
                }
            }
        }
        return textResult(text)
    }

    // ---- Shared plumbing ----

    /** The turns before a trailing image prompt (the image's own text is added as a fresh turn). */
    private fun plainTurns(history: List<AiMessage>, imageBase64: String?): List<AiMessage> =
        if (imageBase64 == null) history else history.dropLast(1)

    private fun endpoint(baseUrl: String, path: String): String {
        val base = baseUrl.trim().trimEnd('/')
        return if (base.endsWith("/$path")) base else "$base/$path"
    }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            useCaches = false
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw AiHttpException(errorMessage(code, text), code)
            if (text.isBlank()) throw AiHttpException("The provider returned an empty response.")
            return runCatching { JSONObject(text) }.getOrElse {
                throw AiHttpException("The provider sent a response this app could not read.")
            }
        } finally {
            connection.disconnect()
        }
    }

    /** A provider's own error message when it sent one, else the HTTP status. */
    private fun errorMessage(code: Int, body: String): String {
        val json = runCatching { JSONObject(body) }.getOrNull()
        val error = json?.opt("error")
        val detail = when (error) {
            is JSONObject -> error.optString("message", "").ifBlank { error.optString("status", "") }
            is String -> error
            else -> ""
        }.ifBlank { json?.optString("message", "").orEmpty() }
            .ifBlank { json?.optString("detail", "").orEmpty() }
            .take(400)
        return if (detail.isBlank()) "HTTP $code" else "HTTP $code — $detail"
    }

    /** A model reply that came as a string, or as the array of text parts some providers send. */
    private fun contentResult(content: Any?): AiResult = when (content) {
        is String -> textResult(content)
        is JSONArray -> {
            val text = buildString {
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i)?.optString("text", "").orEmpty()
                    if (part.isNotEmpty()) {
                        if (isNotEmpty()) append('\n')
                        append(part)
                    }
                }
            }
            textResult(text)
        }
        else -> AiResult.Failure("The provider returned an empty response.")
    }

    private fun textResult(text: String): AiResult =
        if (text.isBlank()) AiResult.Failure("The provider returned an empty response.")
        else AiResult.Success(text.trim())

    /**
     * JPEG Base64 of [bitmap]. The image arrives already sized for a vision request (see
     * [com.xnotes.latex.InkImage.MAX_SIDE]), so it is compressed as it is, not scaled again.
     */
    private fun encodeJpeg(bitmap: Bitmap): String {
        val bytes = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes)
        return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    }

    private class AiHttpException(message: String, val status: Int = 0) : Exception(message)
}
