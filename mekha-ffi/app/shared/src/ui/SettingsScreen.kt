package com.mekha.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.mekha.app.CrashLog
import com.mekha.app.LocalFiles
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.MekhaException
import com.mekha.ffi.Role
import com.mekha.ffi.Shop
import com.mekha.ffi.ShopSettings
import com.mekha.ffi.ThemeMode
import com.mekha.ffi.checkLightningAddress
import com.mekha.ffi.panicForTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Percent text ("7", "7.5") as basis points, or null. */
fun percentToBp(text: String): UInt? {
    val t = text.trim()
    if (t.isEmpty() || t.count { it == '.' } > 1 || t.any { it !in '0'..'9' && it != '.' }) return null
    val (whole, frac) = t.split('.').let { it[0] to it.getOrElse(1) { "" } }
    if ((whole.isEmpty() && frac.isEmpty()) || whole.length > 3 || frac.length > 2) return null
    val w = whole.ifEmpty { "0" }.toUIntOrNull() ?: return null
    val f = frac.padEnd(2, '0').toUIntOrNull() ?: return null
    if (w > 100u) return null
    return (w * 100u + f).takeIf { it <= 10_000u }
}

fun bpToPercent(bp: UInt): String = if (bp % 100u == 0u) "${bp / 100u}" else "${bp / 100u}.${(bp % 100u).toString().padStart(2, '0').trimEnd('0')}"

/** The settings screen's form. Text stays as typed; a valid form saves itself shortly after the last change. */
data class SettingsForm(
    val shopName: String,
    val taxId: String,
    val vatOn: Boolean,
    val vatPercent: String,
    val vatIncluded: Boolean,
    val serviceOn: Boolean,
    val servicePercent: String,
    val tablesOn: Boolean,
    val tableCount: Int,
    val promptPay: String,
    val lightning: String,
) {
    fun toSettings(): ShopSettings? {
        val vat = if (vatOn) percentToBp(vatPercent) ?: return null else 0u
        val service = if (serviceOn) percentToBp(servicePercent) ?: return null else 0u
        return ShopSettings(shopName, taxId.ifBlank { null }, vat, vatIncluded, service, tablesOn, tableCount.toUInt(), promptPay.ifBlank { null }, lightning.ifBlank { null })
    }

    companion object {
        fun of(s: ShopSettings) = SettingsForm(
            s.shopName, s.taxId ?: "", s.vatBp > 0u, if (s.vatBp > 0u) bpToPercent(s.vatBp) else "7", s.vatIncluded,
            s.serviceChargeBp > 0u, if (s.serviceChargeBp > 0u) bpToPercent(s.serviceChargeBp) else "10",
            s.tablesEnabled, s.tableCount.toInt(), s.promptpayId ?: "", s.lightningAddress ?: "",
        )
    }
}

