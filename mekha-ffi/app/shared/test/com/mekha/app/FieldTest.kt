package com.mekha.app

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.app.ui.Field
import com.mekha.app.ui.theme.MekhaTheme
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** 7.7 B1: on a real iPhone, letters typed into the phone menu form landed to the left. */
@OptIn(ExperimentalTestApi::class)
class FieldTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private fun ComposeUiTest.type(keys: String): String {
        keys.forEach { onNodeWithTag("f").performTextInput(it.toString()); waitForIdle() }
        return onNodeWithTag("f").fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    }

    @Test
    fun keysLandInOrderWhenTheValueComesBackAFrameLate() = runComposeUiTest {
        var saved = ""
        setContent {
            MekhaTheme {
                var shown by remember { mutableStateOf("") }
                var pending by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(pending) { val p = pending ?: return@LaunchedEffect; withFrameNanos { }; shown = p; saved = p }
                Field("x", shown, Modifier, tag = "f") { pending = it }
            }
        }
        assertEquals("mocha", type("mocha"), "field text")
        assertEquals("mocha", saved, "caller's value")
    }

    @Test
    fun aPinFieldShowsOnlySixDigits() = runComposeUiTest {
        var saved = ""
        setContent {
            MekhaTheme {
                var pin by remember { mutableStateOf("") }
                Field("PIN", pin, Modifier, numeric = true, digits = 6, tag = "f") { pin = it; saved = it }
            }
        }
        assertEquals("123456", type("12a34567"), "field text")
        assertEquals("123456", saved, "caller's value")
    }

    @Test
    fun imeDoneDismissesFocus() = runComposeUiTest {
        setContent {
            MekhaTheme {
                Column {
                    var value by remember { mutableStateOf("") }
                    Field("ชื่อ", value, Modifier, tag = "f") { value = it }
                }
            }
        }
        onNodeWithTag("f").performClick()
        onNodeWithTag("f").assertIsFocused()
        onNodeWithTag("f").performImeAction()
        onNodeWithTag("f").assertIsNotFocused()
    }

    @Test
    fun tappingOutsideAFieldDismissesKeyboardOnPhoneSheetAndOptionDialog() = runPhoneUiTest {
        val dir = "${platformDataDir()}/field-dismiss-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveMenu(MenuItem("latte", "ลาเต้เย็น", 7000, "กาแฟ", null, true, 0), emptyList())

        setContent { App(secrets, FakeFiles()) }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitForIdle()

        // Main screen (POS keypad note field): tapping outside clears focus.
        onNodeWithText("กรอกยอด").performClick()
        onNodeWithTag("keypad-note").performClick()
        onNodeWithTag("keypad-note").assertIsFocused()
        onNodeWithText("ยอดที่กรอก").performClick()
        onNodeWithTag("keypad-note").assertIsNotFocused()

        // Phone Sheet (Menu form): tapping outside clears focus, tapping another field moves focus.
        onAllNodesWithText("เมนู")[0].performClick()
        waitForIdle()
        onNodeWithText("ลาเต้เย็น").performClick()
        waitForIdle()
        onNodeWithTag("menu-name").performClick()
        onNodeWithTag("menu-name").assertIsFocused()
        onNodeWithTag("menu-price").performClick()
        onNodeWithTag("menu-price").assertIsFocused()
        onNodeWithTag("menu-name").assertIsNotFocused()
        onNodeWithText("หมวด").performClick()
        onNodeWithTag("menu-price").assertIsNotFocused()

        // Nested Option GroupDialog: tapping heading or a pill clears focus while keeping pill toggle working.
        onNodeWithText("เพิ่มกลุ่มตัวเลือก").performClick()
        waitForIdle()
        onNodeWithTag("group-name").performClick()
        onNodeWithTag("group-name").assertIsFocused()
        onNodeWithText("กลุ่มตัวเลือกใหม่").performClick()
        onNodeWithTag("group-name").assertIsNotFocused()

        onNodeWithText("เพิ่มตัวเลือก").performClick()
        onNodeWithTag("choice-name-0").performClick()
        onNodeWithTag("choice-name-0").assertIsFocused()
        onNodeWithText("บังคับเลือก").performClick()
        onNodeWithTag("choice-name-0").assertIsNotFocused()
    }
}
