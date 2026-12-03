package com.mekha.ffi

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpikeTest {
    private class MemoryStore : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
    }

    @Test
    fun syncCallCrosses() = assertEquals(400L, addSatang(150, 250))

    @Test
    fun foreignCallbackRoundtrips() {
        val store = MemoryStore()
        assertEquals("mekha", secretRoundtrip(store, "k", "mekha"))
        assertEquals(mapOf("k" to "mekha"), store.map)
    }

    @Test
    fun sqliteFilePersists() {
        val path = "${tempDir()}/spike-${kotlin.random.Random.nextLong()}.db"
        assertEquals(1L, dbAppendAndCount(path, "a"))
        assertEquals(2L, dbAppendAndCount(path, "b"))
    }

    @Test
    fun asyncHttpReturnsRate() = runTest {
        val rate = fetchBtcThb()
        assertTrue(rate > 100_000.0, "BTC/THB rate looks wrong: $rate")
    }
}

expect fun tempDir(): String
