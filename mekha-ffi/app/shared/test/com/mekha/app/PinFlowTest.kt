package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.SecretStore
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PinFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun firstRunSetsTheOwnerPinThenLocksAndUnlocks() = runComposeUiTest {
        AppDirs.data = "${AppDirs.data}/pinflow-${Random.nextLong()}".also { makeDir(it) }
        val secrets = MemorySecrets()
        setContent { App(secrets, FakeFiles()) }
        fun type(pin: String) { pin.forEach { onNodeWithText(it.toString()).performClick() }; waitForIdle() }

        onNodeWithText("ตั้ง PIN เจ้าของร้าน").assertExists()
        type("123456")
        onNodeWithText("ใส่ PIN อีกครั้ง").assertExists()
        type("123450")
        onNodeWithText("PIN ไม่ตรงกัน เริ่มใหม่").assertExists()
        type("123456")
        type("123456")
        waitUntil(timeoutMillis = 5_000) { onAllText("ตะกร้า") }
        assertTrue(secrets.map.getValue("pin.owner").startsWith("\$argon2id\$"))

        onNodeWithTag("lock-app").performClick()
        onNodeWithText("ใส่ PIN เพื่อเริ่มขาย").assertExists()
        saveScreenshot(onRoot().captureToImage(), "p6-pin-locked.png")
        type("999999")
        onNodeWithText("ใส่ PIN เพื่อเริ่มขาย").assertExists()
        type("123456")
        waitUntil(timeoutMillis = 5_000) { onAllText("ตะกร้า") }
        saveScreenshot(onRoot().captureToImage(), "p6-shell-sell.png")
        onAllNodesWithText("ภาพรวม")[0].performClick()
        onAllNodesWithText("ภาพรวม").assertCountEquals(2)
        onNodeWithContentDescription("ลบ").assertDoesNotExist()
    }
}

@OptIn(ExperimentalTestApi::class)
private fun androidx.compose.ui.test.ComposeUiTest.onAllText(text: String): Boolean =
    runCatching { onNodeWithText(text).assertExists() }.isSuccess

expect fun makeDir(path: String)

/** An environment variable of the test run (on a simulator, passed as SIMCTL_CHILD_<name>). */
expect fun testEnv(name: String): String?

expect fun sleepMs(ms: Int)

/** Writes a PNG where scripts/ui-test.sh collects it (MEKHA_SHOTS), so layouts can be looked at. */
expect fun saveScreenshot(image: androidx.compose.ui.graphics.ImageBitmap, name: String)

/** Runs `block` in a phone-sized window where the platform allows it. */
@OptIn(ExperimentalTestApi::class)
expect fun runPhoneUiTest(block: suspend androidx.compose.ui.test.ComposeUiTest.() -> Unit)
