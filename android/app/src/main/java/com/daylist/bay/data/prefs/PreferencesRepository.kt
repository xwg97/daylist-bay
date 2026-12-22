package com.daylist.bay.data.prefs

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.dataStore by preferencesDataStore(name = "daylist_bay_v2_prefs")

data class UserSettings(
    val groupByWeek: Boolean = true,
    val sortOrder: Int = 0, // 0=due asc, 1=due desc, 2=title
    val hideUndated: Boolean = false,
    val soundEnabled: Boolean = true,
    val defaultLeadMinutes: Int = 0,
    val snoozeMinutes: Int = 10,
    val syncIntervalMinutes: Int = 15,
    val foregroundPollSeconds: Int = 30,
    val widgetOpacityPercent: Int = 92,
    val fontSizeSp: Int = 15,
    val themeMode: Int = 0, // 0=system, 1=light, 2=dark
    val lastSyncMillis: Long = 0L
)

data class SyncConfig(
    val mode: String = MODE_OFFLINE, // offline | relay | webdav
    val serverUrl: String = "",
    val username: String = "",
    val accessToken: String = "",
    val kdfSaltB64: String = "",
    val dataKeyB64: String = "",
    val webdavUrl: String = "",
    val webdavUser: String = "",
    val webdavPass: String = ""
) {
    val isRelayReady: Boolean
        get() = mode == MODE_RELAY && serverUrl.isNotBlank() && accessToken.isNotBlank() && dataKeyB64.isNotBlank()

    val isWebDavReady: Boolean
        get() = mode == MODE_WEBDAV && webdavUrl.isNotBlank() && webdavUser.isNotBlank() && webdavPass.isNotBlank() && dataKeyB64.isNotBlank()

    val isCloudActive: Boolean get() = isRelayReady || isWebDavReady

    fun toJson(): String = JSONObject().apply {
        put("mode", mode)
        put("serverUrl", serverUrl)
        put("username", username)
        put("accessToken", accessToken)
        put("kdfSaltB64", kdfSaltB64)
        put("dataKeyB64", dataKeyB64)
        put("webdavUrl", webdavUrl)
        put("webdavUser", webdavUser)
        put("webdavPass", webdavPass)
    }.toString()

    companion object {
        const val MODE_OFFLINE = "offline"
        const val MODE_RELAY = "relay"
        const val MODE_WEBDAV = "webdav"

        fun fromJson(raw: String?): SyncConfig {
            if (raw.isNullOrBlank()) return SyncConfig()
            return runCatching {
                val o = JSONObject(raw)
                SyncConfig(
                    mode = o.optString("mode", MODE_OFFLINE),
                    serverUrl = o.optString("serverUrl", ""),
                    username = o.optString("username", ""),
                    accessToken = o.optString("accessToken", ""),
                    kdfSaltB64 = o.optString("kdfSaltB64", ""),
                    dataKeyB64 = o.optString("dataKeyB64", ""),
                    webdavUrl = o.optString("webdavUrl", ""),
                    webdavUser = o.optString("webdavUser", ""),
                    webdavPass = o.optString("webdavPass", "")
                )
            }.getOrDefault(SyncConfig())
        }
    }
}

class SecretStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readSyncConfig(): SyncConfig {
        val raw = decrypt(prefs.getString(KEY_SYNC_CFG, null))
        return SyncConfig.fromJson(raw)
    }

    fun saveSyncConfig(config: SyncConfig) {
        prefs.edit().putString(KEY_SYNC_CFG, encrypt(config.toJson())).apply()
    }

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = "and-" + UUID.randomUUID().toString().replace("-", "").take(12)
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ct.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ct, 0, combined, 1 + iv.size, ct.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String?): String? {
        if (encoded.isNullOrEmpty()) return null
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLen = combined[0].toInt() and 0xFF
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ct = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val PREFS_NAME = "daylist_v2_secret"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "daylist_bay_v2_aes"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SYNC_CFG = "sync_cfg_enc"
        private const val KEY_DEVICE_ID = "device_id"
    }
}

