package com.kudo.android

import com.kudo.android.ui.account.AuthenticatedLogin
import com.kudo.android.ui.account.loginCredentialOrigin
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LoginCredentialPolicyTest {
    @Test fun onlyTheExactHttpsForumOriginMayReceiveCredentials() {
        for (value in listOf("https://linux.do/login", "https://linux.do/", "https://linux.do/latest")) assertTrue(loginCredentialOrigin(value))
        for (value in listOf("http://linux.do/login", "https://connect.linux.do/login", "https://linux.do:444/login", "https://linux.do.evil.test/login", "https://u:p@linux.do/login", "https://linux.do/apps", "https://linux.do/apps/id", "about:blank", "javascript:alert(1)")) assertFalse(value, loginCredentialOrigin(value))
    }

    @Test fun authenticatedCredentialsMustMatchTheConfirmedNativeAccount() {
        val event = JSONObject("""{"accountId":7,"username":"fixture","login":"fixture@example.test","password":"fixture-secret"}""")
        val approved = AuthenticatedLogin.parse(event)!!
        assertNull(approved.forAccount(8, "fixture"))
        assertNull(approved.forAccount(7, "other"))
        assertEquals("fixture-secret", approved.forAccount(7, "Fixture")!!.password)
        assertEquals("AuthenticatedLogin(redacted)", approved.toString())
    }

    @Test fun malformedIdentityAndMismatchedUsernamesCannotBecomeSavedCredentials() {
        for (id in listOf<Any>(0, -1, 1.5, "7", JSONObject.NULL)) {
            assertNull(AuthenticatedLogin.parse(JSONObject().put("accountId", id).put("username", "u").put("login", "u").put("password", "p")))
        }
        val input = JSONObject().put("accountId", 7).put("username", "u").put("login", "other").put("password", "p")
        assertNull(AuthenticatedLogin.parse(input))
        input.put("login", "U")
        assertNotNull(AuthenticatedLogin.parse(input))
        input.put("password", "")
        assertNull(AuthenticatedLogin.parse(input))
    }
}
