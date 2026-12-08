package com.mekha.app

import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OldAppAndroidTest {
    private val rng = SecureRandom()

    private fun newAesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256, rng) }.generateKey()

    private fun newRsaKeyPair() = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, rng) }.generateKeyPair()

    private fun encryptAesJson(
        plaintext: String,
        key: SecretKey,
        usesKeystoreSuffix: Boolean? = true,
        keystoreAlias: String? = "key_v1",
        requireAuthentication: Boolean? = false,
        tlen: Int = 128,
        ivOverride: ByteArray? = null,
        escapeSlashes: Boolean = false,
    ): String {
        val iv = ivOverride ?: ByteArray(12).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(tlen, iv))
        }
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return buildJson(
            "ct" to b64(ct, escapeSlashes),
            "iv" to b64(iv, escapeSlashes),
            "tlen" to tlen,
            "scheme" to "aes",
            "usesKeystoreSuffix" to usesKeystoreSuffix,
            "keystoreAlias" to keystoreAlias,
            "requireAuthentication" to requireAuthentication,
        )
    }

    private fun encryptHybridJson(
        plaintext: String,
        publicKey: PublicKey,
        usesKeystoreSuffix: Boolean? = true,
        keystoreAlias: String? = "key_v1",
        requireAuthentication: Boolean? = false,
        escapeSlashes: Boolean = false,
    ): String {
        val aesKey = newAesKey()
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val aes = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(128, iv))
        }
        val ct = aes.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply {
            init(Cipher.ENCRYPT_MODE, publicKey)
        }
        val esk = rsa.doFinal(aesKey.encoded)
        return buildJson(
            "ct" to b64(ct, escapeSlashes),
            "iv" to b64(iv, escapeSlashes),
            "tlen" to 128,
            "esk" to b64(esk, escapeSlashes),
            "scheme" to "hybrid",
            "usesKeystoreSuffix" to usesKeystoreSuffix,
            "keystoreAlias" to keystoreAlias,
            "requireAuthentication" to requireAuthentication,
        )
    }

    private fun b64(bytes: ByteArray, escapeSlashes: Boolean): String {
        val encoded = Base64.getEncoder().encodeToString(bytes)
        return if (escapeSlashes) encoded.replace("/", "\\/") else encoded
    }

    private fun buildJson(vararg entries: Pair<String, Any?>): String =
        entries.mapNotNull { (k, v) ->
            when (v) {
                null -> null
                is String -> "\"$k\":\"$v\""
                is Boolean, is Number -> "\"$k\":$v"
                else -> error("unsupported $v")
            }
        }.joinToString(",", "{", "}")

    @Test
    fun aesDecryptsWithKeystoreSuffix() {
        val key = newAesKey()
        val plaintext = "461736f0ab383f3e25c7f77421500a7c689ac9f4b8f9dc9829c887cd260ca336"
        val json = encryptAesJson(plaintext, key, usesKeystoreSuffix = true)
        val requested = mutableListOf<String>()

        val result = ExpoSecureStore.decrypt(
            rawJson = json,
            secretKey = { alias ->
                requested += alias
                if (alias == "AES/GCM/NoPadding:key_v1:keystoreUnauthenticated") key else null
            },
            privateKey = { error("unexpected privateKey lookup: $it") },
        )

        assertEquals(plaintext, result)
        assertEquals(listOf("AES/GCM/NoPadding:key_v1:keystoreUnauthenticated"), requested)
    }

    @Test
    fun aesDecryptsLegacyWithoutKeystoreSuffix() {
        val key = newAesKey()
        val plaintext = "0812345678"
        val jsonFalse = encryptAesJson(plaintext, key, usesKeystoreSuffix = false, keystoreAlias = "key_v1")
        val jsonOmitted = encryptAesJson(plaintext, key, usesKeystoreSuffix = null, keystoreAlias = null)

        for (json in listOf(jsonFalse, jsonOmitted)) {
            val requested = mutableListOf<String>()
            val result = ExpoSecureStore.decrypt(
                rawJson = json,
                secretKey = { alias ->
                    requested += alias
                    if (alias == "AES/GCM/NoPadding:key_v1") key else null
                },
                privateKey = { error("unexpected privateKey lookup: $it") },
            )
            assertEquals(plaintext, result)
            assertEquals(listOf("AES/GCM/NoPadding:key_v1"), requested)
        }
    }

    @Test
    fun aesHandlesEscapedForwardSlashesFromAndroidJsonObject() {
        val key = newAesKey()
        // 0xFB, 0xFF, 0xBF encodes to "+/+/" in Base64, guaranteeing '/' characters in iv.
        val ivWithSlashes = byteArrayOf(
            0xFB.toByte(), 0xFF.toByte(), 0xBF.toByte(),
            0xFB.toByte(), 0xFF.toByte(), 0xBF.toByte(),
            0xFB.toByte(), 0xFF.toByte(), 0xBF.toByte(),
            0xFB.toByte(), 0xFF.toByte(), 0xBF.toByte(),
        )
        val plaintext = "ร้านเมฆา@walletofsatoshi.com"
        val json = encryptAesJson(plaintext, key, ivOverride = ivWithSlashes, escapeSlashes = true)
        assertTrue("\\/" in json, "fixture should contain escaped slashes like Android JSONObject.toString()")

        val result = ExpoSecureStore.decrypt(
            rawJson = json,
            secretKey = { key },
            privateKey = { null },
        )
        assertEquals(plaintext, result)
    }

    @Test
    fun hybridDecryptsWithAndWithoutKeystoreSuffix() {
        val pair = newRsaKeyPair()
        val plaintext = "kritta@walletofsatoshi.com"

        val withSuffix = encryptHybridJson(plaintext, pair.public, usesKeystoreSuffix = true, escapeSlashes = true)
        val requestedWith = mutableListOf<String>()
        assertEquals(
            plaintext,
            ExpoSecureStore.decrypt(
                rawJson = withSuffix,
                secretKey = { error("unexpected secretKey lookup: $it") },
                privateKey = { alias ->
                    requestedWith += alias
                    if (alias == "RSA/None/PKCS1Padding:key_v1:keystoreUnauthenticated") pair.private else null
                },
            ),
        )
        assertEquals(listOf("RSA/None/PKCS1Padding:key_v1:keystoreUnauthenticated"), requestedWith)

        val withoutSuffix = encryptHybridJson(plaintext, pair.public, usesKeystoreSuffix = false, keystoreAlias = null)
        val requestedWithout = mutableListOf<String>()
        assertEquals(
            plaintext,
            ExpoSecureStore.decrypt(
                rawJson = withoutSuffix,
                secretKey = { error("unexpected secretKey lookup: $it") },
                privateKey = { alias ->
                    requestedWithout += alias
                    if (alias == "RSA/None/PKCS1Padding:key_v1") pair.private else null
                },
            ),
        )
        assertEquals(listOf("RSA/None/PKCS1Padding:key_v1"), requestedWithout)
    }

    @Test
    fun aesUsesCustomKeystoreAliasAndAccepts96BitTag() {
        val key = newAesKey()
        val plaintext = "pin-hash"
        val json = encryptAesJson(plaintext, key, usesKeystoreSuffix = true, keystoreAlias = "custom_svc", tlen = 96)
        val requested = mutableListOf<String>()

        val result = ExpoSecureStore.decrypt(
            rawJson = json,
            secretKey = { alias ->
                requested += alias
                if (alias == "AES/GCM/NoPadding:custom_svc:keystoreUnauthenticated") key else null
            },
            privateKey = { error("unexpected privateKey lookup: $it") },
        )

        assertEquals(plaintext, result)
        assertEquals(listOf("AES/GCM/NoPadding:custom_svc:keystoreUnauthenticated"), requested)
    }

    @Test
    fun requireAuthenticationSkipsKeyLookupAndReturnsNull() {
        val key = newAesKey()
        val pair = newRsaKeyPair()
        val aesJson = encryptAesJson("secret", key, requireAuthentication = true)
        val hybridJson = encryptHybridJson("secret", pair.public, requireAuthentication = true)
        var lookupCount = 0

        assertNull(
            ExpoSecureStore.decrypt(
                rawJson = aesJson,
                secretKey = { lookupCount++; key },
                privateKey = { lookupCount++; pair.private },
            ),
        )
        assertNull(
            ExpoSecureStore.decrypt(
                rawJson = hybridJson,
                secretKey = { lookupCount++; key },
                privateKey = { lookupCount++; pair.private },
            ),
        )
        assertEquals(0, lookupCount)
    }

    @Test
    fun invalidPayloadsAndCryptoFailuresReturnNullCleanly() {
        val key = newAesKey()
        val otherKey = newAesKey()

        // Invalid / corrupt JSON
        val badJsons = listOf(
            "",
            "not json",
            "[]",
            "{",
            """{"scheme":"aes"} trailing""",
            """{"scheme":"aes",}""",
            """{"scheme":"aes","ct":"abc\xdef"}""",
            """{"scheme":"aes","ct":"abc\u00+1"}""",
            """{"scheme":"unknown","ct":"AA==","iv":"AAAAAAAAAAAAAAAA","tlen":128}""",
            """{"scheme":"aes","ct":"AA==","iv":"AAAAAAAAAAAAAAAA"}""",
            """{"scheme":"hybrid","ct":"AA==","iv":"AAAAAAAAAAAAAAAA","tlen":128}""",
        )
        for (raw in badJsons) {
            assertNull(ExpoSecureStore.decrypt(raw, { key }, { null }), "expected null for: $raw")
        }

        // tlen < 96 rejected even if JSON is otherwise valid
        val tag96 = encryptAesJson("secret", key, tlen = 96)
        assertNull(ExpoSecureStore.decrypt(tag96.replace("\"tlen\":96", "\"tlen\":95"), { key }, { null }))
        assertNull(ExpoSecureStore.decrypt(tag96.replace("\"tlen\":96", "\"tlen\":64"), { key }, { null }))
        assertNull(ExpoSecureStore.decrypt(tag96.replace("\"tlen\":96", "\"tlen\":128.5"), { key }, { null }))

        // Missing key in Keystore
        val validJson = encryptAesJson("secret", key)
        assertNull(ExpoSecureStore.decrypt(validJson, { null }, { null }))

        // Wrong key
        assertNull(ExpoSecureStore.decrypt(validJson, { otherKey }, { null }))

        // Tampered ciphertext (flip a byte in ct)
        val parsed = parseJsonObject(validJson)!!
        val ctBytes = Base64.getMimeDecoder().decode(parsed["ct"] as String)
        ctBytes[0] = (ctBytes[0].toInt() xor 0xFF).toByte()
        val tampered = validJson.replace(parsed["ct"] as String, Base64.getEncoder().encodeToString(ctBytes))
        assertNull(ExpoSecureStore.decrypt(tampered, { key }, { null }))

        // Keystore lookup throwing an exception returns null cleanly
        assertNull(ExpoSecureStore.decrypt(validJson, { throw RuntimeException("keystore unavailable") }, { null }))
    }

    @Test
    fun keyLookupPrefersKeyV1PrefixAndFallsBackToLegacyKey() {
        val key = newAesKey()
        val prefixed = encryptAesJson("new-value", key, usesKeystoreSuffix = true)
        val legacy = encryptAesJson("legacy-value", key, usesKeystoreSuffix = false)

        val bothPrefs = mapOf(
            "key_v1-${OldKeys.PROMPTPAY}" to prefixed,
            OldKeys.PROMPTPAY to legacy,
        )
        assertEquals(
            "new-value",
            ExpoSecureStore.get(OldKeys.PROMPTPAY, bothPrefs::get, { key }, { null }),
        )

        val legacyOnlyPrefs = mapOf(OldKeys.PROMPTPAY to legacy)
        assertEquals(
            "legacy-value",
            ExpoSecureStore.get(OldKeys.PROMPTPAY, legacyOnlyPrefs::get, { key }, { null }),
        )

        assertNull(ExpoSecureStore.get(OldKeys.PROMPTPAY, { null }, { key }, { null }))
    }

    @Test
    fun getReturnsNullWhenContextIsUnset() {
        val previous = ExpoSecureStore.context
        try {
            ExpoSecureStore.context = null
            assertNull(ExpoSecureStore.get(OldKeys.OWNER_PIN))
        } finally {
            ExpoSecureStore.context = previous
        }
    }
}
