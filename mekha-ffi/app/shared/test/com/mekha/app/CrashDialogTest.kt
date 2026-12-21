package com.mekha.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.SecretStore
import com.mekha.ffi.pendingCrashReport
import com.mekha.ffi.readTextFile
import com.mekha.ffi.writeTextFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class CrashDialogTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private val report = "Mekha 2.1.0\nDevice: test\n\nkotlin.IllegalStateException: boom"
    private val opened = mutableListOf<String>()
    private val files = FakeFiles()

    private fun ComposeUiTest.launchAfterCrash(button: String) {
        val dir = "${platformDataDir()}/crashdialog-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        writeTextFile("$dir/crash/last.txt", report)
        val uri = object : UriHandler { override fun openUri(uri: String) { opened += uri } }
        setContent { CompositionLocalProvider(LocalUriHandler provides uri) { App(MemorySecrets(), files) } }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("crash-dialog").assertExists() }.isSuccess }
        onNodeWithTag(button).performClick()
        waitForIdle()
        onNodeWithTag("crash-dialog").assertDoesNotExist()
        assertNull(pendingCrashReport(dir), "the report is gone once the shop answers")
    }

    @Test
    fun theIssueButtonOpensGitHubWithTheReport() = runComposeUiTest {
        launchAfterCrash("crash-issue")
        assertEquals(1, opened.size)
        assertTrue(opened[0].startsWith("https://github.com/RightTechLab/mekha/issues/new?title=Mekha%202.1.0%20crashed"), opened[0])
        assertTrue(opened[0].contains("IllegalStateException%3A%20boom"), opened[0])
    }

    @Test
    fun theShareButtonSharesTheWholeReportAsAFile() = runComposeUiTest {
        launchAfterCrash("crash-share")
        assertEquals(1, files.shared.size)
        assertTrue(files.shared[0].endsWith("mekha-crash-report.txt"), files.shared[0])
        assertEquals(report, readTextFile(files.shared[0]))
    }

    @Test
    fun skippingSendsNothing() = runComposeUiTest {
        launchAfterCrash("crash-skip")
        assertTrue(opened.isEmpty() && files.shared.isEmpty())
    }
}
