package com.mekha.app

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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.app.ui.Field
import com.mekha.app.ui.theme.MekhaTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** 7.7 B1: on a real iPhone, letters typed into the phone menu form landed to the left. */
@OptIn(ExperimentalTestApi::class)
class FieldTest {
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
}
