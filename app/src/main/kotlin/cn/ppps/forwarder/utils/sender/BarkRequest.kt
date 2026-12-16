package cn.ppps.forwarder.utils.sender

import cn.ppps.forwarder.entity.setting.BarkSetting
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.ByteString
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object BarkRequest {
    // Keep platform certificate and hostname checks. The URL contains a bearer credential.
    val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val random = SecureRandom()
    private const val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    // Bark treats the IV as literal UTF-8 bytes, not a base64-encoded byte array.
    private fun freshIv(size: Int) = String(CharArray(size) { alphabet[random.nextInt(alphabet.length)] })

    fun create(setting: BarkSetting, payload: String): Request {
        val url = requireNotNull(HttpUrl.parse(setting.server))
        require(url.isHttps) { "Bark requires HTTPS" }
        val request = Request.Builder().url(url.newBuilder().username("").password("").build())
        if (url.username().isNotEmpty()) {
            request.header("Authorization", Credentials.basic(url.username(), url.password()))
        }
        return request.post(body(setting, payload)).build()
    }

    private fun body(setting: BarkSetting, payload: String): RequestBody {
        if (setting.transformation == "none") {
            return RequestBody.create(MediaType.parse("application/json; charset=utf-8"), payload)
        }
        val bits = when (setting.transformation.substringBefore('/')) {
            "AES128" -> 128
            "AES192" -> 192
            "AES256" -> 256
            else -> throw IllegalArgumentException("Unsupported Bark cipher")
        }
        val key = setting.key.toByteArray(Charsets.UTF_8)
        require(key.size * 8 == bits && setting.key.isNotBlank()) { "Invalid Bark key length" }
        val aes = SecretKeySpec(key, "AES")
        val form = FormBody.Builder()
        val mode = setting.transformation.substringAfter('/')
        val cipher = when (mode) {
            "GCM/NoPadding" -> {
                // Never reuse a nonce, including when loading an older saved configuration.
                val iv = freshIv(12)
                form.add("iv", iv)
                Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.ENCRYPT_MODE, aes, GCMParameterSpec(128, iv.toByteArray()))
                }
            }
            "CBC/PKCS7Padding" -> {
                // Preserve legacy CBC senders with an out-of-band IV.
                val iv = setting.iv.ifBlank { freshIv(16).also { form.add("iv", it) } }
                Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                    init(Cipher.ENCRYPT_MODE, aes, IvParameterSpec(iv.toByteArray()))
                }
            }
            "ECB/PKCS7Padding" -> Cipher.getInstance("AES/ECB/PKCS5Padding").apply {
                init(Cipher.ENCRYPT_MODE, aes)
            }
            else -> throw IllegalArgumentException("Unsupported Bark mode")
        }
        val encrypted = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        return form.add("ciphertext", ByteString.of(encrypted, 0, encrypted.size).base64()).build()
    }
}
