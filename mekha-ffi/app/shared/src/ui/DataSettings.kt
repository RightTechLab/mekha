package com.mekha.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.mekha.app.AppDirs
import com.mekha.app.FileKind
import com.mekha.app.Files
import com.mekha.app.Paper
import com.mekha.app.backups
import com.mekha.app.exports
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.BackupFile
import com.mekha.ffi.MekhaException
import com.mekha.ffi.Period
import com.mekha.ffi.OwnerKey
import com.mekha.ffi.Shop
import com.mekha.ffi.StaffMember
import com.mekha.ffi.readTextFile
import com.mekha.ffi.writeTextFile

/** Writes `text` into the exports folder under `name` and returns the path, ready to share. */
internal fun exportFile(name: String, text: String): String = "${AppDirs.exports}/$name".also { writeTextFile(it, text) }

/** Runs `block`; a MekhaException becomes a red status line instead of a crash. */
internal inline fun attempt(say: (Boolean, String) -> Unit, block: () -> Unit) {
    try { block() } catch (e: MekhaException) { say(false, e.text) }
}

private val reportPeriods = listOf("7 วัน" to Period.LastDays(7u), "30 วัน" to Period.LastDays(30u), "90 วัน" to Period.LastDays(90u))

@Composable
internal fun LightningReportDialog(shop: Shop, files: Files, say: (Boolean, String) -> Unit, onDismiss: () -> Unit) {
    var period by remember { mutableStateOf<Period>(Period.LastDays(30u)) }
    val label = reportPeriods.first { it.second == period }.first
    Sheetlike("รายงาน Lightning", onDismiss) {
        Text("รายการ Lightning ที่ได้รับเงินแล้ว พร้อม sats, เรท และ preimage ใช้เป็นหลักฐานเรียกเก็บเงิน", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { reportPeriods.forEach { (l, p) -> Pill(l, period == p) { period = p } } }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlineButton(MekhaIcons.download, "PDF", Modifier.weight(1f).testTag("ln-pdf")) {
                attempt(say) { files.sharePdf(shop.lightningReportHtml(period), "mekha-lightning-$label", Paper.A4); onDismiss() }
            }
            OutlineButton(MekhaIcons.download, "CSV", Modifier.weight(1f).testTag("ln-csv")) {
                attempt(say) { files.share(exportFile("mekha-lightning-$label.csv", shop.lightningReportCsv(period))); onDismiss() }
            }
        }
    }
}

@OptIn(kotlin.time.ExperimentalTime::class)
@Composable
internal fun DataGroup(shop: Shop, files: Files, say: (Boolean, String) -> Unit, onReset: () -> Unit, onImported: () -> Unit = {}) {
    var saved by remember { mutableStateOf(shop.backups(AppDirs.backups)) }
    var exporting by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<String?>(null) }
    Group("ข้อมูล") {
        DataRow("เมนู JSON", "ย้ายเมนูไปเครื่องอื่น") {
            OutlineButton(null, "นำเข้า", Modifier.weight(1f).testTag("menu-import")) {
                files.pick(FileKind.Json) { path ->
                    if (path != null) attempt(say) {
                        val r = shop.importMenuJson(readTextFile(path))
                        onImported()
                        say(true, "นำเข้า ${r.menus} เมนู" + (if (r.skippedMenus > 0u) " ข้าม ${r.skippedMenus} ที่มีอยู่แล้ว" else "") + (if (r.tables > 0u) " โต๊ะ ${r.tables}" else ""))
                    }
                }
            }
            OutlineButton(null, "ส่งออก", Modifier.weight(1f).testTag("menu-export")) { exporting = true }
        }
        DataRow("สำรองข้อมูล", (saved.firstOrNull()?.let { "ล่าสุด ${shortDate(it.at.take(10))} ${it.at.drop(11)}" } ?: "ยังไม่มี") + " · อัตโนมัติทุกวัน") {
            OutlineButton(MekhaIcons.db, "สำรองตอนนี้", Modifier.weight(1f).testTag("backup-now")) {
                attempt(say) { val path = shop.backupNow(AppDirs.backups); saved = shop.backups(AppDirs.backups); files.share(path) }
            }
        }
        DataRow("กู้คืนจากไฟล์", "แทนที่ข้อมูลทั้งหมดในเครื่องนี้") {
            OutlineButton(MekhaIcons.refresh, "กู้คืน", Modifier.weight(1f).testTag("restore")) { saved = shop.backups(AppDirs.backups); restoring = true }
        }
    }
    if (exporting) Sheetlike("ส่งออกเมนู", { exporting = false }) {
        listOf(false to "เมนูอย่างเดียว", true to "เมนูและโต๊ะ").forEach { (tables, label) ->
            OutlineButton(null, label, Modifier.fillMaxWidth().testTag(if (tables) "export-with-tables" else "export-menu-only")) {
                attempt(say) {
                    val json = shop.exportMenuJson(tables, kotlin.time.Clock.System.now().toString())
                    files.share(exportFile(if (tables) "mekha-menu-tables.json" else "mekha-menu.json", json))
                    exporting = false
                }
            }
        }
    }
    if (restoring) RestoreDialog(saved, onDismiss = { restoring = false }, onPickFile = {
        files.pick(FileKind.Backup) { path -> if (path != null) { restoring = false; chosen = path } }
    }) { restoring = false; chosen = it.path }
    chosen?.let { path ->
        ConfirmDialog("กู้คืนข้อมูล", "เมนู บิล และการตั้งค่าในเครื่องนี้จะถูกแทนที่ด้วยไฟล์นี้ ข้อมูลตอนนี้ถูกสำรองไว้ให้ก่อนอัตโนมัติ", "กู้คืน", onDismiss = { chosen = null }) {
            chosen = null
            attempt(say) { shop.restore(path, AppDirs.backups); onReset() }
        }
    }
}

