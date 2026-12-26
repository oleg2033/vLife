package com.vlife.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Хранит ключ API только на устройстве, в зашифрованном виде.
 * Файл настроек исключён из резервного копирования (allowBackup=false).
 */
class SecureKeyStore(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        createPrefs()
    }

    fun getApiKey(): String = prefs.getString(KEY_API, "").orEmpty()

    fun hasApiKey(): Boolean = getApiKey().isNotBlank()

    fun saveApiKey(key: String) {
        prefs.edit().putString(KEY_API, key).apply()
    }

    /** Удаляет ключ API с устройства. */
    fun clearApiKey() {
        prefs.edit().remove(KEY_API).apply()
    }

    fun getAltApiKey(): String = prefs.getString(KEY_ALT_API, "").orEmpty()

    fun hasAltApiKey(): Boolean = getAltApiKey().isNotBlank()

    /** Сохраняет ключ альтернативного провайдера; пустая строка удаляет ключ. */
    fun saveAltApiKey(key: String) {
        val value = key.trim()
        if (value.isEmpty()) {
            prefs.edit().remove(KEY_ALT_API).apply()
        } else {
            prefs.edit().putString(KEY_ALT_API, value).apply()
        }
    }

    fun clearAltApiKey() {
        prefs.edit().remove(KEY_ALT_API).apply()
    }

    @Suppress("DEPRECATION")
    private fun createPrefs(): SharedPreferences {
        return try {
            openEncryptedPrefs()
        } catch (_: Exception) {
            // Если зашифрованное хранилище повреждено, начинаем с чистого файла.
            // Пользователю придётся ввести ключ заново.
            appContext.deleteSharedPreferences(FILE_NAME)
            openEncryptedPrefs()
        }
    }

    @Suppress("DEPRECATION")
    private fun openEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            appContext,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    companion object {
        private const val FILE_NAME = "vlife_secure_prefs"
        private const val KEY_API = "gigachat_api_key"
        private const val KEY_ALT_API = "alternative_api_key"
    }
}
