package com.daylist.bay.data.crypto

import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Byte-for-byte compatible E2EE engine matching Windows `desktop/crypto_e2ee.py`:
 * - MasterKey = PBKDF2-HMAC-SHA256(passphrase, kdf_salt, 600_000, 32)
 * - AuthKey   = HKDF-SHA256(MasterKey, kdf_salt, "daylist-v2-auth-key", 32)
 * - DataKey   = HKDF-SHA256(MasterKey, kdf_salt, "daylist-v2-data-key", 32)
 * - Envelope  = "v1:" + base64url_nopad(nonce_12 + AES_256_GCM(key, nonce_12, utf8_json, aad))
 */
data class DerivedKeys(
    val kdfSaltB64: String,
    val authProofB64: String,
    val dataKey: ByteArray
)

object E2eeCrypto {
    private const val KDF_ITERATIONS = 600_000
    private const val INFO_AUTH = "daylist-v2-auth-key"
    private const val INFO_DATA = "daylist-v2-data-key"
    private const val ENVELOPE_PREFIX = "v1:"
    private val rng = SecureRandom()

    fun b64uEncode(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun b64uDecode(text: String): ByteArray =
        Base64.getUrlDecoder().decode(text)

    fun generateSalt(length: Int = 16): String {
        val b = ByteArray(length)
        rng.nextBytes(b)
        return b64uEncode(b)
    }

    fun generateKey(): ByteArray {
        val b = ByteArray(32)
        rng.nextBytes(b)
        return b
    }

    fun webdavSaltForUser(user: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("daylist-webdav:${user.trim().lowercase()}".toByteArray(Charsets.UTF_8))
        return b64uEncode(digest.copyOfRange(0, 16))
    }

    fun deriveKeys(
        passphrase: String,
        kdfSaltB64: String,
        iterations: Int = KDF_ITERATIONS
    ): DerivedKeys {
        val salt = b64uDecode(kdfSaltB64)
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val master = skf.generateSecret(spec).encoded
        val authKey = hkdfSha256(master, salt, INFO_AUTH.toByteArray(Charsets.UTF_8), 32)
        val dataKey = hkdfSha256(master, salt, INFO_DATA.toByteArray(Charsets.UTF_8), 32)
        return DerivedKeys(
            kdfSaltB64 = kdfSaltB64,
            authProofB64 = b64uEncode(authKey),
            dataKey = dataKey
        )
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmacSha256(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val input = ByteArray(t.size + info.size + 1)
            System.arraycopy(t, 0, input, 0, t.size)
            System.arraycopy(info, 0, input, t.size, info.size)
            input[input.lastIndex] = counter.toByte()
            t = hmacSha256(prk, input)
            val take = minOf(t.size, length - offset)
            System.arraycopy(t, 0, out, offset, take)
            offset += take
            counter++
        }
        return out
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun encryptJson(key: ByteArray, aad: String, payload: JSONObject): String {
        val raw = payload.toString().toByteArray(Charsets.UTF_8)
        val nonce = ByteArray(12)
        rng.nextBytes(nonce)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val ct = cipher.doFinal(raw)
        val packed = ByteArray(nonce.size + ct.size)
        System.arraycopy(nonce, 0, packed, 0, nonce.size)
        System.arraycopy(ct, 0, packed, nonce.size, ct.size)
        return ENVELOPE_PREFIX + b64uEncode(packed)
    }

    fun decryptJson(key: ByteArray, aad: String, blob: String): JSONObject {
        require(blob.startsWith(ENVELOPE_PREFIX)) { "不支持的加密格式版本" }
        val packed = b64uDecode(blob.removePrefix(ENVELOPE_PREFIX))
        require(packed.size >= 28) { "密文长度无效" }
        val nonce = packed.copyOfRange(0, 12)
        val ct = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val raw = cipher.doFinal(ct)
        return JSONObject(String(raw, Charsets.UTF_8))
    }

    fun encryptTask(dataKey: ByteArray, itemId: String, version: Long, payload: JSONObject): String =
        encryptJson(dataKey, "$itemId:$version", payload)

    fun decryptTask(dataKey: ByteArray, itemId: String, version: Long, blob: String): JSONObject =
        decryptJson(dataKey, "$itemId:$version", blob)

    fun encryptPairBundle(pairKey: ByteArray, bundle: JSONObject): String =
        encryptJson(pairKey, "daylist-v2-pair", bundle)

    fun decryptPairBundle(pairKey: ByteArray, blob: String): JSONObject =
        decryptJson(pairKey, "daylist-v2-pair", blob)
}
