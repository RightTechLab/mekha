package com.mekha.app

import android.content.Context
import com.mekha.ffi.OldApp
import java.io.File
import java.security.KeyStore
import java.security.NoSuchAlgorithmException
import java.security.PrivateKey
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.NoSuchPaddingException
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** expo-sqlite keeps its file in `<filesDir>/SQLite`, and expo-secure-store keeps its values in SharedPreferences `"SecureStore"`. */
actual fun findOldApp(): OldApp {
    val db = File(AppDirs.data, "SQLite/mekha.db").takeIf { it.isFile }?.absolutePath
    return OldApp(
        db,
        ExpoSecureStore.get(OldKeys.OWNER_PIN),
        ExpoSecureStore.get(OldKeys.CASHIER_PIN),
        ExpoSecureStore.get(OldKeys.PROMPTPAY),
        ExpoSecureStore.get(OldKeys.LIGHTNING),
    )
}

/**
 * Reads what expo-secure-store 15 wrote on Android: a JSON payload in SharedPreferences `"SecureStore"`
 * under `"key_v1-$key"` (or legacy `"$key"`), encrypted with an AndroidKeyStore key (`"aes"` AES-GCM or
 * legacy `"hybrid"` RSA-wrapped AES-GCM). Items saved with `requireAuthentication` are skipped.
 */
object ExpoSecureStore {
    @Volatile
    var context: Context? = null

    private const val PREFS_NAME = "SecureStore"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val DEFAULT_ALIAS = "key_v1"
    private const val UNAUTHENTICATED_SUFFIX = "keystoreUnauthenticated"
    private const val SCHEME_AES = "aes"
    private const val SCHEME_HYBRID = "hybrid"
    private const val AES_CIPHER = "AES/GCM/NoPadding"
    private const val RSA_CIPHER = "RSA/None/PKCS1Padding"
    private const val RSA_CIPHER_JVM_FALLBACK = "RSA/ECB/PKCS1Padding"
    private const val MIN_GCM_TAG_BITS = 96

    fun get(key: String): String? {
        val ctx = context ?: return null
        return runCatching {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val ks by lazy { KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) } }
            get(
                key = key,
                readPref = { prefs.getString(it, null) },
                secretKey = { alias ->
                    if (ks.containsAlias(alias)) (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey else null
                },
                privateKey = { alias ->
                    if (ks.containsAlias(alias)) (ks.getEntry(alias, null) as? KeyStore.PrivateKeyEntry)?.privateKey else null
                },
            )
        }.getOrNull()
    }

    internal fun get(
        key: String,
        readPref: (String) -> String?,
        secretKey: (alias: String) -> SecretKey?,
        privateKey: (alias: String) -> PrivateKey?,
    ): String? {
        val raw = readPref("$DEFAULT_ALIAS-$key") ?: readPref(key) ?: return null
        return decrypt(raw, secretKey, privateKey)
    }

    internal fun decrypt(
        rawJson: String,
        secretKey: (alias: String) -> SecretKey?,
        privateKey: (alias: String) -> PrivateKey?,
    ): String? = runCatching {
        val json = parseJsonObject(rawJson) ?: return null
        if (json["requireAuthentication"] == true) return null
        val scheme = (json["scheme"] as? String)?.takeIf { it.isNotEmpty() } ?: return null
        val usesSuffix = (json["usesKeystoreSuffix"] as? Boolean) ?: false
        val baseAlias = (json["keystoreAlias"] as? String)?.takeIf { it.isNotEmpty() } ?: DEFAULT_ALIAS
        fun alias(cipher: String): String =
            if (usesSuffix) "$cipher:$baseAlias:$UNAUTHENTICATED_SUFFIX" else "$cipher:$baseAlias"

        val ct = json["ct"] as? String ?: return null
        val iv = json["iv"] as? String ?: return null
        val tlen = (json["tlen"] as? Long)?.takeIf { it in MIN_GCM_TAG_BITS..Int.MAX_VALUE }?.toInt() ?: return null

        val decoder = Base64.getMimeDecoder()
        val aesKey = when (scheme) {
            SCHEME_AES -> secretKey(alias(AES_CIPHER)) ?: return null
            SCHEME_HYBRID -> {
                val esk = json["esk"] as? String ?: return null
                val priv = privateKey(alias(RSA_CIPHER)) ?: return null
                val rsa = rsaCipher().apply { init(Cipher.DECRYPT_MODE, priv) }
                SecretKeySpec(rsa.doFinal(decoder.decode(esk)), "AES")
            }
            else -> return null
        }

        val cipher = Cipher.getInstance(AES_CIPHER).apply {
            init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(tlen, decoder.decode(iv)))
        }
        String(cipher.doFinal(decoder.decode(ct)), Charsets.UTF_8)
    }.getOrNull()

    private fun rsaCipher(): Cipher = try {
        Cipher.getInstance(RSA_CIPHER)
    } catch (_: NoSuchAlgorithmException) {
        Cipher.getInstance(RSA_CIPHER_JVM_FALLBACK)
    } catch (_: NoSuchPaddingException) {
        Cipher.getInstance(RSA_CIPHER_JVM_FALLBACK)
    }
}

