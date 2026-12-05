package com.kudo.android

import com.kudo.android.data.*
import org.junit.Assert.*
import org.junit.Test
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class SavedLoginStoreTest {
    private class Storage : LoginVaultStorage {
        var value: String? = null
        var fail = false
        override fun read() = value
        override fun write(value: String?) {
            if (fail) throw SavedLoginFailure("fixture write failure")
            this.value = value
        }
    }
    private class Keys : LoginVaultKey {
        var key: SecretKey? = null
        var creations = 0
        override fun get(create: Boolean): SecretKey? {
            if (key == null && create) { creations++; key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
            return key
        }
    }
    private val storage = Storage()
    private val keys = Keys()
    private val store = SavedLoginStore(storage, keys)
    private fun login(id: Int = 1, password: String = "fixture-password") = SavedLoginCredential(id, "fixture$id", "fixture$id@example.test", password)

    @Test fun encryptedAccountsRecoverAfterReopenWithoutLeakingFields() {
        assertTrue(store.accounts().isEmpty())
        assertEquals(0, keys.creations)
        store.save(login())
        val raw = storage.value!!
        for (secret in listOf("fixture1", "fixture1@example.test", "fixture-password")) assertFalse(raw.contains(secret))
        val reopened = SavedLoginStore(storage, keys)
        assertEquals(listOf(SavedLoginAccount(1, "fixture1")), reopened.accounts())
        assertEquals("fixture-password", reopened.read()!!.password)
        assertEquals(1, keys.creations)
        assertEquals("SavedLoginCredential(redacted)", reopened.read().toString())
    }

    @Test fun writesUseFreshRandomIvs() {
        store.save(login())
        val before = storage.value!!
        store.save(login())
        assertNotEquals(before, storage.value)
        assertNotEquals(before.split('.')[1], storage.value!!.split('.')[1])
    }

    @Test fun separateAccountsUpdateRemoveAndKeepLastSuccessfulAccountFirst() {
        store.save(login(1)); store.save(login(2)); store.save(login(1, "updated"))
        assertEquals(listOf(1, 2), store.accounts().map { it.id })
        assertEquals("updated", store.read(1)!!.password)
        assertEquals("fixture-password", store.read(2)!!.password)
        store.remove(1)
        assertEquals(2, store.read()!!.accountId)
        store.remove(2)
        assertNull(storage.value)
        assertNull(store.read())
    }

    @Test fun missingKeyNeverGeneratesReplacementOrOverwritesCiphertext() {
        store.save(login())
        val before = storage.value
        keys.key = null
        assertTrue(assertThrows(SavedLoginFailure::class.java) { store.read() }.unreadable)
        assertThrows(SavedLoginFailure::class.java) { store.save(login(2)) }
        assertEquals(1, keys.creations)
        assertEquals(before, storage.value)
        store.clear()
        store.save(login(2))
        assertEquals(2, keys.creations)
    }

    @Test fun tamperingAndDifferentKeysFailClosed() {
        store.save(login())
        val original = storage.value!!
        val parts = original.split('.').toMutableList()
        val bytes = java.util.Base64.getDecoder().decode(parts[2])
        bytes[0] = (bytes[0].toInt() xor 1).toByte()
        parts[2] = java.util.Base64.getEncoder().encodeToString(bytes)
        storage.value = parts.joinToString(".")
        assertThrows(SavedLoginFailure::class.java) { store.read() }
        storage.value = original
        val differentKeys = Keys().apply { get(true) }
        assertThrows(SavedLoginFailure::class.java) { SavedLoginStore(storage, differentKeys).read() }
        for (raw in listOf("plain-text-password", "2.x.y", "1.AA==.AA==")) {
            storage.value = raw
            assertThrows(SavedLoginFailure::class.java) { store.read() }
        }
    }

    @Test fun failedWriteAndInvalidEntriesKeepPreviousAccount() {
        store.save(login())
        val before = storage.value
        storage.fail = true
        assertThrows(SavedLoginFailure::class.java) { store.save(login(2)) }
        assertEquals(before, storage.value)
        assertEquals(1, store.read()!!.accountId)
        assertThrows(IllegalArgumentException::class.java) { store.save(SavedLoginCredential(0, "u", "u", "p")) }
        assertThrows(IllegalArgumentException::class.java) { store.save(SavedLoginCredential(1, "u", "u", "")) }
        assertEquals(before, storage.value)
    }
}
