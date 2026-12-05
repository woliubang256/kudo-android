package com.kudo.android.ui.account

import com.kudo.android.data.SavedLoginCredential
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

internal fun loginCredentialOrigin(value: String): Boolean = value.toHttpUrlOrNull()?.let {
    it.isHttps && it.host == "linux.do" && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
        !it.pathSegments.firstOrNull().orEmpty().equals("apps", true)
} == true

internal class AuthenticatedLogin private constructor(
    private val id: Int, private val username: String, private val login: String, private val password: String,
) {
    fun forAccount(accountId: Int, accountUsername: String): SavedLoginCredential? =
        if (id == accountId && username.equals(accountUsername, true)) SavedLoginCredential(id, accountUsername, login, password) else null
    override fun toString() = "AuthenticatedLogin(redacted)"

    companion object {
        fun parse(data: JSONObject): AuthenticatedLogin? {
            val id = data.opt("accountId") as? Number ?: return null
            if (id.toDouble() != id.toInt().toDouble() || id.toInt() <= 0) return null
            val username = data.opt("username") as? String ?: return null
            val login = (data.opt("login") as? String)?.trim() ?: return null
            val password = data.opt("password") as? String ?: return null
            if (username.isBlank() || username.length > 80 || login.isBlank() || login.length > 320 || password.length !in 1..4096) return null
            if ('@' !in login && !login.equals(username, true)) return null
            return AuthenticatedLogin(id.toInt(), username, login, password)
        }
    }
}
