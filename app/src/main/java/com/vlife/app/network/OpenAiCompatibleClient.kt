package com.vlife.app.network

import android.util.Log
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.ChatResult
import com.vlife.app.data.TokenUsage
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
 * Клиент OpenAI-совместимого API: POST <Base URL>/chat/completions.
 * Подходит для Mistral, OpenRouter, Ollama и других совместимых серверов.
 * Использует системные корневые сертификаты; проверка TLS не отключена.
 */
class OpenAiCompatibleClient : AiClient {

    private val httpClient: OkHttpClient by lazy { buildHttpClient() }

    override suspend fun sendMessage(
        apiKey: String,
        systemPrompt: String,
        history: List<ChatMessage>,
        model: String?,
        maxTokens: Int,
        baseUrl: String?,
    ): ChatResult = withContext(Dispatchers.IO) {
        val url = buildEndpoint(baseUrl)
        val requestedModel = requireModel(model)
        val messages = buildRequestMessages(systemPrompt, history)
        complete(url, apiKey.trim(), requestedModel, messages, maxTokens, logLabel = "chat")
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

    private fun buildEndpoint(baseUrl: String?): String {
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
        val base = raw.trimEnd('/')
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }

    private fun complete(
        url: String,
        apiKey: String,
        model: String,
        requestMessages: JSONArray,
        maxTokens: Int,
        logLabel: String,
    ): ChatResult {
        val payload = JSONObject()
            .put("model", model)
            .put("messages", requestMessages)
        if (maxTokens > 0) {
            payload.put("max_tokens", maxTokens)
        }
        val request = try {
            val builder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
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

        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            throw mapNetworkError(e)
        }

        response.use { result ->
            if (!result.isSuccessful) {
                throw AiException(
                    mapHttpError(result.code, model),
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

    private fun buildRequestMessages(systemPrompt: String, history: List<ChatMessage>): JSONArray {
        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put("content", systemPrompt.trim()),
        )
        history.takeLast(MAX_HISTORY_MESSAGES).forEach { message ->
            messages.put(
                JSONObject()
                    .put("role", message.role)
                    .put("content", message.content),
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
        val firstChoice = root.optJSONArray("choices")?.optJSONObject(0)
        val content = (firstChoice?.optJSONObject("message")?.opt("content") as? String)
            ?: (firstChoice?.opt("text") as? String)
        if (content.isNullOrBlank()) {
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

    private fun mapHttpError(code: Int, model: String): String = when (code) {
        400 -> "Сервер отклонил запрос. Проверьте Base URL, модель и ключ API в настройках."
        401 -> "Ключ API не подошёл. Проверьте ключ альтернативного провайдера в настройках."
        403 -> "Доступ запрещён. Проверьте ключ API и права в личном кабинете провайдера."
        404 -> "Сервер не нашёл модель «$model» или адрес. Проверьте Base URL и название модели в настройках."
        413 -> "Сообщение слишком длинное. Сократите текст и повторите."
        429 -> "Слишком много запросов к провайдеру. Подождите немного и повторите."
        in 500..599 -> "Сервер провайдера временно недоступен. Повторите попытку позже."
        else -> "Провайдер вернул ошибку (код $code). Повторите попытку."
    }

    private fun mapNetworkError(error: Throwable): AiException = when (error) {
        is UnknownHostException -> AiException(
            "Нет подключения к интернету или сервер провайдера недоступен. Проверьте сеть и адрес в настройках.",
        )
        is SocketTimeoutException -> AiException(
            "Сервер провайдера не ответил вовремя. Повторите попытку.",
        )
        is SSLException -> AiException(
            "Не удалось установить защищённое соединение с провайдером. Проверьте адрес и дату на устройстве.",
        )
        is ConnectException -> AiException(
            "Не удалось подключиться к серверу провайдера. Проверьте адрес и интернет.",
        )
        else -> AiException(
            "Ошибка соединения с сервером провайдера. Проверьте интернет и повторите.",
        )
    }

    private fun buildHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    companion object {
        private const val LOG_TAG = "vLife"
        private const val MAX_HISTORY_MESSAGES = 20
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
