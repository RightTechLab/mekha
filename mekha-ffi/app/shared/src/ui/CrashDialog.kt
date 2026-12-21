package com.mekha.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.mekha.app.LocalFiles
import com.mekha.ffi.crashIssueUrl

/** Offered once after a crash. Every button ends the offer; tapping outside asks again next launch. */
@Composable
fun CrashDialog(report: String, onClose: () -> Unit) {
    val uri = LocalUriHandler.current
    val files = LocalFiles.current
    AppDialog(onDismiss = {}) {
        Column(
            Modifier.dialog(420.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp).testTag("crash-dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("แอปปิดไปเมื่อครั้งก่อน", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "ส่งรายงานให้ทีมไหม รายงานมีแค่รุ่นแอป รุ่นเครื่อง และจุดที่แอปพัง ไม่มีเมนู ยอดขาย หรือ PIN",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PrimaryButton("เปิด issue บน GitHub", Modifier.fillMaxWidth().testTag("crash-issue")) { uri.openUri(crashIssueUrl(report)); onClose() }
            OutlineButton(MekhaIcons.upload, "แชร์ไฟล์", Modifier.fillMaxWidth().testTag("crash-share")) { files.share(exportFile("mekha-crash-report.txt", report)); onClose() }
            OutlineButton(null, "ไม่ส่ง", Modifier.fillMaxWidth().testTag("crash-skip"), onClick = onClose)
        }
    }
}
