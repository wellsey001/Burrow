package com.wellsey.burrow.net

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A computer on your network that shares folders over SMB, such as an Unraid server. */
data class NetServer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    /** Blank for guest access (public shares). */
    val username: String = "",
    val password: String = "",
    val domain: String = "",
) {
    val label: String get() = name.ifBlank { host }
}

/** A folder on a server pinned to Home. [path] "" is the top of the share. */
data class NetPin(val serverId: String, val share: String, val path: String, val label: String) {
    val key: String get() = "$serverId/$share/$path"
}

/** Saved servers. Passwords are encrypted with a key that never leaves this phone. */
class ServerStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("network", Context.MODE_PRIVATE)

    fun load(): List<NetServer> = runCatching {
        val arr = JSONArray(prefs.getString("servers", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            NetServer(
                id = o.getString("id"),
                name = o.optString("name"),
                host = o.getString("host"),
                username = o.optString("username"),
                password = Secrets.decrypt(o.optString("password")),
                domain = o.optString("domain"),
            )
        }
    }.getOrDefault(emptyList())

    fun loadPins(): List<NetPin> = runCatching {
        val arr = JSONArray(prefs.getString("pins", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            NetPin(o.getString("server"), o.getString("share"), o.optString("path"), o.optString("label"))
        }
    }.getOrDefault(emptyList())

    fun savePins(pins: List<NetPin>) {
        val arr = JSONArray()
        pins.forEach { arr.put(JSONObject().put("server", it.serverId).put("share", it.share).put("path", it.path).put("label", it.label)) }
        prefs.edit().putString("pins", arr.toString()).apply()
    }

    fun save(servers: List<NetServer>) {
        val arr = JSONArray()
        servers.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("host", s.host)
                    .put("username", s.username)
                    .put("password", Secrets.encrypt(s.password))
                    .put("domain", s.domain)
            )
        }
        prefs.edit().putString("servers", arr.toString()).apply()
    }
}

private object Secrets {
    private const val ALIAS = "burrow-network"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(text: String): String {
        if (text.isEmpty()) return ""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(text.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    /** Returns "" if the text can't be decrypted (for example after restoring a backup on a new phone). */
    fun decrypt(text: String): String = if (text.isEmpty()) "" else runCatching {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }.getOrDefault("")
}
