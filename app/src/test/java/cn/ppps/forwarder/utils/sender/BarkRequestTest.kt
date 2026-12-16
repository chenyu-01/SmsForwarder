package cn.ppps.forwarder.utils.sender

import cn.ppps.forwarder.entity.setting.BarkSetting
import okhttp3.FormBody
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class BarkRequestTest {
    private val payload = "{\"body\":\"示例 + &=\"}"
    private val setting = BarkSetting(
        server = "https://example.invalid/bark/device", key = "a".repeat(32),
        transformation = "AES256/GCM/NoPadding"
    )

    private fun fields(s: BarkSetting): Map<String, String> {
        val form = BarkRequest.create(s, payload).body() as FormBody
        return (0 until form.size()).associate { form.name(it) to form.value(it) }
    }

    @Test fun gcmUsesFreshNonceAndAuthenticatesThePayload() {
        val saved = setting.copy(iv = "0".repeat(12))
        val params = fields(saved)
        assertEquals(setOf("iv", "ciphertext"), params.keys)
        val iv = params.getValue("iv")
        assertEquals(12, iv.toByteArray().size)
        assertNotEquals(saved.iv, iv)
        assertNotEquals(iv, fields(saved)["iv"])
        val bytes = ByteString.decodeBase64(params.getValue("ciphertext"))!!.toByteArray()
        fun decrypt() = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(saved.key.toByteArray(), "AES"), GCMParameterSpec(128, iv.toByteArray()))
            doFinal(bytes)
        }
        assertArrayEquals(payload.toByteArray(), decrypt())
        bytes[0] = (bytes[0].toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java) { decrypt() }
    }

    @Test fun repeatedCbcSendsDoNotMutateSettings() {
        val saved = setting.copy(transformation = "AES256/CBC/PKCS7Padding")
        val params = fields(saved)
        val iv = params.getValue("iv")
        assertEquals(16, iv.toByteArray().size)
        assertNotEquals(iv, fields(saved)["iv"])
        assertEquals("", saved.iv)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(saved.key.toByteArray(), "AES"), IvParameterSpec(iv.toByteArray()))
        assertArrayEquals(payload.toByteArray(), cipher.doFinal(ByteString.decodeBase64(params.getValue("ciphertext"))!!.toByteArray()))
        assertFalse(fields(saved.copy(iv = "b".repeat(16))).containsKey("iv"))
    }

    @Test fun invalidSettingsNeverFallBackToPlaintext() {
        listOf(setting.copy(key = ""), setting.copy(key = "字".repeat(32)),
            setting.copy(transformation = "AES256/unknown"), setting.copy(server = "http://example.invalid"))
            .forEach { assertThrows(IllegalArgumentException::class.java) { BarkRequest.create(it, payload) } }
    }

    @Test fun credentialsStayOutOfTheUrlAndRedirectsAreDisabled() {
        val request = BarkRequest.create(setting.copy(server = "https://test:demo@example.invalid/bark/device"), payload)
        assertEquals(setting.server, request.url().toString())
        assertTrue(request.header("Authorization")!!.startsWith("Basic "))
        assertFalse(BarkRequest.client.followRedirects())
        assertFalse(BarkRequest.client.followSslRedirects())
    }
}