@Composable
fun SettingsScreen(shop: Shop, theme: ThemeMode, onTheme: (ThemeMode) -> Unit, onReset: () -> Unit, onLock: () -> Unit = {}) {
    val files = LocalFiles.current
    var form by remember { mutableStateOf(SettingsForm.of(shop.settings())) }
    var saved by remember { mutableStateOf(form) }
    var status by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var lightningCheck by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var pins by remember { mutableStateOf(shop.pinSetup()) }
    var pinFor by remember { mutableStateOf<Role?>(null) }
    var reporting by remember { mutableStateOf(false) }
    val say: (Boolean, String) -> Unit = { ok, text -> status = ok to text }

    val latest = remember { arrayOf(form, saved) }
    latest[0] = form
    latest[1] = saved

    LaunchedEffect(form) {
        if (form == saved) return@LaunchedEffect
        delay(600)
        val settings = form.toSettings() ?: return@LaunchedEffect run { status = false to "ตัวเลขเปอร์เซ็นต์ไม่ถูกต้อง" }
        status = try {
            shop.saveSettings(settings)
            saved = form
            true to "บันทึกแล้ว"
        } catch (e: MekhaException) {
            val actual = SettingsForm.of(shop.settings())
            if (form.tableCount != actual.tableCount) {
                form = form.copy(tableCount = actual.tableCount)
                saved = actual
            }
            false to e.text
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val cur = latest[0]
            val prev = latest[1]
            if (cur != prev) cur.toSettings()?.let { runCatching { shop.saveSettings(it) } }
        }
    }
    LaunchedEffect(saved.lightning) {
        val address = saved.lightning
        if (address.isBlank()) return@LaunchedEffect run { lightningCheck = null }
        lightningCheck = true to "กำลังตรวจ…"
        lightningCheck = try {
            val c = withContext(Dispatchers.Default) { checkLightningAddress(address) }
            true to "ตรวจแล้ว · รับได้ ${c.minSats}–${c.maxSats} sats" + if (c.zaps) " · ยืนยันการจ่ายอัตโนมัติผ่าน Nostr" else ""
        } catch (e: MekhaException) {
            false to "ตรวจไม่ผ่าน: ${e.text}"
        }
    }

    val shopInfo: @Composable () -> Unit = {
        Group("ข้อมูลร้าน") {
            Field("ชื่อร้าน", form.shopName, Modifier.fillMaxWidth(), tag = "shop-name") { form = form.copy(shopName = it) }
            Field("เลขผู้เสียภาษี", form.taxId, Modifier.fillMaxWidth(), numeric = true, tag = "tax-id") { form = form.copy(taxId = it) }
        }
    }
    val appearance: @Composable () -> Unit = {
        Group("ธีม") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ThemeMode.DARK to "มืด", ThemeMode.LIGHT to "สว่าง", ThemeMode.SYSTEM to "ตามเครื่อง").forEach { (mode, label) ->
                    Pill(label, theme == mode) {
                        status = try {
                            shop.setTheme(mode)
                            onTheme(mode)
                            true to "บันทึกแล้ว"
                        } catch (e: MekhaException) {
                            false to e.text
                        }
                    }
                }
            }
        }
    }
    val taxes: @Composable () -> Unit = {
        Group("ภาษีและค่าบริการ") {
            ToggleRow("VAT", form.vatOn, "vat-on") { form = form.copy(vatOn = it) }
            if (form.vatOn) {
                Field("อัตรา VAT (%)", form.vatPercent, Modifier.width(140.dp), numeric = true, tag = "vat-percent") { form = form.copy(vatPercent = it) }
                Label("วิธีคิด VAT")
                Row {
                    Pill("รวมในราคา", form.vatIncluded) { form = form.copy(vatIncluded = true) }
                    Spacer(Modifier.width(8.dp))
                    Pill("แยก", !form.vatIncluded) { form = form.copy(vatIncluded = false) }
                }
            }
            ToggleRow("ค่าบริการ", form.serviceOn, "service-on") { form = form.copy(serviceOn = it) }
            if (form.serviceOn) Field("อัตราค่าบริการ (%)", form.servicePercent, Modifier.width(140.dp), numeric = true, tag = "service-percent") { form = form.copy(servicePercent = it) }
        }
    }
    val payments: @Composable () -> Unit = {
        Group("การชำระเงิน") {
            Field("PromptPay ID", form.promptPay, Modifier.fillMaxWidth(), numeric = true, tag = "promptpay") { form = form.copy(promptPay = it) }
            Field("Lightning Address", form.lightning, Modifier.fillMaxWidth(), tag = "lightning") { form = form.copy(lightning = it) }
            lightningCheck?.let { (ok, text) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (ok) MekhaIcons.check else MekhaIcons.alert, null, Modifier.size(18.dp), tint = if (ok) Mekha.colors.success else Mekha.colors.error)
                    Text(" $text", style = MaterialTheme.typography.bodySmall, color = if (ok) Mekha.colors.success else Mekha.colors.error)
                }
            }
            ActionRow("รายงาน Lightning", "sats, เรทที่ใช้, เวลาชำระ ต่อบิล", "รายงาน", MekhaIcons.download, "lightning-report") { reporting = true }
        }
    }
    val users: @Composable () -> Unit = {
        Group("ผู้ใช้และ PIN") {
            ActionRow("PIN เจ้าของร้าน", "ใช้เข้าตั้งค่า เมนู และยกเลิกบิล", "เปลี่ยน") { pinFor = Role.OWNER }
            ActionRow("PIN แคชเชียร์", if (pins.cashier) "ตั้งแล้ว · ใช้เปิดหน้าขาย" else "ยังไม่ได้ตั้ง", if (pins.cashier) "เปลี่ยน" else "ตั้ง PIN") { pinFor = Role.CASHIER }
            if (pins.cashier) TextAction(MekhaIcons.trash, "ลบ PIN แคชเชียร์", tint = Mekha.colors.error) {
                shop.removePin(Role.CASHIER); pins = shop.pinSetup(); status = true to "ลบ PIN แคชเชียร์แล้ว"
            }
            ActionRow("ล็อกเครื่อง / เปลี่ยนผู้ใช้", "กลับไปหน้าใส่ PIN", "ล็อกเครื่อง", MekhaIcons.logout, "lock-app") { onLock() }
        }
    }
    val tables: @Composable () -> Unit = {
        Group("ระบบโต๊ะ") {
            ToggleRow("เปิดระบบโต๊ะ", form.tablesOn, "tables-on") { form = form.copy(tablesOn = it, tableCount = if (it && form.tableCount == 0) 6 else form.tableCount) }
            if (form.tablesOn) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("จำนวนโต๊ะ", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
                Stepper(form.tableCount, { form = form.copy(tableCount = (form.tableCount - 1).coerceAtLeast(0)) }, { form = form.copy(tableCount = form.tableCount + 1) })
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val phone = maxWidth < PhoneWidth
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = if (phone) 16.dp else 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ตั้งค่า", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(12.dp))
            Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(MekhaIcons.lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
                Text(" เจ้าของร้าน", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.weight(1f))
            if (!phone) status?.let { (ok, text) -> Text(text, style = MaterialTheme.typography.bodyMedium, color = if (ok) Mekha.colors.success else Mekha.colors.error, modifier = Modifier.testTag("settings-status")) }
        }
        if (phone) status?.let { (ok, text) ->
            Text(text, style = MaterialTheme.typography.bodyMedium, color = if (ok) Mekha.colors.success else Mekha.colors.error, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).testTag("settings-status"))
        }
        // Tablet: three columns of cards. Phone: the same cards in one scrolling column.
        BoxWithConstraints(Modifier.fillMaxSize().padding(start = if (phone) 16.dp else 24.dp, end = if (phone) 16.dp else 24.dp, bottom = 24.dp)) {
            val data: @Composable () -> Unit = { DataGroup(shop, files, say, onReset, onImported = { val s = SettingsForm.of(shop.settings()); form = s; saved = s }) }
            val danger: @Composable () -> Unit = { DangerGroup(shop, say, onReset) }
            val dev = listOfNotNull(crashTests.takeIf { CrashLog.devBuild })
            val columns = listOf(listOf(shopInfo, taxes), listOf(payments, users), listOf(appearance, tables, data, danger) + dev)
            if (maxWidth < PhoneWidth) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                (listOf(shopInfo, appearance, taxes, payments, users, tables, data, danger) + dev).forEach { it() }
            } else Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                columns.forEach { cards ->
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) { cards.forEach { it() } }
                }
            }
        }
    }
    }
    if (reporting) LightningReportDialog(shop, files, say) { reporting = false }
    pinFor?.let { role ->
        PinDialog(if (role == Role.OWNER) "PIN เจ้าของร้านใหม่" else "PIN แคชเชียร์", onDismiss = { pinFor = null }) { pin ->
            try {
                shop.setPin(role, pin)
                pins = shop.pinSetup()
                pinFor = null
                status = true to "ตั้ง PIN แล้ว"
                null
            } catch (e: MekhaException) {
                e.text
            }
        }
    }
}

