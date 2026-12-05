package com.kudo.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class SavedLoginCredential(val accountId: Int, val username: String, val login: String, val password: String) {
    override fun toString() = "SavedLoginCredential(redacted)"
}

internal data class SavedLoginAccount(val id: Int, val username: String)
internal class SavedLoginFailure(message: String, val unreadable: Boolean = false) : Exception(message)

internal interface LoginVaultStorage {
    fun read(): String?
    fun write(value: String?)
}

internal fun interface LoginVaultKey { fun get(create: Boolean): SecretKey? }

/** All account fields stay inside one authenticated ciphertext; no plaintext fallback or backup. */
internal class SavedLoginStore internal constructor(private val storage: LoginVaultStorage, private val keys: LoginVaultKey) {
    constructor(context: Context, name: String = "kudo_saved_logins", alias: String = "kudo.saved-logins.v1") : this(
        object : LoginVaultStorage {
            private val preferences = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
            override fun read() = preferences.getString("vault", null)
            override fun write(value: String?) {
                val edit = preferences.edit()
                if (value == null) edit.remove("vault") else edit.putString("vault", value)
                if (!edit.commit()) throw SavedLoginFailure("账号密码保存失败，请重试")
            }
        }, AndroidLoginVaultKey(alias),
    )

    @Synchronized fun accounts(): List<SavedLoginAccount> = load().map { SavedLoginAccount(it.accountId, it.username) }
    @Synchronized fun read(id: Int? = null): SavedLoginCredential? = load().firstOrNull { id == null || it.accountId == id }

    @Synchronized fun save(value: SavedLoginCredential) {
        validate(value)
        val entries = listOf(value) + load().filterNot { it.accountId == value.accountId }
        if (entries.size > 32) throw SavedLoginFailure("已保存账号过多，请先删除部分账号")
        write(entries)
    }

    @Synchronized fun remove(id: Int) { write(load().filterNot { it.accountId == id }) }
    @Synchronized fun clear() { storage.write(null) }

    private fun validate(value: SavedLoginCredential) {
        require(value.accountId > 0 && value.username.isNotBlank() && value.username.length <= 80)
        require(value.login.isNotBlank() && value.login.length <= 320 && value.password.length in 1..4096)
    }

    private fun load(): List<SavedLoginCredential> = try {
        val encoded = storage.read()
        if (encoded == null) emptyList() else {
            require(encoded.length <= 1_048_576)
            val parts = encoded.split('.')
            require(parts.size == 3 && parts[0] == "1")
            val iv = Base64.getDecoder().decode(parts[1])
            val encrypted = Base64.getDecoder().decode(parts[2])
            require(iv.size == 12 && encrypted.size >= 16)
            val key = keys.get(false) ?: throw SavedLoginFailure("已保存账号无法解密，请删除后重新保存", unreadable = true)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            cipher.updateAAD(AAD)
            val plain = cipher.doFinal(encrypted)
            try {
                val root = JSONObject(String(plain, Charsets.UTF_8))
                require(root.getInt("version") == 1)
                val list = root.getJSONArray("accounts")
                require(list.length() in 1..32)
                val entries = (0 until list.length()).map { index ->
                    val entry = list.getJSONObject(index)
                    SavedLoginCredential(entry.getInt("id"), entry.getString("username"), entry.getString("login"), entry.getString("password"))
                        .also(::validate)
                }
                require(entries.map { it.accountId }.distinct().size == entries.size)
                entries
            } finally { plain.fill(0) }
        }
    } catch (known: SavedLoginFailure) { throw known }
    catch (_: Exception) { throw SavedLoginFailure("无法读取已保存账号，请删除后重新保存", unreadable = true) }

    private fun write(entries: List<SavedLoginCredential>) {
        if (entries.isEmpty()) { storage.write(null); return }
        try {
            val root = JSONObject().put("version", 1).put("accounts", JSONArray().apply {
                entries.forEach { put(JSONObject().put("id", it.accountId).put("username", it.username)
                    .put("login", it.login).put("password", it.password)) }
            })
            val plain = root.toString().toByteArray(Charsets.UTF_8)
            try {
                val key = keys.get(true) ?: throw SavedLoginFailure("无法创建密码加密密钥")
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key)
                cipher.updateAAD(AAD)
                val encrypted = cipher.doFinal(plain)
                val encoder = Base64.getEncoder()
                storage.write("1.${encoder.encodeToString(cipher.iv)}.${encoder.encodeToString(encrypted)}")
            } finally { plain.fill(0) }
        } catch (known: SavedLoginFailure) { throw known }
        catch (_: Exception) { throw SavedLoginFailure("账号密码保存失败，请重试") }
    }

    private companion object { val AAD = "com.kudo.android.saved-logins.v1".toByteArray(Charsets.UTF_8) }
}

internal class AndroidLoginVaultKey(private val alias: String) : LoginVaultKey {
    @Synchronized override fun get(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
}
