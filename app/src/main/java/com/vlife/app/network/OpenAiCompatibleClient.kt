package com.vlife.app.network

import android.util.Log
import com.vlife.app.data.ANSWER_TEMPERATURE
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.ChatResult
import com.vlife.app.data.PromptParts
import com.vlife.app.data.trimHistory
import com.vlife.app.data.ROLE_USER
import com.vlife.app.data.TokenUsage
import com.vlife.app.data.factsExtractionSystemPrompt
import com.vlife.app.data.factsExtractionUserPrompt
import com.vlife.app.data.memorySummarySystemPrompt
import com.vlife.app.data.memorySummaryUserPrompt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Клиент OpenAI-совместимого API: POST <Base URL>/chat/completions и
 * GET <Base URL>/models. Подходит для OpenAI, OpenRouter, Mistral, DeepSeek,
 * Groq, Ollama и других совместимых серверов. Использует системные корневые
 * сертификаты; проверка TLS не отключена.
 */
class OpenAiCompatibleClient : AiClient {

    private val httpClient: OkHttpClient by lazy { buildHttpClient() }

    override suspend fun sendMessage(
        apiKey: String,
        prompt: PromptParts,
        history: List<ChatMessage>,
        model: String?,
        maxTokens: Int,
        baseUrl: String?,
    ): ChatResult = withContext(Dispatchers.IO) {
        val url = buildEndpoint(baseUrl)
        val requestedModel = requireModel(model)
        val messages = buildRequestMessages(prompt, history)
        complete(url, apiKey.trim(), requestedModel, messages, maxTokens, logLabel = "chat")
    }

    /** Потоковый ответ (stream: true) в формате OpenAI SSE. */
    suspend fun sendMessageStream(
        apiKey: String,
        prompt: PromptParts,
        history: List<ChatMessage>,
        model: String?,
        maxTokens: Int,
        baseUrl: String?,
        onChunk: (String) -> Unit,
    ): ChatResult = withContext(Dispatchers.IO) {
        val url = buildEndpoint(baseUrl)
        val requestedModel = requireModel(model)
        val messages = buildRequestMessages(prompt, history)
        streamComplete(url, apiKey.trim(), requestedModel, messages, maxTokens, onChunk)
    }

    override suspend fun summarizeMemory(
        apiKey: String,
        existingMemory: String,
        messages: List<ChatMessage>,
        model: String?,
        maxTokens: Int,
        baseUrl: String?,
    ): String = withContext(Dispatchers.IO) {
        val url = buildEndpoint(baseUrl)
        val requestedModel = requireModel(model)
        val requestMessages = JSONArray()
        requestMessages.put(
            JSONObject()
                .put("role", "system")
                .put("content", memorySummarySystemPrompt()),
        )
        requestMessages.put(
            JSONObject()
                .put("role", "user")
                .put("content", memorySummaryUserPrompt(existingMemory, messages)),
        )
        complete(url, apiKey.trim(), requestedModel, requestMessages, maxTokens, logLabel = "memory").content
    }

    override suspend fun extractFacts(
        apiKey: String,
        existingMemory: String,
        messages: List<ChatMessage>,
        model: String?,
        maxTokens: Int,
        baseUrl: String?,
    ): String = withContext(Dispatchers.IO) {
        val url = buildEndpoint(baseUrl)
        val requestedModel = requireModel(model)
        val requestMessages = JSONArray()
        requestMessages.put(
            JSONObject()
                .put("role", "system")
                .put("content", factsExtractionSystemPrompt()),
        )
        requestMessages.put(
            JSONObject()
                .put("role", "user")
                .put("content", factsExtractionUserPrompt(existingMemory, messages)),
        )
        complete(url, apiKey.trim(), requestedModel, requestMessages, maxTokens, logLabel = "facts").content
    }

    /**
     * Возвращает список моделей из GET <Base URL>/models. Ключ необязателен:
     * локальный сервер вроде Ollama работает без него.
     */
    suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> =
        requestModels(apiKey, baseUrl, requireNonEmpty = true)

    /**
     * Проверяет ключ и Base URL запросом GET <Base URL>/models.
     * Возвращает список моделей; он может быть пустым, если сервер его не отдал.
     */
    suspend fun verifyKey(apiKey: String, baseUrl: String?): List<String> =
        requestModels(apiKey, baseUrl, requireNonEmpty = false)

