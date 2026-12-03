package com.mekha.ffi

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class ShopTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private fun open(secrets: SecretStore = MemorySecrets()) = Shop.open("${tempDir()}/shop-${Random.nextLong()}.db", secrets)

    @Test
    fun aNewShopHasTheOldDefaults() {
        val s = open().settings()
        assertEquals(ShopSettings("Mekha", null, 700u, true, 0u, false, 0u, null, null), s)
    }

    @Test
    fun pinsAreSetAndChecked() {
        val secrets = MemorySecrets()
        val shop = open(secrets)
        assertEquals(PinSetup(owner = false, cashier = false), shop.pinSetup())
        shop.setPin(Role.OWNER, "123456")
        assertTrue(secrets.map.getValue("pin.owner").startsWith("\$argon2id\$"))
        assertTrue(shop.unlock(Role.OWNER, "123456"))
        assertFalse(shop.unlock(Role.OWNER, "654321"))
        assertFalse(shop.unlock(Role.CASHIER, "123456"), "no cashier PIN yet")
        assertFailsWith<MekhaException.Invalid> { shop.setPin(Role.CASHIER, "12345") }
    }

    @Test
    fun anOldAppPinIsUpgradedOnFirstUse() {
        val secrets = MemorySecrets()
        secrets.put("pin.owner", "1f4385995729ddbf3b261e2e0dca0ccedfa622afba41358995ea994a57af0ee2")
        val shop = open(secrets)
        assertTrue(shop.unlock(Role.OWNER, "123456"))
        assertTrue(secrets.map.getValue("pin.owner").startsWith("\$argon2id\$"))
        assertTrue(shop.unlock(Role.OWNER, "123456"))
    }
}

expect fun tempDir(): String