/** Dev builds only: each button kills the app so the next launch shows the crash report. */
private val crashTests: @Composable () -> Unit = {
    Group("ทดสอบแครช (เฉพาะ build ทดสอบ)") {
        ActionRow("Rust panic", "panic ใน Rust ที่ไหลผ่าน FFI", "แครช", MekhaIcons.alert, tag = "crash-rust") { panicForTest() }
        ActionRow("Kotlin exception", "exception ที่ไม่มีใครจับ", "แครช", MekhaIcons.alert, tag = "crash-kotlin") { error("crash test from the dev menu") }
    }
}

@Composable
internal fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Label(title)
        content()
    }
}

@Composable
private fun ToggleRow(label: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Switch(
            on,
            onChange,
            Modifier.testTag(tag),
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primaryContainer,
                checkedThumbColor = MaterialTheme.colorScheme.onPrimaryContainer,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                uncheckedThumbColor = Mekha.colors.inkFaint,
            ),
        )
    }
}

@Composable
internal fun ActionRow(title: String, detail: String, action: String, icon: androidx.compose.ui.graphics.vector.ImageVector = MekhaIcons.key, tag: String? = null, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlineButton(icon, action, if (tag == null) Modifier else Modifier.testTag(tag), onClick = onClick)
    }
}

@Composable
private fun Stepper(value: Int, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        StepButton(MekhaIcons.minus, "ลดโต๊ะ", onMinus)
        Text("$value", Modifier.width(56.dp).testTag("table-count"), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        StepButton(MekhaIcons.plus, "เพิ่มโต๊ะ", onPlus)
    }
}

@Composable
private fun StepButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun PinDialog(title: String, onDismiss: () -> Unit, onSave: (String) -> String?) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val valid = first.length == 6 && first.all { it in '0'..'9' }
    AppDialog(onDismiss) {
        Column(
            Modifier.dialog(420.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Field("PIN 6 หลัก", first, Modifier.fillMaxWidth(), numeric = true, secret = true, digits = 6, tag = "pin-first") { first = it; error = null }
            Field("ใส่อีกครั้ง", second, Modifier.fillMaxWidth(), numeric = true, secret = true, digits = 6, tag = "pin-second") { second = it; error = null }
            if (second.length == 6 && second != first) Text("PIN ไม่ตรงกัน", color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium)
            error?.let { Text(it, Modifier.testTag("pin-error"), color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
            PrimaryButton("บันทึก PIN", Modifier.fillMaxWidth(), enabled = valid && first == second) { error = onSave(first) }
        }
    }
}
