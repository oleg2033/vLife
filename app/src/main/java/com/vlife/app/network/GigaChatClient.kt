package com.vlife.app.network

import android.content.Context
import android.util.Log
import com.vlife.app.R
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
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class GigaChatException(
    message: String,
    needsApiKey: Boolean = false,
    isNetwork: Boolean = false,
) : AiException(message, needsApiKey, isNetwork)

/** Сгенерированное изображение (JPG) и подпись к нему. */
class GeneratedImage(val bytes: ByteArray, val caption: String)

/** Команда рисования в сообщении: ((OOC: Make photo)) или ((OOC: Make pic)). */
fun drawCommandMode(text: String): String? {
    val match = DRAW_COMMAND.find(text) ?: return null
    return match.groupValues.getOrNull(1)?.lowercase()
}

private val DRAW_COMMAND = Regex("\\(\\(\\s*OOC\\s*:\\s*Make\\s+(photo|pic)\\s*\\)\\)", RegexOption.IGNORE_CASE)

/**
 * Клиент официального GigaChat REST API.
 *
 * Авторизация: POST /api/v2/oauth с ключом авторизации (Basic) -> access_token.
 * Чат: POST /v1/chat/completions с токеном (Bearer).
 * В доверенные корни добавлены сертификаты НУЦ Минцифры: без них Android
 * не доверяет сертификатам api.giga.chat и ngw.devices.sberbank.ru.
 */
class GigaChatClient(context: Context) : AiClient {

    private val appContext = context.applicationContext

    private val httpClient: OkHttpClient by lazy { buildHttpClient() }

    @Volatile
    private var cachedToken: CachedToken? = null

    @Volatile
    private var cachedForKey: String? = null

    @Volatile
    private var cachedModel: String? = null

    @Volatile
    private var cachedVisionModel: String? = null

    fun invalidateToken() {
        cachedToken = null
        cachedForKey = null
        cachedModel = null
        cachedVisionModel = null
    }

    /**
     * Отправляет персонажу системную инструкцию и последние сообщения диалога.
     * Возвращает текст ответа и расход токенов. Ошибки приходят с понятным русским текстом.
     */
    override suspend fun sendMessage(
        apiKey: String,
        prompt: PromptParts,
        history: List<ChatMessage>,
        model: String?,
        maxTokens: Int,
        baseUrl: String?,
    ): ChatResult = withContext(Dispatchers.IO) {
        val key = requireKey(apiKey)
        val prepared = buildRequestMessages(prompt, history)
        complete(key, prepared.messages, model, maxTokens, hasImage = prepared.hasImage)
    }

    /**
     * Отправляет запрос с потоковым ответом (stream: true).
     * Каждый кусок текста сразу передаётся в onChunk, чтобы показать ответ по мере печати.
     */
    suspend fun sendMessageStream(
        apiKey: String,
        prompt: PromptParts,
        history: List<ChatMessage>,
        model: String?,
        maxTokens: Int,
        onChunk: (String) -> Unit,
    ): ChatResult = withContext(Dispatchers.IO) {
        val key = requireKey(apiKey)
        val prepared = buildRequestMessages(prompt, history)
        streamComplete(key, prepared.messages, model, maxTokens, prepared.hasImage, onChunk)
    }

    /**
     * Загружает изображение в хранилище файлов Гигачат и возвращает его идентификатор.
     * Идентификатор затем передаётся в массиве attachments сообщения.
     */
    suspend fun uploadImage(apiKey: String, filePath: String): String = withContext(Dispatchers.IO) {
        val key = requireKey(apiKey)
        val file = File(filePath)
        if (!file.exists()) {
            throw GigaChatException("Не удалось найти изображение на устройстве. Прикрепите его ещё раз.")
        }
        if (file.length() > MAX_IMAGE_BYTES) {
            throw GigaChatException("Изображение слишком большое. Выберите фото поменьше (до 15 МБ).")
        }
        var token = getAccessToken(key, forceRefresh = false)
        var response = try {
            executeUpload(token, file)
        } catch (e: IOException) {
            throw mapNetworkError(e)
        }
        if (response.code == 401) {
            response.close()
            invalidateToken()
            token = getAccessToken(key, forceRefresh = true)
            response = try {
                executeUpload(token, file)
            } catch (e: IOException) {
                throw mapNetworkError(e)
            }
        }
        response.use { result ->
            val rawBody = result.body?.string().orEmpty()
            if (!result.isSuccessful) {
                throw GigaChatException(
                    mapFileHttpError(result.code),
                    needsApiKey = result.code == 401 || result.code == 403,
                )
            }
            val id = try {
                JSONObject(rawBody).optString("id")
            } catch (_: JSONException) {
                ""
            }
            if (id.isBlank()) {
                throw GigaChatException("Гигачат не принял изображение. Попробуйте другое фото.")
            }
            return@withContext id
        }
    }