class PreferencesRepository(private val context: Context) {
    private val secretStore = SecretStore(context)

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { p ->
        UserSettings(
            groupByWeek = p[GROUP_BY_WEEK] ?: true,
            sortOrder = (p[SORT_ORDER] ?: 0).coerceIn(0, 2),
            hideUndated = p[HIDE_UNDATED] ?: false,
            soundEnabled = p[SOUND_ENABLED] ?: true,
            defaultLeadMinutes = p[DEFAULT_LEAD] ?: 0,
            snoozeMinutes = p[SNOOZE_MINUTES] ?: 10,
            syncIntervalMinutes = (p[SYNC_INTERVAL] ?: 15).coerceAtLeast(15),
            foregroundPollSeconds = p[FOREGROUND_POLL] ?: 30,
            widgetOpacityPercent = (p[WIDGET_OPACITY] ?: 92).coerceIn(60, 100),
            fontSizeSp = (p[FONT_SIZE] ?: 15).coerceIn(13, 19),
            themeMode = (p[THEME_MODE] ?: 0).coerceIn(0, 2),
            lastSyncMillis = p[LAST_SYNC_MILLIS] ?: 0L
        )
    }

    suspend fun getSettings(): UserSettings = settingsFlow.first()

    suspend fun updateSettings(transform: (UserSettings) -> UserSettings) {
        val current = getSettings()
        val updated = transform(current)
        context.dataStore.edit { p ->
            p[GROUP_BY_WEEK] = updated.groupByWeek
            p[SORT_ORDER] = updated.sortOrder.coerceIn(0, 2)
            p[HIDE_UNDATED] = updated.hideUndated
            p[SOUND_ENABLED] = updated.soundEnabled
            p[DEFAULT_LEAD] = updated.defaultLeadMinutes
            p[SNOOZE_MINUTES] = updated.snoozeMinutes
            p[SYNC_INTERVAL] = updated.syncIntervalMinutes.coerceAtLeast(15)
            p[FOREGROUND_POLL] = updated.foregroundPollSeconds
            p[WIDGET_OPACITY] = updated.widgetOpacityPercent.coerceIn(60, 100)
            p[FONT_SIZE] = updated.fontSizeSp.coerceIn(13, 19)
            p[THEME_MODE] = updated.themeMode.coerceIn(0, 2)
            p[LAST_SYNC_MILLIS] = updated.lastSyncMillis
        }
    }

    suspend fun setLastSyncMillis(millis: Long) {
        context.dataStore.edit { it[LAST_SYNC_MILLIS] = millis }
    }

    suspend fun getSyncCursor(): Long = context.dataStore.data.first()[SYNC_CURSOR] ?: 0L

    suspend fun setSyncCursor(cursor: Long) {
        context.dataStore.edit { it[SYNC_CURSOR] = cursor }
    }

    suspend fun getWebDavEtags(): MutableMap<String, String> {
        val raw = context.dataStore.data.first()[WEBDAV_ETAGS].orEmpty()
        val map = mutableMapOf<String, String>()
        runCatching {
            val o = JSONObject(raw)
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = o.optString(k, "")
            }
        }
        return map
    }

    suspend fun setWebDavEtags(etags: Map<String, String>) {
        val o = JSONObject()
        etags.forEach { (k, v) -> o.put(k, v) }
        context.dataStore.edit { it[WEBDAV_ETAGS] = o.toString() }
    }

    fun readSyncConfig(): SyncConfig = secretStore.readSyncConfig()
    fun saveSyncConfig(config: SyncConfig) = secretStore.saveSyncConfig(config)
    fun deviceId(): String = secretStore.getOrCreateDeviceId()

    companion object {
        private val GROUP_BY_WEEK = booleanPreferencesKey("group_by_week")
        private val SORT_ORDER = intPreferencesKey("sort_order")
        private val HIDE_UNDATED = booleanPreferencesKey("hide_undated")
        private val SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        private val DEFAULT_LEAD = intPreferencesKey("default_lead")
        private val SNOOZE_MINUTES = intPreferencesKey("snooze_minutes")
        private val SYNC_INTERVAL = intPreferencesKey("sync_interval")
        private val FOREGROUND_POLL = intPreferencesKey("foreground_poll")
        private val WIDGET_OPACITY = intPreferencesKey("widget_opacity")
        private val FONT_SIZE = intPreferencesKey("font_size")
        private val THEME_MODE = intPreferencesKey("theme_mode")
        private val LAST_SYNC_MILLIS = longPreferencesKey("last_sync_millis")
        private val SYNC_CURSOR = longPreferencesKey("sync_cursor")
        private val WEBDAV_ETAGS = stringPreferencesKey("webdav_etags")
    }
}
