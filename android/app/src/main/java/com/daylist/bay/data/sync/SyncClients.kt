package com.daylist.bay.data.sync

import com.daylist.bay.data.crypto.E2eeCrypto
import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.data.prefs.SyncConfig
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

class SyncException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class RemoteSyncItem(
    val itemId: String,
    val version: Long,
    val seq: Long,
    val deleted: Boolean,
    val ciphertext: String,
    val updatedAt: Long
)

data class PullResponse(
    val cursor: Long,
    val hasMore: Boolean,
    val items: List<RemoteSyncItem>
)

data class PushConflict(
    val itemId: String,
    val serverVersion: Long,
    val serverSeq: Long,
    val deleted: Boolean,
    val ciphertext: String
)

data class PushResponse(
    val cursor: Long,
    val accepted: List<RemoteSyncItem>,
    val conflicts: List<PushConflict>
)

data class RemoteDevice(
    val deviceId: String,
    val deviceName: String,
    val createdAt: Long,
    val lastSeenAt: Long
)

data class DevicesResponse(
    val currentDeviceId: String,
    val devices: List<RemoteDevice>
)

/**
 * Client for DayList Go E2EE Sync Server (REST incremental + WebSocket sub-second push + QR pairing).
 */
class RelaySyncClient(
    rawServerUrl: String,
    private val accessToken: String = "",
    private val http: OkHttpClient = defaultHttpClient()
) {
    val baseUrl: String = rawServerUrl.trim().trimEnd('/')

    init {
        val lower = baseUrl.lowercase()
        val ok = lower.startsWith("https://") ||
            lower.startsWith("http://127.0.0.1") ||
            lower.startsWith("http://localhost")
        if (!ok) throw SyncException("同步服务地址必须使用 HTTPS")
    }

    fun register(username: String, passphrase: String, deviceName: String): SyncConfig {
        val salt = E2eeCrypto.generateSalt(16)
        val keys = E2eeCrypto.deriveKeys(passphrase, salt)
        val body = JSONObject().apply {
            put("username", username.trim())
            put("kdf_salt", keys.kdfSaltB64)
            put("auth_proof", keys.authProofB64)
            put("device_name", deviceName)
        }
        val res = postJson("/v1/auth/register", body, auth = false)
        return SyncConfig(
            mode = SyncConfig.MODE_RELAY,
            serverUrl = baseUrl,
            username = res.getString("username"),
            accessToken = res.getString("access_token"),
            kdfSaltB64 = res.getString("kdf_salt"),
            dataKeyB64 = E2eeCrypto.b64uEncode(keys.dataKey)
        )
    }

    fun login(username: String, passphrase: String, deviceName: String): SyncConfig {
        val challenge = postJson(
            "/v1/auth/challenge",
            JSONObject().put("username", username.trim()),
            auth = false
        )
        val salt = challenge.getString("kdf_salt")
        val keys = E2eeCrypto.deriveKeys(passphrase, salt)
        val body = JSONObject().apply {
            put("username", username.trim())
            put("auth_proof", keys.authProofB64)
            put("device_name", deviceName)
        }
        val res = postJson("/v1/auth/login", body, auth = false)
        return SyncConfig(
            mode = SyncConfig.MODE_RELAY,
            serverUrl = baseUrl,
            username = res.getString("username"),
            accessToken = res.getString("access_token"),
            kdfSaltB64 = res.getString("kdf_salt"),
            dataKeyB64 = E2eeCrypto.b64uEncode(keys.dataKey)
        )
    }

    fun claimPairing(pairId: String, pairKeyB64: String, deviceName: String): SyncConfig {
        val pairKey = E2eeCrypto.b64uDecode(pairKeyB64)
        val res = postJson(
            "/v1/pair/claim",
            JSONObject().put("pair_id", pairId).put("device_name", deviceName),
            auth = false
        )
        val bundle = E2eeCrypto.decryptPairBundle(pairKey, res.getString("encrypted_bundle"))
        return SyncConfig(
            mode = SyncConfig.MODE_RELAY,
            serverUrl = baseUrl,
            username = res.getString("username"),
            accessToken = res.getString("access_token"),
            kdfSaltB64 = bundle.getString("kdf_salt_b64"),
            dataKeyB64 = bundle.getString("data_key_b64")
        )
    }

    fun pull(since: Long, limit: Int = 500): PullResponse {
        val req = Request.Builder()
            .url("$baseUrl/v1/sync/pull?since=$since&limit=$limit")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val json = executeJson(req)
        val arr = json.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    RemoteSyncItem(
                        itemId = o.getString("item_id"),
                        version = o.getLong("version"),
                        seq = o.getLong("seq"),
                        deleted = o.optBoolean("deleted", false),
                        ciphertext = o.getString("ciphertext"),
                        updatedAt = o.optLong("updated_at", 0L)
                    )
                )
            }
        }
        return PullResponse(
            cursor = json.optLong("cursor", since),
            hasMore = json.optBoolean("has_more", false),
            items = items
        )
    }

    fun push(changes: JSONArray): PushResponse {
        val json = postJson("/v1/sync/push", JSONObject().put("changes", changes), auth = true)
        val accArr = json.optJSONArray("accepted") ?: JSONArray()
        val accepted = buildList {
            for (i in 0 until accArr.length()) {
                val o = accArr.getJSONObject(i)
                add(
                    RemoteSyncItem(
                        itemId = o.getString("item_id"),
                        version = o.getLong("version"),
                        seq = o.getLong("seq"),
                        deleted = o.optBoolean("deleted", false),
                        ciphertext = o.optString("ciphertext", ""),
                        updatedAt = o.optLong("updated_at", 0L)
                    )
                )
            }
        }
        val confArr = json.optJSONArray("conflicts") ?: JSONArray()
        val conflicts = buildList {
            for (i in 0 until confArr.length()) {
                val o = confArr.getJSONObject(i)
                add(
                    PushConflict(
                        itemId = o.getString("item_id"),
                        serverVersion = o.getLong("server_version"),
                        serverSeq = o.optLong("server_seq", 0L),
                        deleted = o.optBoolean("deleted", false),
                        ciphertext = o.optString("ciphertext", "")
                    )
                )
            }
        }
        return PushResponse(
            cursor = json.optLong("cursor", 0L),
            accepted = accepted,
            conflicts = conflicts
        )
    }

    fun listDevices(): DevicesResponse {
        val req = Request.Builder()
            .url("$baseUrl/v1/devices")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val json = executeJson(req)
        val arr = json.optJSONArray("devices") ?: JSONArray()
        val list = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    RemoteDevice(
                        deviceId = o.optString("device_id"),
                        deviceName = o.optString("device_name", "未命名设备"),
                        createdAt = o.optLong("created_at", 0L),
                        lastSeenAt = o.optLong("last_seen_at", 0L)
                    )
                )
            }
        }
        return DevicesResponse(
            currentDeviceId = json.optString("current_device_id"),
            devices = list
        )
    }

    fun deleteDevice(deviceId: String): Boolean {
        val enc = URLEncoder.encode(deviceId, StandardCharsets.UTF_8.name())
        val req = Request.Builder()
            .url("$baseUrl/v1/devices/$enc")
            .header("Authorization", "Bearer $accessToken")
            .delete()
            .build()
        val json = executeJson(req)
        return json.optBoolean("deleted", true)
    }

    fun openRealtimeWebSocket(
        onConnected: () -> Unit,
        onRemoteSeq: (Long) -> Unit,
        onClosed: () -> Unit
    ): WebSocket {
        val wsBase = baseUrl
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
        val encoded = URLEncoder.encode(accessToken, StandardCharsets.UTF_8.name())
        val req = Request.Builder()
            .url("$wsBase/v1/ws?token=$encoded")
            .build()
        return http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onConnected()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = JSONObject(text)
                    val type = obj.optString("type")
                    val seq = obj.optLong("seq", 0L)
                    if (type == "hello" || type == "changed") {
                        onRemoteSeq(seq)
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onClosed()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onClosed()
            }
        })
    }

    private fun postJson(path: String, body: JSONObject, auth: Boolean): JSONObject {
        val builder = Request.Builder()
            .url(baseUrl + path)
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .header("Content-Type", "application/json; charset=utf-8")
        if (auth) builder.header("Authorization", "Bearer $accessToken")
        return executeJson(builder.build())
    }

    private fun executeJson(req: Request): JSONObject {
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (!resp.isSuccessful) {
                val msg = json?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "服务器返回 HTTP ${resp.code}"
                throw SyncException(msg)
            }
            return json ?: JSONObject()
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()

        fun parsePairingQr(rawQr: String, deviceName: String): SyncConfig {
            val obj = runCatching { JSONObject(rawQr.trim()) }.getOrElse {
                throw SyncException("无法识别该二维码内容")
            }
            return when (obj.optString("mode")) {
                "relay" -> {
                    val server = obj.getString("server")
                    val pairId = obj.getString("pair_id")
                    val pairKey = obj.getString("pair_key")
                    RelaySyncClient(server).claimPairing(pairId, pairKey, deviceName)
                }
                "webdav" -> {
                    SyncConfig(
                        mode = SyncConfig.MODE_WEBDAV,
                        webdavUrl = obj.getString("url"),
                        webdavUser = obj.getString("user"),
                        webdavPass = obj.getString("pass"),
                        dataKeyB64 = obj.getString("data_key")
                    )
                }
                else -> throw SyncException("不支持的日笺配对码类型")
            }
        }
    }
}