    /**
     * Первый шаг рисования: «модель сама себе даёт задание» — составляет
     * подробное описание сцены для генератора изображений.
     */
    suspend fun composeImagePrompt(
        apiKey: String,
        characterContext: String,
        history: List<ChatMessage>,
        isPhoto: Boolean,
    ): String = withContext(Dispatchers.IO) {
        val key = requireKey(apiKey)
        val requestMessages = JSONArray()
        requestMessages.put(
            JSONObject()
                .put("role", "system")
                .put("content", imageTaskSystemPrompt(isPhoto)),
        )
        requestMessages.put(
            JSONObject()
                .put("role", "user")
                .put("content", imageTaskUserPrompt(characterContext, history, isPhoto)),
        )
        complete(key, requestMessages, model = null, maxTokens = 400, logLabel = "draw-task").content.trim()
    }

    /**
     * Рисует изображение встроенной функцией text2image (function_call: auto),
     * скачивает готовый JPG из хранилища файлов и возвращает байты и подпись.
     */
    suspend fun generateImage(
        apiKey: String,
        characterStylePrompt: String,
        imageTask: String,
        isPhoto: Boolean,
    ): GeneratedImage = withContext(Dispatchers.IO) {
        val key = requireKey(apiKey)
        var token = getAccessToken(key, forceRefresh = false)
        var model = resolveImageModel(token)
        val systemContent = (characterStylePrompt.trim() + "\n\n" + imageStyleInstruction(isPhoto)).trim()
        val requestMessages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemContent))
            .put(JSONObject().put("role", "user").put("content", imageRequestText(imageTask, isPhoto)))

        var response = try {
            executeImageGeneration(token, model, requestMessages)
        } catch (e: IOException) {
            throw mapNetworkError(e)
        }
        if (response.code == 401) {
            response.close()
            invalidateToken()
            token = getAccessToken(key, forceRefresh = true)
            model = resolveImageModel(token)
            response = try {
                executeImageGeneration(token, model, requestMessages)
            } catch (e: IOException) {
                throw mapNetworkError(e)
            }
        }
        val content = response.use { result ->
            if (!result.isSuccessful) {
                throw GigaChatException(mapImageHttpError(result.code), needsApiKey = result.code == 401)
            }
            val body = result.body?.string().orEmpty()
            try {
                JSONObject(body).optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.opt("content") as? String
            } catch (_: JSONException) {
                null
            } ?: throw unexpectedResponse()
        }

        val fileId = IMG_SRC_REGEX.find(content)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            ?: throw GigaChatException("Гигачат не нарисовал изображение. Попробуйте ещё раз.")
        val bytes = downloadGeneratedFile(key, fileId)
        val caption = content
            .replace(IMG_TAG_REGEX, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        GeneratedImage(bytes, caption)
    }

    private fun executeImageGeneration(token: String, model: String, messages: JSONArray): Response {
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("function_call", "auto")
        val request = Request.Builder()
            .url(CHAT_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return httpClient.newCall(request).execute()
    }

    private fun downloadGeneratedFile(key: String, fileId: String): ByteArray {
        var token = getAccessToken(key, forceRefresh = false)
        var response = try {
            executeFileContent(token, fileId, usePost = false)
        } catch (e: IOException) {
            throw mapNetworkError(e)
        }
        if (response.code == 405) {
            response.close()
            response = try {
                executeFileContent(token, fileId, usePost = true)
            } catch (e: IOException) {
                throw mapNetworkError(e)
            }
        }
        if (response.code == 401) {
            response.close()
            invalidateToken()
            token = getAccessToken(key, forceRefresh = true)
            response = try {
                executeFileContent(token, fileId, usePost = false)
            } catch (e: IOException) {
                throw mapNetworkError(e)
            }
        }
        return response.use { result ->
            if (!result.isSuccessful) {
                throw GigaChatException(mapFileHttpError(result.code), needsApiKey = result.code == 401)
            }
            val bytes = result.body?.bytes() ?: ByteArray(0)
            if (bytes.isEmpty()) {
                throw GigaChatException("Гигачат вернул пустое изображение. Попробуйте ещё раз.")
            }
            bytes
        }
    }

    private fun executeFileContent(token: String, fileId: String, usePost: Boolean): Response {
        val url = "$FILES_URL/$fileId/content"
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "image/jpeg, application/octet-stream")
        if (usePost) {
            builder.post(ByteArray(0).toRequestBody(null))
        } else {
            builder.get()
        }
        return httpClient.newCall(builder.build()).execute()
    }

    private fun resolveImageModel(token: String): String {
        val request = Request.Builder()
            .url(MODELS_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .get()
            .build()
        val fromApi = try {
            httpClient.newCall(request).execute().use { result ->
                if (!result.isSuccessful) return@use null
                val ids = parseModelIds(result.body?.string().orEmpty())
                IMAGE_MODEL_PREFERENCE.firstOrNull { it in ids }
            }
        } catch (_: IOException) {
            null
        }
        return fromApi ?: DEFAULT_IMAGE_MODEL
    }

    private fun executeUpload(token: String, file: File): Response {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("purpose", "general")
            .addFormDataPart("file", file.name, file.asRequestBody("image/jpeg".toMediaType()))
            .build()
        val request = Request.Builder()
            .url(FILES_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .post(body)
            .build()
        return httpClient.newCall(request).execute()
    }

    /**
     * Просит модель обновить краткую сводку (память) диалога.
     * В запрос идут только старые сообщения, которые уже не помещаются в активное окно.
     */
    override suspend fun summarizeMemory(
        apiKey: String,
        existingMemory: String,
        messages: List<ChatMessage>,
        model: String?,
        maxTokens: Int,
        baseUrl: String?,
    ): String = withContext(Dispatchers.IO) {
        val key = requireKey(apiKey)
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
        complete(key, requestMessages, model, maxTokens, logLabel = "memory").content
    }

    /** Автосбор фактов: отдельный короткий запрос, ответ — строки новых фактов. */
    override suspend fun extractFacts(
        apiKey: String,
        existingMemory: String,
        messages: List<ChatMessage>,
        model: String?,
        maxTokens: Int,
        baseUrl: String?,
    ): String = withContext(Dispatchers.IO) {
        val key = requireKey(apiKey)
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
        complete(key, requestMessages, model, maxTokens, logLabel = "facts").content
    }

    private fun requireKey(apiKey: String): String {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            throw GigaChatException(
                "Ключ API не указан. Откройте настройки, сохраните ключ и нажмите «Повторить».",
                needsApiKey = true,
            )
        }
        return key
    }

    private fun complete(
        key: String,
        requestMessages: JSONArray,
        model: String?,
        maxTokens: Int,
        logLabel: String = "chat",
        hasImage: Boolean = false,
    ): ChatResult {
        val requestedModel = model?.trim()?.takeIf { it.isNotEmpty() }
        var token = getAccessToken(key, forceRefresh = false)
        var chosenModel = when {
            requestedModel == null && hasImage -> resolveVisionModel(token)
            requestedModel != null && hasImage && !supportsVision(requestedModel) -> resolveVisionModel(token)
            requestedModel != null -> requestedModel
            else -> resolveModel(token)
        }

        var response = try {
            executeChat(token, chosenModel, requestMessages, maxTokens)
        } catch (e: IOException) {
            throw mapNetworkError(e)
        }

        if (response.code == 401) {
            // Токен мог истечь раньше срока — получаем новый и пробуем один раз.
            response.close()
            invalidateToken()
            token = getAccessToken(key, forceRefresh = true)
            chosenModel = when {
                requestedModel == null && hasImage -> resolveVisionModel(token)
                requestedModel != null && hasImage && !supportsVision(requestedModel) -> resolveVisionModel(token)
                requestedModel != null -> requestedModel
                else -> resolveModel(token)
            }
            response = try {
                executeChat(token, chosenModel, requestMessages, maxTokens)
            } catch (e: IOException) {
                throw mapNetworkError(e)
            }
        }

        response.use { result ->
            if (!result.isSuccessful) {
                throw GigaChatException(mapChatHttpError(result.code), needsApiKey = result.code == 401)
            }
            val body = result.body?.string().orEmpty()
            val parsed = parseChatResponse(body)
            parsed.usage?.let { usage ->
                Log.i(
                    LOG_TAG,
                    "GigaChat tokens ($logLabel, model=$chosenModel): " +
                        "prompt=${usage.promptTokens}, completion=${usage.completionTokens}, total=${usage.totalTokens}",
                )
            }
            return parsed
        }
    }

    private fun streamComplete(
        key: String,
        requestMessages: JSONArray,
        model: String?,
        maxTokens: Int,
        hasImage: Boolean,
        onChunk: (String) -> Unit,
    ): ChatResult {
        val requestedModel = model?.trim()?.takeIf { it.isNotEmpty() }
        var token = getAccessToken(key, forceRefresh = false)
        var chosenModel = when {
            requestedModel == null && hasImage -> resolveVisionModel(token)
            requestedModel != null && hasImage && !supportsVision(requestedModel) -> resolveVisionModel(token)
            requestedModel != null -> requestedModel
            else -> resolveModel(token)
        }

        var response = try {
            executeChatStream(token, chosenModel, requestMessages, maxTokens)
        } catch (e: IOException) {
            throw mapNetworkError(e)
        }

        if (response.code == 401) {
            response.close()
            invalidateToken()
            token = getAccessToken(key, forceRefresh = true)
            chosenModel = when {
                requestedModel == null && hasImage -> resolveVisionModel(token)
                requestedModel != null && hasImage && !supportsVision(requestedModel) -> resolveVisionModel(token)
                requestedModel != null -> requestedModel
                else -> resolveModel(token)
            }
            response = try {
                executeChatStream(token, chosenModel, requestMessages, maxTokens)
            } catch (e: IOException) {
                throw mapNetworkError(e)
            }
        }

        response.use { result ->
            if (!result.isSuccessful) {
                throw GigaChatException(mapChatHttpError(result.code), needsApiKey = result.code == 401)
            }
            val source = result.body?.source() ?: throw unexpectedResponse()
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
                    usage = TokenUsage(
                        promptTokens = u.optInt("prompt_tokens"),
                        completionTokens = u.optInt("completion_tokens"),
                        totalTokens = u.optInt("total_tokens"),
                    )
                }
                val delta = json.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("delta")
                    ?.opt("content") as? String
                if (!delta.isNullOrEmpty()) {
                    full.append(delta)
                    onChunk(delta)
                }
            }
            val text = full.toString().trim()
            if (text.isEmpty()) {
                throw GigaChatException("Гигачат вернул пустой ответ. Повторите попытку.")
            }
            usage?.let { u ->
                Log.i(
                    LOG_TAG,
                    "GigaChat tokens (stream, model=$chosenModel): " +
                        "prompt=${u.promptTokens}, completion=${u.completionTokens}, total=${u.totalTokens}",
                )
            }
            return ChatResult(text, usage)
        }
    }

    private fun executeChatStream(
        token: String,
        model: String,
        messages: JSONArray,
        maxTokens: Int,
    ): Response {
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", true)
            .put("temperature", ANSWER_TEMPERATURE)
        if (maxTokens > 0) {
            payload.put("max_tokens", maxTokens)
        }

        val request = Request.Builder()
            .url(CHAT_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return httpClient.newCall(request).execute()
    }

    /**
     * Возвращает список доступных чат-моделей из GET /v1/models.
     * Модели для эмбеддингов в список не попадают.
     */
    suspend fun fetchModels(apiKey: String): List<String> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            throw GigaChatException(
                "Ключ API не указан. Откройте настройки и сохраните ключ.",
                needsApiKey = true,
            )
        }
        val token = getAccessToken(key, forceRefresh = false)
        val request = Request.Builder()
            .url(MODELS_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .get()
            .build()
        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            throw mapNetworkError(e)
        }
        response.use { result ->
            if (result.code == 401) {
                invalidateToken()
                throw GigaChatException(
                    "Доступ к Гигачат не подтверждён. Проверьте ключ API в настройках.",
                    needsApiKey = true,
                )
            }
            if (!result.isSuccessful) {
                throw GigaChatException(mapChatHttpError(result.code))
            }
            val rawBody = result.body?.string().orEmpty()
            val ids = parseModelIds(rawBody)
            if (ids.isEmpty()) {
                throw GigaChatException("Гигачат не вернул список моделей. Повторите попытку позже.")
            }
            return@withContext ids
        }
    }

    /**
     * Проверяет ключ API до сохранения: запрашивает новый токен в OAuth.
     * Если ключ принят, токен остаётся в кэше для списка моделей и чата.
     */
    suspend fun verifyKey(apiKey: String) {
        withContext(Dispatchers.IO) {
            val key = requireKey(apiKey)
            getAccessToken(key, forceRefresh = true)
        }
    }

    private fun getAccessToken(key: String, forceRefresh: Boolean): String {
        val now = System.currentTimeMillis()
        val cached = cachedToken
        if (!forceRefresh && cachedForKey == key && cached != null && cached.expiresAt > now + TOKEN_REFRESH_MARGIN_MS) {
            return cached.value
        }
        if (cachedForKey != key) {
            cachedToken = null
            cachedForKey = null
        }

        val request = Request.Builder()
            .url(OAUTH_URL)
            .header("Authorization", "Basic $key")
            .header("RqUID", UUID.randomUUID().toString())
            .header("Accept", "application/json")
            .post("scope=$SCOPE".toRequestBody(FORM_MEDIA_TYPE))
            .build()

        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            throw mapNetworkError(e)
        }

        response.use { result ->
            val rawBody = result.body?.string().orEmpty()
            if (!result.isSuccessful) {
                val oauthError = parseOAuthError(rawBody)
                throw when {
                    result.code == 401 -> GigaChatException(
                        "Неверный ключ API. Проверьте ключ в настройках.",
                        needsApiKey = true,
                    )
                    result.code == 400 && oauthError == "invalid_scope" -> GigaChatException(
                        "Ключ не подходит для личного доступа GigaChat API (GIGACHAT_API_PERS). Проверьте тип ключа в личном кабинете.",
                        needsApiKey = true,
                    )
                    result.code == 400 -> GigaChatException(
                        "Не удалось получить доступ к Гигачат. Проверьте ключ API и его тариф.",
                        needsApiKey = true,
                    )
                    result.code == 429 -> GigaChatException(
                        "Слишком много запросов на получение доступа. Подождите немного и повторите.",
                    )
                    result.code >= 500 -> GigaChatException(
                        "Сервис авторизации Гигачат временно недоступен. Повторите попытку позже.",
                    )
                    else -> GigaChatException(
                        "Не удалось получить доступ к Гигачат (код ${result.code}). Повторите попытку.",
                    )
                }
            }

            val json = try {
                JSONObject(rawBody)
            } catch (_: JSONException) {
                throw unexpectedResponse()
            }
            val token = json.optString("access_token").takeIf { it.isNotBlank() } ?: throw unexpectedResponse()
            val fallbackExpiry = now + FALLBACK_TOKEN_LIFETIME_MS
            val expiresAt = json.optLong("expires_at", fallbackExpiry).let { if (it > 0L) it else fallbackExpiry }

            cachedToken = CachedToken(token, expiresAt)
            cachedForKey = key
            return token
        }
    }

    /**
     * Берёт идентификатор доступной чат-модели из GET /v1/models.
     * Старые имена моделей (например, «GigaChat») сервис больше не принимает
     * и отвечает 404, поэтому список запрашивается у API.
     */
    private fun resolveModel(token: String): String {
        cachedModel?.let { return it }
        val request = Request.Builder()
            .url(MODELS_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .get()
            .build()
        val fromApi = try {
            httpClient.newCall(request).execute().use { result ->
                if (!result.isSuccessful) return@use null
                pickModel(result.body?.string().orEmpty())
            }
        } catch (_: IOException) {
            null
        }
        val chosen = fromApi ?: DEFAULT_MODEL
        cachedModel = chosen
        return chosen
    }

    private fun parseModelIds(rawBody: String): List<String> = try {
        val data = JSONObject(rawBody).optJSONArray("data") ?: return emptyList()
        (0 until data.length()).mapNotNull { index ->
            data.optJSONObject(index)?.optString("id")?.takeIf { it.isNotBlank() }
        }.filter { !it.contains("embedding", ignoreCase = true) }.distinct()
    } catch (_: JSONException) {
        emptyList()
    }

    private fun pickModel(rawBody: String): String? {
        val ids = parseModelIds(rawBody)
        if (ids.isEmpty()) return null
        PREFERRED_MODELS.firstOrNull { it in ids }?.let { return it }
        return ids.firstOrNull()
    }

    /** Модель, которая умеет анализировать изображения (Pro, Max и новее). */
    private fun resolveVisionModel(token: String): String {
        cachedVisionModel?.let { return it }
        val request = Request.Builder()
            .url(MODELS_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .get()
            .build()
        val fromApi = try {
            httpClient.newCall(request).execute().use { result ->
                if (!result.isSuccessful) return@use null
                val ids = parseModelIds(result.body?.string().orEmpty())
                PREFERRED_VISION_MODELS.firstOrNull { it in ids }
            }
        } catch (_: IOException) {
            null
        }
        val chosen = fromApi ?: DEFAULT_VISION_MODEL
        cachedVisionModel = chosen
        return chosen
    }

    private fun supportsVision(model: String): Boolean {
        val lower = model.lowercase()
        return VISION_MARKERS.any { lower.contains(it) }
    }

    private fun executeChat(token: String, model: String, messages: JSONArray, maxTokens: Int): Response {
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", ANSWER_TEMPERATURE)
        if (maxTokens > 0) {
            payload.put("max_tokens", maxTokens)
        }

        val request = Request.Builder()
            .url(CHAT_URL)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return httpClient.newCall(request).execute()
    }

    private data class PreparedMessages(val messages: JSONArray, val hasImage: Boolean)

    private fun buildRequestMessages(prompt: PromptParts, history: List<ChatMessage>): PreparedMessages {
        val messages = JSONArray()
        messages.put(
            JSONObject()
                .put("role", "system")
                .put("content", prompt.system.trim()),
        )
        // Примеры диалога: пары user/assistant идут перед историей, как few-shot.
        prompt.examples.forEach { example ->
            messages.put(
                JSONObject()
                    .put("role", example.role)
                    .put("content", example.content),
            )
        }
        val recent = trimHistory(history)
        val tail = prompt.tail.trim()
        // Гигачат принимает не больше 10 изображений на запрос: берём самые свежие.
        val attachedIds = recent
            .mapNotNull { it.imageFileId.takeIf { id -> id.isNotBlank() } }
            .takeLast(MAX_IMAGES_PER_REQUEST)
            .toSet()
        var hasImage = false
        var tailAttached = false
        recent.forEachIndexed { index, message ->
            var content = message.content
            if (index == recent.lastIndex && tail.isNotEmpty() && message.role == ROLE_USER) {
                content = (content.trimEnd() + "\n\n" + tail).trim()
                tailAttached = true
            }
            val json = JSONObject()
                .put("role", message.role)
                .put("content", content)
            val fileId = message.imageFileId.takeIf { it.isNotBlank() && it in attachedIds }
            if (fileId != null && message.role == ROLE_USER) {
                if (content.isBlank()) {
                    json.put("content", "Посмотри на это изображение.")
                }
                json.put("attachments", JSONArray().put(fileId))
                hasImage = true
            }
            messages.put(json)
        }
        if (tail.isNotEmpty() && !tailAttached) {
            messages.put(
                JSONObject()
                    .put("role", "system")
                    .put("content", tail),
            )
        }
        return PreparedMessages(messages, hasImage)
    }

    private fun parseChatResponse(rawBody: String): ChatResult {
        val root = try {
            JSONObject(rawBody)
        } catch (_: JSONException) {
            throw unexpectedResponse()
        }
        val content = root.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.opt("content") as? String
        if (content.isNullOrBlank()) {
            throw GigaChatException("Гигачат вернул пустой ответ. Повторите попытку.")
        }
        val usage = root.optJSONObject("usage")?.let { json ->
            TokenUsage(
                promptTokens = json.optInt("prompt_tokens"),
                completionTokens = json.optInt("completion_tokens"),
                totalTokens = json.optInt("total_tokens"),
            )
        }
        return ChatResult(content.trim(), usage)
    }

    private fun parseOAuthError(rawBody: String): String? {
        return try {
            val json = JSONObject(rawBody)
            when {
                json.has("error") -> json.optString("error").takeIf { it.isNotBlank() }
                json.has("error_description") -> json.optString("error_description").takeIf { it.isNotBlank() }
                else -> null
            }
        } catch (_: JSONException) {
            null
        }
    }

    private fun mapFileHttpError(code: Int): String = when (code) {
        400 -> "Гигачат отклонил изображение. Попробуйте другое фото."
        401 -> "Доступ к Гигачат не подтверждён. Проверьте ключ API в настройках."
        403 -> "Доступ к Гигачат запрещён. Проверьте, что ключ API активен и у тарифа есть доступ."
        413 -> "Изображение слишком большое. Выберите фото поменьше."
        415 -> "Гигачат не поддерживает этот формат изображения. Попробуйте JPG или PNG."
        429 -> "Слишком много запросов к Гигачат. Подождите немного и повторите."
        in 500..599 -> "Сервис Гигачат временно недоступен. Повторите попытку позже."
        else -> "Не удалось загрузить изображение (код $code). Повторите попытку."
    }

    private fun mapImageHttpError(code: Int): String = when (code) {
        400 -> "Гигачат не смог нарисовать по этому заданию. Попробуйте ещё раз."
        401 -> "Доступ к Гигачат не подтверждён. Проверьте ключ API в настройках."
        403 -> "Доступ к рисованию запрещён. Проверьте, что ключ API активен и у тарифа есть доступ."
        404 -> "Модель для рисования недоступна. Проверьте ключ API и тариф."
        429 -> "Слишком много запросов к Гигачат. Подождите немного и повторите."
        in 500..599 -> "Сервис Гигачат временно недоступен. Повторите попытку позже."
        else -> "Гигачат не смог нарисовать изображение (код $code). Повторите попытку."
    }

    private fun mapChatHttpError(code: Int): String = when (code) {
        400 -> "Гигачат отклонил запрос. Проверьте ключ API и попробуйте ещё раз. " +
            "Если вы отправили изображение, выберите модель GigaChat-2-Pro или GigaChat-2-Max."
        401 -> "Доступ к Гигачат не подтверждён. Проверьте ключ API в настройках."
        403 -> "Доступ к Гигачат запрещён. Проверьте, что ключ API активен и у тарифа есть доступ."
        404 -> "Гигачат не нашёл выбранную модель. Выберите другую модель в меню «…» в чате."
        413 -> "Сообщение слишком длинное. Сократите текст и повторите."
        429 -> "Слишком много запросов к Гигачат. Подождите немного и повторите."
        in 500..599 -> "Сервис Гигачат временно недоступен. Повторите попытку позже."
        else -> "Гигачат вернул ошибку (код $code). Повторите попытку."
    }

    private fun mapNetworkError(error: Throwable): GigaChatException = when (error) {
        is UnknownHostException -> GigaChatException(
            "Нет подключения к интернету или сервер Гигачат недоступен. Проверьте сеть и повторите.",
            isNetwork = true,
        )
        is SocketTimeoutException -> GigaChatException(
            "Сервер Гигачат не ответил вовремя. Повторите попытку.",
            isNetwork = true,
        )
        is SSLException -> GigaChatException(
            "Не удалось установить защищённое соединение с Гигачат. Проверьте дату и время на устройстве.",
            isNetwork = true,
        )
        is ConnectException -> GigaChatException(
            "Не удалось подключиться к серверу Гигачат. Проверьте интернет и повторите.",
            isNetwork = true,
        )
        else -> GigaChatException(
            "Ошибка соединения с сервером Гигачат. Проверьте интернет и повторите.",
            isNetwork = true,
        )
    }

    private fun unexpectedResponse(): GigaChatException =
        GigaChatException("Сервис Гигачат вернул неожиданный ответ. Повторите попытку.")

    private fun buildHttpClient(): OkHttpClient {
        val trustManager = buildTrustManager()
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<TrustManager>(trustManager), null)

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun buildTrustManager(): X509TrustManager {
        val delegates = ArrayList<X509TrustManager>()

        // Обычные системные корни.
        val systemFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        systemFactory.init(null as KeyStore?)
        delegates += systemFactory.trustManagers.filterIsInstance<X509TrustManager>()

        // Корневой и выпускающий сертификаты НУЦ Минцифры из ресурсов приложения.
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
        val certificateFactory = CertificateFactory.getInstance("X.509")
        listOf(
            R.raw.russian_trusted_root_ca,
            R.raw.russian_trusted_sub_ca,
        ).forEachIndexed { index, resId ->
            appContext.resources.openRawResource(resId).use { input ->
                val certificate = certificateFactory.generateCertificate(input)
                keyStore.setCertificateEntry("russian_trusted_ca_$index", certificate)
            }
        }
        val russianFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        russianFactory.init(keyStore)
        delegates += russianFactory.trustManagers.filterIsInstance<X509TrustManager>()

        return CompositeTrustManager(delegates)
    }

    private data class CachedToken(val value: String, val expiresAt: Long)

    private class CompositeTrustManager(
        private val delegates: List<X509TrustManager>,
    ) : X509TrustManager {

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            checkChain(chain, authType, client = true)
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            checkChain(chain, authType, client = false)
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            delegates.flatMap { it.acceptedIssuers.toList() }.toTypedArray()

        private fun checkChain(chain: Array<out X509Certificate>?, authType: String?, client: Boolean) {
            var lastError: CertificateException? = null
            delegates.forEach { delegate ->
                try {
                    if (client) {
                        delegate.checkClientTrusted(chain, authType)
                    } else {
                        delegate.checkServerTrusted(chain, authType)
                    }
                    return
                } catch (e: CertificateException) {
                    lastError = e
                }
            }
            throw lastError ?: CertificateException("Нет доверенного сертификата")
        }
    }

    companion object {
        const val OAUTH_URL = "https://ngw.devices.sberbank.ru:9443/api/v2/oauth"
        const val CHAT_URL = "https://api.giga.chat/v1/chat/completions"
        const val MODELS_URL = "https://api.giga.chat/v1/models"
        const val FILES_URL = "https://api.giga.chat/v1/files"
        const val SCOPE = "GIGACHAT_API_PERS"
        const val DEFAULT_MODEL = "GigaChat-2-Lite"
        const val DEFAULT_MAX_TOKENS = 700
        const val MIN_MAX_TOKENS = 200
        const val MAX_MAX_TOKENS = 1500
        private const val SUMMARY_MAX_TOKENS = 600
        private const val LOG_TAG = "vLife"

        // «Авто» сначала берёт GigaChat-2-Lite: она быстрее и дешевле.
        // Более мощные модели — только по явному выбору пользователя.
        private val PREFERRED_MODELS = listOf(
            "GigaChat-2-Lite",
            "GigaChat",
            "GigaChat-2-Pro",
            "GigaChat-2-Max",
            "GigaChat-3-Ultra",
        )

        // Модели с анализом изображений: сначала Max, затем Pro и новые.
        private val PREFERRED_VISION_MODELS = listOf(
            "GigaChat-2-Max",
            "GigaChat-2-Pro",
            "GigaChat-3-Ultra",
            "GigaChat-3.5-Omni-435B-A28B",
        )
        private const val DEFAULT_VISION_MODEL = "GigaChat-2-Max"
        private val VISION_MARKERS = listOf("max", "pro", "ultra", "omni", "vision")
        private const val MAX_IMAGES_PER_REQUEST = 10
        private const val MAX_IMAGE_BYTES = 15L * 1024L * 1024L

        private const val DEFAULT_IMAGE_MODEL = "GigaChat-2-Max"
        private val IMAGE_MODEL_PREFERENCE = listOf(
            "GigaChat-2-Max",
            "GigaChat-2-Pro",
            "GigaChat-3-Ultra",
            "GigaChat",
        )
        private val IMG_TAG_REGEX = Regex("<img[^>]*>")
        private val IMG_SRC_REGEX = Regex("<img[^>]*src\\s*=\\s*\"([^\"]+)\"")

        private fun imageTaskSystemPrompt(isPhoto: Boolean): String =
            if (isPhoto) {
                "Ты — режиссёр и фотограф. Составь подробное задание для генератора реалистичных фотографий " +
                    "на русском языке: кто в кадре, внешность, одежда, поза, выражение лица, окружение, " +
                    "детали, свет, время суток, ракурс. Учитывай описание персонажа, начальную сцену и ход диалога. " +
                    "Верни только текст задания, без пояснений и без кавычек."
            } else {
                "Ты — художник. Составь подробное задание для генератора карандашных рисунков " +
                    "на русском языке: кто в кадре, внешность, одежда, поза, окружение, детали, композиция. " +
                    "Учитывай описание персонажа, начальную сцену и ход диалога. " +
                    "Верни только текст задания, без пояснений и без кавычек."
            }

        private fun imageTaskUserPrompt(
            characterContext: String,
            history: List<ChatMessage>,
            isPhoto: Boolean,
        ): String {
            val builder = StringBuilder()
            builder.append("Контекст персонажа и сцены:\n").append(characterContext.trim().take(2500)).append("\n\n")
            val recent = history.takeLast(8)
            if (recent.isNotEmpty()) {
                builder.append("Последние сообщения диалога:\n")
                recent.forEach { message ->
                    val speaker = if (message.isUser) "Пользователь" else "Персонаж"
                    val body = message.content.trim().take(500)
                    if (body.isNotEmpty()) builder.append(speaker).append(": ").append(body).append("\n")
                }
                builder.append("\n")
            }
            builder.append(
                if (isPhoto) {
                    "Персонаж хочет показать пользователю реалистичное фото. Опиши, что должно быть на фотографии."
                } else {
                    "Персонаж хочет показать пользователю карандашный рисунок. Опиши, что должно быть на рисунке."
                },
            )
            return builder.toString()
        }

        private fun imageStyleInstruction(isPhoto: Boolean): String =
            if (isPhoto) {
                "Сейчас ты рисуешь реалистичное фото для пользователя. " +
                    "После картинки коротко прокомментируй её в образе, одной-двумя фразами."
            } else {
                "Сейчас ты рисуешь карандашный рисунок для пользователя. " +
                    "После картинки коротко прокомментируй его в образе, одной-двумя фразами."
            }

        private fun imageRequestText(imageTask: String, isPhoto: Boolean): String =
            if (isPhoto) {
                "Сгенерируй фотореалистичное изображение как настоящую фотографию: реалистичный свет, " +
                    "детали, естественные пропорции, без текста и подписей. Сцена: $imageTask"
            } else {
                "Нарисуй простым карандашом на бумаге: чёрно-белый карандашный набросок со штриховкой, " +
                    "без текста и подписей. Сцена: $imageTask"
            }
        private const val TOKEN_REFRESH_MARGIN_MS = 60_000L
        private const val FALLBACK_TOKEN_LIFETIME_MS = 25 * 60_000L

        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