/** Label over its buttons: the settings columns are too narrow for both on one line. */
@Composable
private fun DataRow(title: String, detail: String, buttons: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = buttons)
    }
}

@Composable
private fun RestoreDialog(saved: List<BackupFile>, onDismiss: () -> Unit, onPickFile: () -> Unit, onPick: (BackupFile) -> Unit) {
    Sheetlike("กู้คืนจากไฟล์", onDismiss) {
        if (saved.isEmpty()) Empty("ยังไม่มีไฟล์สำรองในเครื่อง")
        else Label("ไฟล์สำรองในเครื่อง")
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            saved.forEachIndexed { i, b ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).clickable { onPick(b) }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("backup-$i"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(shortDate(b.at.take(10)) + " " + b.at.drop(11), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    if (i == 0) Text("ล่าสุด", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
                }
            }
        }
        OutlineButton(MekhaIcons.upload, "เลือกไฟล์อื่น", Modifier.fillMaxWidth().testTag("restore-pick"), onClick = onPickFile)
    }
}

@Composable
internal fun DangerGroup(shop: Shop, me: StaffMember, say: (Boolean, String) -> Unit, onReset: () -> Unit) {
    var wiping by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(Mekha.colors.errorSoft, RoundedCornerShape(16.dp)).border(1.5.dp, Mekha.colors.error, RoundedCornerShape(16.dp)).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("โซนอันตราย", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.error)
        Text("ลบเมนู ธุรกรรม และการตั้งค่าทั้งหมดในเครื่องนี้ กู้คืนไม่ได้ถ้าไม่มีไฟล์สำรอง", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Box(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).border(1.5.dp, Mekha.colors.error, RoundedCornerShape(12.dp)).clickable { wiping = true }.padding(horizontal = 12.dp, vertical = 8.dp).testTag("wipe"),
            contentAlignment = Alignment.Center,
        ) { Text("ล้างข้อมูลทั้งหมด", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.error) }
    }
    if (wiping) WipeDialog(onDismiss = { wiping = false }) { pin ->
        try {
            shop.wipeAll(OwnerKey(me.id, pin), AppDirs.backups)
            wiping = false
            onReset()
            null
        } catch (e: MekhaException) { e.text }
    }
}

private const val WIPE_WORD = "ล้างข้อมูล"

@Composable
private fun WipeDialog(onDismiss: () -> Unit, onWipe: (pin: String) -> String?) {
    var pin by remember { mutableStateOf("") }
    var word by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val ready = pin.length == 6 && word.trim() == WIPE_WORD
    Sheetlike("ล้างข้อมูลทั้งหมด", onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("เมนู บิล โต๊ะ การตั้งค่า และ PIN จะถูกลบ แอปจะเริ่มใหม่ที่การตั้ง PIN เจ้าของร้าน ข้อมูลตอนนี้ถูกสำรองไว้ในเครื่องก่อนลบ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Field("PIN ของคุณ", pin, Modifier.fillMaxWidth(), numeric = true, secret = true, digits = 6, tag = "wipe-pin") { pin = it; error = null }
            Field("พิมพ์ \"$WIPE_WORD\" เพื่อยืนยัน", word, Modifier.fillMaxWidth(), tag = "wipe-word") { word = it; error = null }
            error?.let { Text(it, Modifier.testTag("wipe-error"), style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.error) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlineButton(null, "ยกเลิก", Modifier.weight(1f), onClick = onDismiss)
            Box(
                Modifier.weight(1f).heightIn(min = 52.dp).background(if (ready) Mekha.colors.error else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp))
                    .clickable(enabled = ready) { error = onWipe(pin) }.padding(horizontal = 12.dp, vertical = 8.dp).testTag("wipe-go"),
                contentAlignment = Alignment.Center,
            ) { Text("ล้างข้อมูล", style = MaterialTheme.typography.labelLarge, color = if (ready) MaterialTheme.colorScheme.surface else Mekha.colors.inkDisabled) }
        }
    }
}

/** A centred dialog card with a title, matching the app's other dialogs. */
@Composable
internal fun Sheetlike(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AppDialog(onDismiss) {
        Column(
            Modifier.dialog(460.dp).windowInsetsPadding(SafeArea).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            content()
        }
    }
}