/**
 * Lock-free per-device encrypted snapshot sync for Jianguoyun / Nextcloud / WebDAV.
 */
class WebDavE2eeClient(
    rawUrl: String,
    username: String,
    password: String,
    private val dataKey: ByteArray,
    private val http: OkHttpClient = RelaySyncClient.defaultHttpClient()
) {
    val baseUrl: String = rawUrl.trim().trimEnd('/') + "/"
    private val authHeader = Credentials.basic(username, password, StandardCharsets.UTF_8)

    init {
        val lower = baseUrl.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://127.0.0.1")) {
            throw SyncException("WebDAV 地址必须使用 HTTPS")
        }
    }

    fun testConnection() {
        ensureDirs()
    }

    fun fetchPeerSnapshots(
        myDeviceId: String,
        knownEtags: MutableMap<String, String>
    ): List<TaskEntity> {
        ensureDirs()
        val devicesUrl = "${baseUrl}devices/"
        val propReq = Request.Builder()
            .url(devicesUrl)
            .method("PROPFIND", PROPFIND_XML.toRequestBody(XML_MEDIA))
            .header("Authorization", authHeader)
            .header("Depth", "1")
            .header("Content-Type", "application/xml; charset=utf-8")
            .build()

        val xml = http.newCall(propReq).execute().use { resp ->
            if (resp.code !in setOf(200, 207)) {
                throw SyncException("读取 WebDAV 目录失败（HTTP ${resp.code}）")
            }
            resp.body?.string().orEmpty().trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        }

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val responses = doc.documentElement.getElementsByTagNameNS("DAV:", "response")
        val baseUri = URI(devicesUrl)
        val myFile = "$myDeviceId.json.enc"
        val out = mutableListOf<TaskEntity>()

        for (i in 0 until responses.length) {
            val elem = responses.item(i) as? Element ?: continue
            val href = elem.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim() ?: continue
            val etag = elem.getElementsByTagNameNS("DAV:", "getetag").item(0)?.textContent?.trim() ?: ""
            if (!href.endsWith(".json.enc") || href.endsWith("/$myFile") || href == myFile) continue
            if (etag.isNotEmpty() && knownEtags[href] == etag) continue

            val fileUrl = baseUri.resolve(href).toString()
            val getReq = Request.Builder().url(fileUrl).header("Authorization", authHeader).get().build()
            val blob = http.newCall(getReq).execute().use { r ->
                if (!r.isSuccessful) return@use null
                r.body?.string()?.trim()
            } ?: continue

            val snap = E2eeCrypto.decryptJson(dataKey, "daylist-v2-webdav-snapshot", blob)
            val arr = snap.optJSONArray("items") ?: JSONArray()
            for (j in 0 until arr.length()) {
                val o = arr.getJSONObject(j)
                val ver = o.optLong("version", 1L)
                out.add(TaskEntity.fromPayloadJson(o, version = ver, baseVersion = ver, dirty = false))
            }
            if (etag.isNotEmpty()) knownEtags[href] = etag
        }
        return out
    }

    fun uploadMySnapshot(myDeviceId: String, allTasks: List<TaskEntity>) {
        ensureDirs()
        val arr = JSONArray()
        for (t in allTasks) {
            val obj = t.toPayloadJson().apply { put("version", t.version) }
            arr.put(obj)
        }
        val snap = JSONObject().apply {
            put("device_id", myDeviceId)
            put("exported_millis", System.currentTimeMillis())
            put("items", arr)
        }
        val blob = E2eeCrypto.encryptJson(dataKey, "daylist-v2-webdav-snapshot", snap)
        val req = Request.Builder()
            .url("${baseUrl}devices/$myDeviceId.json.enc")
            .put(blob.toRequestBody(TEXT_MEDIA))
            .header("Authorization", authHeader)
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code !in setOf(200, 201, 204)) {
                throw SyncException("上传 WebDAV 密文失败（HTTP ${resp.code}）")
            }
        }
    }

    private fun ensureDirs() {
        for (u in listOf(baseUrl, "${baseUrl}devices/")) {
            val req = Request.Builder()
                .url(u)
                .method("MKCOL", ByteArray(0).toRequestBody(null))
                .header("Authorization", authHeader)
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code !in setOf(200, 201, 204, 301, 405, 409)) {
                    throw SyncException("无法创建 WebDAV 目录（HTTP ${resp.code}）")
                }
            }
        }
    }

    companion object {
        private val XML_MEDIA = "application/xml; charset=utf-8".toMediaType()
        private val TEXT_MEDIA = "text/plain; charset=utf-8".toMediaType()
        private const val PROPFIND_XML =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getetag/></d:prop></d:propfind>"""
    }
}