    private suspend fun requestModels(
        apiKey: String,
        baseUrl: String?,
        requireNonEmpty: Boolean,
    ): List<String> = withContext(Dispatchers.IO) {
        val url = buildModelsEndpoint(baseUrl)
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
        if (apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer ${apiKey.trim()}")
        }
        val request = try {
            builder.build()
        } catch (_: IllegalArgumentException) {
            throw AiException(
                "Неверный Base URL альтернативного провайдера. Проверьте адрес в настройках.",
                needsApiKey = true,
            )
        }
        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            Log.w(LOG_TAG, "Alternative models network error: $url", e)
            throw mapNetworkError(e)
        }
        response.use { result ->
            val body = result.body?.string().orEmpty()
            if (!result.isSuccessful) {
                Log.w(LOG_TAG, "Alternative models HTTP ${result.code}: ${body.take(300)}")
                throw AiException(
                    mapHttpError(result.code, model = null, body = body),
                    needsApiKey = result.code == 401 || result.code == 403,
                )
            }
            val ids = parseModelIds(body)
            if (requireNonEmpty && ids.isEmpty()) {
                throw AiException(
                    "Провайдер не вернул список моделей. Введите имя модели вручную.",
                )
            }
            ids
        }
    }

    private fun requireModel(model: String?): String {
        val value = model?.trim().orEmpty()
        if (value.isEmpty()) {
            throw AiException(
                "Модель альтернативного провайдера не указана. Откройте настройки и введите модель.",
                needsApiKey = true,
            )
        }
        return value
    }

    private fun requireBaseUrl(baseUrl: String?): String {
        val raw = baseUrl?.trim().orEmpty()
        if (raw.isEmpty()) {
            throw AiException(
                "Не указан Base URL альтернативного провайдера. Откройте настройки и заполните поле «Base URL».",
                needsApiKey = true,
            )
        }
        if (!raw.startsWith("http://", ignoreCase = true) && !raw.startsWith("https://", ignoreCase = true)) {
            throw AiException(
                "Неверный Base URL. Адрес должен начинаться с http:// или https://. Проверьте настройки.",
                needsApiKey = true,
            )
        }
        return raw.trimEnd('/')
    }

    private fun buildEndpoint(baseUrl: String?): String {
        val base = requireBaseUrl(baseUrl)
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }

    private fun buildModelsEndpoint(baseUrl: String?): String {
        val base = requireBaseUrl(baseUrl)
        val root = if (base.endsWith("/chat/completions")) {
            base.removeSuffix("/chat/completions")
        } else {
            base
        }
        return "$root/models"
    }

    private fun buildChatRequest(
        url: String,
        apiKey: String,
        model: String,
        requestMessages: JSONArray,
        maxTokens: Int,
        stream: Boolean,
    ): Request {
        val payload = JSONObject()
            .put("model", model)
            .put("messages", requestMessages)
            .put("stream", stream)
            .put("temperature", ANSWER_TEMPERATURE)
        if (maxTokens > 0) {
            payload.put("max_tokens", maxTokens)
        }
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("Accept", if (stream) "text/event-stream" else "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            // Ключ необязателен: локальные серверы вроде Ollama работают без него.
            if (apiKey.isNotEmpty()) {
                builder.header("Authorization", "Bearer $apiKey")
            }
            builder.build()
        } catch (_: IllegalArgumentException) {
            throw AiException(
                "Неверный Base URL альтернативного провайдера. Проверьте адрес в настройках.",
                needsApiKey = true,
            )
        }
    }

    private fun complete(
        url: String,
        apiKey: String,
        model: String,
        requestMessages: JSONArray,
        maxTokens: Int,
        logLabel: String,
    ): ChatResult {
        val request = buildChatRequest(url, apiKey, model, requestMessages, maxTokens, stream = false)

        Log.i(LOG_TAG, "Alternative $logLabel request: model=$model, url=$url, messages=${requestMessages.length()}")

        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            Log.w(LOG_TAG, "Alternative $logLabel network error: $url", e)
            throw mapNetworkError(e)
        }

        response.use { result ->
            if (!result.isSuccessful) {
                val errorBody = result.body?.string().orEmpty()
                Log.w(LOG_TAG, "Alternative $logLabel HTTP ${result.code}: ${errorBody.take(300)}")
                throw AiException(
                    mapHttpError(result.code, model, errorBody),
                    needsApiKey = result.code == 401 || result.code == 403,
                )
            }
            val body = result.body?.string().orEmpty()
            val parsed = parseChatResponse(body)
            parsed.usage?.let { usage ->
                Log.i(
                    LOG_TAG,
                    "Alternative tokens ($logLabel, model=$model): " +
                        "prompt=${usage.promptTokens}, completion=${usage.completionTokens}, total=${usage.totalTokens}",
                )
            }
            return parsed
        }
    }

    private fun streamComplete(
        url: String,
        apiKey: String,
        model: String,
        requestMessages: JSONArray,
        maxTokens: Int,
        onChunk: (String) -> Unit,
    ): ChatResult {
        val request = buildChatRequest(url, apiKey, model, requestMessages, maxTokens, stream = true)
        Log.i(LOG_TAG, "Alternative stream request: model=$model, url=$url, messages=${requestMessages.length()}")

        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            Log.w(LOG_TAG, "Alternative stream network error: $url", e)
            throw mapNetworkError(e)
        }

        response.use { result ->
            if (!result.isSuccessful) {
                val errorBody = result.body?.string().orEmpty()
                Log.w(LOG_TAG, "Alternative stream HTTP ${result.code}: ${errorBody.take(300)}")
                throw AiException(
                    mapHttpError(result.code, model, errorBody),
                    needsApiKey = result.code == 401 || result.code == 403,
                )
            }
            val source = result.body?.source() ?: throw AiException("Провайдер вернул пустой ответ. Повторите попытку.")
            val full = StringBuilder()
            var usage: TokenUsage? = null
            while (true) {
                val line = source.readUtf8Line() ?: break
                val trimmed = line.trim()
                if (!trimmed.startsWith("data:")) continue
                val data = trimmed.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val json = try {
                    JSONObject(data)
                } catch (_: JSONException) {
                    continue
                }
                json.optJSONObject("usage")?.let { u ->
                    val prompt = u.optInt("prompt_tokens", 0)
                    val completion = u.optInt("completion_tokens", 0)
                    val total = u.optInt("total_tokens", 0).let { if (it > 0) it else prompt + completion }
                    if (prompt > 0 || completion > 0 || total > 0) {
                        usage = TokenUsage(prompt, completion, total)
                    }
                }
                val choice = json.optJSONArray("choices")?.optJSONObject(0)
                val delta = extractContent(choice?.optJSONObject("delta")?.opt("content"))
                if (!delta.isNullOrEmpty()) {
                    full.append(delta)
                    onChunk(delta)
                } else if (full.isEmpty()) {
                    val message = extractContent(choice?.optJSONObject("message")?.opt("content"))
                    if (!message.isNullOrEmpty()) {
                        full.append(message)
                        onChunk(message)
                    }
                }
            }
            val text = full.toString().trim()
            if (text.isEmpty()) {
                throw AiException("Провайдер вернул пустой ответ. Повторите попытку.")
            }
            usage?.let { u ->
                Log.i(
                    LOG_TAG,
                    "Alternative tokens (stream, model=$model): " +
                        "prompt=${u.promptTokens}, completion=${u.completionTokens}, total=${u.totalTokens}",
                )
            }
            return ChatResult(text, usage)
        }
    }

    private fun buildRequestMessages(prompt: PromptParts, history: List<ChatMessage>): JSONArray {
        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put("content", prompt.system.trim()),
        )
        prompt.examples.forEach { example ->
            messages.put(
                JSONObject()
                    .put("role", example.role)
                    .put("content", example.content),
            )
        }
        val recent = trimHistory(history)
        val tail = prompt.tail.trim()
        var tailAttached = false
        recent.forEachIndexed { index, message ->
            var content = message.content.ifBlank {
                if (message.imagePath.isNotBlank()) "Посмотри на это изображение." else ""
            }
            if (index == recent.lastIndex && tail.isNotEmpty() && message.role == ROLE_USER && content.isNotBlank()) {
                content = content.trimEnd() + "\n\n" + tail
                tailAttached = true
            }
            if (content.isBlank()) return@forEachIndexed
            messages.put(
                JSONObject()
                    .put("role", message.role)
                    .put("content", content),
            )
        }
        if (tail.isNotEmpty() && !tailAttached) {
            messages.put(
                JSONObject()
                    .put("role", "system")
                    .put("content", tail),
            )
        }
        return messages
    }

    private fun parseChatResponse(rawBody: String): ChatResult {
        val root = try {
            JSONObject(rawBody)
        } catch (_: JSONException) {
            throw AiException("Сервер провайдера вернул неожиданный ответ. Повторите попытку.")
        }
        val errorMessage = extractServerMessage(rawBody)
        val firstChoice = root.optJSONArray("choices")?.optJSONObject(0)
        val messageObject = firstChoice?.optJSONObject("message")
        val content = extractContent(messageObject?.opt("content"))
            ?: (firstChoice?.opt("text") as? String)
        if (content.isNullOrBlank()) {
            if (!errorMessage.isNullOrBlank()) {
                throw AiException("Провайдер вернул ошибку: $errorMessage")
            }
            throw AiException("Провайдер вернул пустой ответ. Повторите попытку.")
        }
        val usage = root.optJSONObject("usage")?.let { json ->
            val prompt = json.optInt("prompt_tokens", 0)
            val completion = json.optInt("completion_tokens", 0)
            val total = json.optInt("total_tokens", 0).let { if (it > 0) it else prompt + completion }
            if (prompt == 0 && completion == 0 && total == 0) {
                null
            } else {
                TokenUsage(prompt, completion, total)
            }
        }
        return ChatResult(content.trim(), usage)
    }

    /** Текст ответа бывает строкой или массивом частей (новый формат OpenAI). */
    private fun extractContent(value: Any?): String? = when (value) {
        is String -> value
        is JSONArray -> buildString {
            for (index in 0 until value.length()) {
                val part = value.opt(index)
                when (part) {
                    is String -> append(part)
                    is JSONObject -> append(part.optString("text"))
                }
            }
        }
        else -> null
    }

    private fun parseModelIds(rawBody: String): List<String> = try {
        val root = JSONObject(rawBody)
        val data = root.optJSONArray("data") ?: root.optJSONArray("models")
        if (data == null) {
            emptyList()
        } else {
            (0 until data.length()).mapNotNull { index ->
                val item = data.optJSONObject(index) ?: return@mapNotNull null
                item.optString("id").takeIf { it.isNotBlank() }
                    ?: item.optString("name").takeIf { it.isNotBlank() }
            }.distinct().sorted()
        }
    } catch (_: JSONException) {
        emptyList()
    }

    /** Достаёт текст ошибки из тела ответа сервера, если он есть. */
    private fun extractServerMessage(rawBody: String): String? = try {
        val root = JSONObject(rawBody)
        val error = root.opt("error")
        val message = when (error) {
            is JSONObject -> error.optString("message")
            is String -> error
            else -> root.optString("message")
        }
        message.trim().takeIf { it.isNotEmpty() }?.take(200)
    } catch (_: JSONException) {
        null
    }

    private fun mapHttpError(code: Int, model: String?, body: String): String {
        val base = when (code) {
            400 -> "Сервер отклонил запрос. Проверьте Base URL, модель и ключ API в настройках."
            401 -> "Ключ API не подошёл. Проверьте ключ альтернативного провайдера в настройках."
            403 -> "Доступ запрещён. Проверьте ключ API и права в личном кабинете провайдера."
            404 -> if (model != null) {
                "Сервер не нашёл модель «$model» или адрес. Проверьте Base URL и название модели в настройках."
            } else {
                "Сервер не нашёл адрес. Проверьте Base URL в настройках."
            }
            413 -> "Сообщение слишком длинное. Сократите текст и повторите."
            429 -> "Слишком много запросов к провайдеру. Подождите немного и повторите."
            in 500..599 -> "Сервер провайдера временно недоступен. Повторите попытку позже."
            else -> "Провайдер вернул ошибку (код $code). Повторите попытку."
        }
        val detail = extractServerMessage(body)
        return if (detail.isNullOrBlank() || code == 404) base else "$base Ответ сервера: $detail"
    }

    private fun mapNetworkError(error: Throwable): AiException = when (error) {
        is UnknownHostException -> AiException(
            "Нет подключения к интернету или сервер провайдера недоступен. Проверьте сеть и адрес в настройках.",
            isNetwork = true,
        )
        is SocketTimeoutException -> AiException(
            "Сервер провайдера не ответил вовремя. Повторите попытку.",
            isNetwork = true,
        )
        is SSLException -> AiException(
            "Не удалось установить защищённое соединение с провайдером. Проверьте адрес и дату на устройстве.",
            isNetwork = true,
        )
        is ConnectException -> AiException(
            "Не удалось подключиться к серверу провайдера. Проверьте адрес и интернет.",
            isNetwork = true,
        )
        else -> AiException(
            "Ошибка соединения с сервером провайдера. Проверьте интернет и повторите.",
            isNetwork = true,
        )
    }

    private fun buildHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    companion object {
        private const val LOG_TAG = "vLife"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