internal fun parseJsonObject(text: String): Map<String, Any?>? = JsonParser(text).parseRootObject()

private class JsonParser(private val s: String) {
    private var i = 0

    fun parseRootObject(): Map<String, Any?>? {
        skipWs()
        val obj = parseObject(0) ?: return null
        skipWs()
        return if (i == s.length) obj else null
    }

    private fun parseObject(depth: Int): Map<String, Any?>? {
        if (depth > 32 || !consume('{')) return null
        skipWs()
        val out = LinkedHashMap<String, Any?>()
        if (consume('}')) return out
        while (true) {
            skipWs()
            val key = parseString() ?: return null
            skipWs()
            if (!consume(':')) return null
            skipWs()
            val value = parseValue(depth + 1)
            if (value === INVALID) return null
            out[key] = value
            skipWs()
            when {
                consume(',') -> continue
                consume('}') -> return out
                else -> return null
            }
        }
    }

    private fun parseArray(depth: Int): List<Any?>? {
        if (depth > 32 || !consume('[')) return null
        skipWs()
        val out = ArrayList<Any?>()
        if (consume(']')) return out
        while (true) {
            skipWs()
            val value = parseValue(depth + 1)
            if (value === INVALID) return null
            out.add(value)
            skipWs()
            when {
                consume(',') -> continue
                consume(']') -> return out
                else -> return null
            }
        }
    }

    private fun parseValue(depth: Int): Any? {
        if (i >= s.length) return INVALID
        return when (s[i]) {
            '"' -> parseString() ?: INVALID
            '{' -> parseObject(depth) ?: INVALID
            '[' -> parseArray(depth) ?: INVALID
            't' -> if (consumeLiteral("true")) true else INVALID
            'f' -> if (consumeLiteral("false")) false else INVALID
            'n' -> if (consumeLiteral("null")) null else INVALID
            '-', in '0'..'9' -> parseNumber() ?: INVALID
            else -> INVALID
        }
    }

    private fun parseString(): String? {
        if (!consume('"')) return null
        val sb = StringBuilder()
        while (i < s.length) {
            val c = s[i++]
            when {
                c == '"' -> return sb.toString()
                c == '\\' -> {
                    if (i >= s.length) return null
                    when (s[i++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 > s.length) return null
                            var code = 0
                            repeat(4) {
                                val h = s[i++]
                                val d = when (h) {
                                    in '0'..'9' -> h - '0'
                                    in 'a'..'f' -> h - 'a' + 10
                                    in 'A'..'F' -> h - 'A' + 10
                                    else -> return null
                                }
                                code = (code shl 4) or d
                            }
                            sb.append(code.toChar())
                        }
                        else -> return null
                    }
                }
                c < ' ' -> return null
                else -> sb.append(c)
            }
        }
        return null
    }

    private fun parseNumber(): Number? {
        val start = i
        if (i < s.length && s[i] == '-') i++
        if (i >= s.length) return null
        if (s[i] == '0') {
            i++
        } else if (s[i] in '1'..'9') {
            while (i < s.length && s[i] in '0'..'9') i++
        } else {
            return null
        }
        var isFloat = false
        if (i < s.length && s[i] == '.') {
            isFloat = true
            i++
            if (i >= s.length || s[i] !in '0'..'9') return null
            while (i < s.length && s[i] in '0'..'9') i++
        }
        if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
            isFloat = true
            i++
            if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
            if (i >= s.length || s[i] !in '0'..'9') return null
            while (i < s.length && s[i] in '0'..'9') i++
        }
        val token = s.substring(start, i)
        return if (isFloat) token.toDoubleOrNull() else token.toLongOrNull()
    }

    private fun skipWs() {
        while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\r' || s[i] == '\n')) i++
    }

    private fun consume(ch: Char): Boolean {
        if (i < s.length && s[i] == ch) {
            i++
            return true
        }
        return false
    }

    private fun consumeLiteral(lit: String): Boolean {
        if (s.regionMatches(i, lit, 0, lit.length)) {
            i += lit.length
            return true
        }
        return false
    }

    private companion object {
        val INVALID = Any()
    }
}
