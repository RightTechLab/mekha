package com.mekha.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.MekhaException
import com.mekha.ffi.OwnerKey
import com.mekha.ffi.Role
import com.mekha.ffi.Shop
import com.mekha.ffi.StaffMember

internal fun roleName(role: Role) = if (role == Role.OWNER) "เจ้าของร้าน" else "แคชเชียร์"

/** Runs `change`, answering null when it worked and the reason when it did not. */
private inline fun attempt(change: () -> Unit): String? = try { change(); null } catch (e: MekhaException) { e.text }

/** Asks the signed-in owner for their PIN once, then lets them manage staff until they close it. */
@Composable
fun StaffSettings(shop: Shop, me: StaffMember, onClose: () -> Unit) {
    var key by remember { mutableStateOf<OwnerKey?>(null) }
    when (val k = key) {
        null -> OwnerPinDialog(me, onDismiss = onClose) { pin ->
            if (shop.unlock(me.id, pin)) { key = OwnerKey(me.id, pin); null } else "PIN ไม่ถูกต้อง"
        }
        else -> StaffSheet(shop, k, onClose)
    }
}

@Composable
private fun OwnerPinDialog(me: StaffMember, onDismiss: () -> Unit, onPin: (String) -> String?) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Sheetlike("จัดการพนักงาน", onDismiss) {
        Field("PIN ของ ${me.name}", pin, Modifier.fillMaxWidth(), numeric = true, secret = true, digits = 6, tag = "staff-owner-pin") { pin = it; error = null }
        error?.let { Text(it, Modifier.testTag("staff-error"), color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
        PrimaryButton("ต่อไป", Modifier.fillMaxWidth().testTag("staff-owner-go"), enabled = pin.length == 6) { error = onPin(pin) }
    }
}

@Composable
private fun StaffSheet(shop: Shop, owner: OwnerKey, onClose: () -> Unit) {
    var staff by remember { mutableStateOf(shop.staff()) }
    var error by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<StaffMember?>(null) }
    var resetting by remember { mutableStateOf<StaffMember?>(null) }
    var adding by remember { mutableStateOf(false) }
    fun run(change: () -> Unit) { error = attempt(change); staff = shop.staff() }

    Sheetlike("พนักงาน", onClose) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            staff.forEach { s ->
                Column(Modifier.fillMaxWidth().testTag("staff-${s.name}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val state = when {
                        !s.active -> "ปิดใช้งาน"
                        !s.hasPin -> "ยังไม่มี PIN"
                        else -> "ใช้งานอยู่"
                    }
                    Text(s.name, style = MaterialTheme.typography.bodyLarge, color = if (s.active) MaterialTheme.colorScheme.onSurface else Mekha.colors.inkFaint)
                    Text("${roleName(s.role)} · $state", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextAction(MekhaIcons.edit, "แก้ชื่อ", modifier = Modifier.testTag("rename-${s.name}")) { renaming = s }
                        TextAction(MekhaIcons.key, if (s.hasPin) "รีเซ็ต PIN" else "ตั้ง PIN", modifier = Modifier.testTag("reset-pin-${s.name}")) { resetting = s }
                        TextAction(
                            if (s.active) MekhaIcons.ban else MekhaIcons.check,
                            if (s.active) "ปิดใช้งาน" else "เปิดใช้งาน",
                            tint = if (s.active) Mekha.colors.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("toggle-${s.name}"),
                        ) { run { shop.setStaffActive(owner, s.id, !s.active) } }
                    }
                }
            }
        }
        error?.let { Text(it, Modifier.testTag("staff-error"), color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlineButton(null, "ปิด", Modifier.weight(1f).testTag("staff-close"), onClick = onClose)
            PrimaryButton("เพิ่มพนักงาน", Modifier.weight(1f).testTag("add-staff")) { adding = true }
        }
    }
    renaming?.let { s ->
        StaffNameDialog("แก้ชื่อ ${s.name}", s.name, onDismiss = { renaming = null }) { name ->
            attempt { shop.renameStaff(owner, s.id, name) }.also { if (it == null) { renaming = null; staff = shop.staff() } }
        }
    }
    resetting?.let { s ->
        PinDialog("PIN ใหม่ของ ${s.name}", onDismiss = { resetting = null }) { pin ->
            attempt { shop.resetStaffPin(owner, s.id, pin) }.also { if (it == null) { resetting = null; staff = shop.staff() } }
        }
    }
    if (adding) AddStaffDialog(onDismiss = { adding = false }) { name, role, pin ->
        attempt { shop.addStaff(owner, name, role, pin) }.also { if (it == null) { adding = false; staff = shop.staff() } }
    }
}

@Composable
private fun StaffNameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> String?) {
    var name by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    Sheetlike(title, onDismiss) {
        Field("ชื่อ", name, Modifier.fillMaxWidth(), tag = "staff-name") { name = it; error = null }
        error?.let { Text(it, Modifier.testTag("staff-error"), color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
        PrimaryButton("บันทึก", Modifier.fillMaxWidth().testTag("staff-save"), enabled = name.isNotBlank()) { error = onSave(name) }
    }
}

@Composable
private fun AddStaffDialog(onDismiss: () -> Unit, onAdd: (String, Role, String) -> String?) {
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf(Role.CASHIER) }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Sheetlike("เพิ่มพนักงาน", onDismiss) {
        Field("ชื่อ", name, Modifier.fillMaxWidth(), tag = "staff-name") { name = it; error = null }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Role.CASHIER, Role.OWNER).forEach { r -> Pill(roleName(r), role == r) { role = r } }
        }
        Field("PIN เริ่มต้น 6 หลัก", pin, Modifier.fillMaxWidth(), numeric = true, secret = true, digits = 6, tag = "staff-pin") { pin = it; error = null }
        error?.let { Text(it, Modifier.testTag("staff-error"), color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
        PrimaryButton("เพิ่ม", Modifier.fillMaxWidth().testTag("staff-save"), enabled = name.isNotBlank() && pin.length == 6) { error = onAdd(name, role, pin) }
    }
}

/** Anyone at the lock screen changes their own PIN by giving the one they have. */
@Composable
fun OwnPinDialog(shop: Shop, who: StaffMember, onClose: () -> Unit) {
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    Sheetlike("เปลี่ยน PIN ของ ${who.name}", onClose) {
        if (done) {
            Text("เปลี่ยน PIN แล้ว", Modifier.testTag("own-pin-done"), color = Mekha.colors.success, style = MaterialTheme.typography.bodyLarge)
            PrimaryButton("ปิด", Modifier.fillMaxWidth(), onClick = onClose)
            return@Sheetlike
        }
        Field("PIN เดิม", current, Modifier.fillMaxWidth(), numeric = true, secret = true, digits = 6, tag = "own-pin-current") { current = it; error = null }
        Field("PIN ใหม่", next, Modifier.fillMaxWidth(), numeric = true, secret = true, digits = 6, tag = "own-pin-new") { next = it; error = null }
        Field("ใส่ PIN ใหม่อีกครั้ง", again, Modifier.fillMaxWidth(), numeric = true, secret = true, digits = 6, tag = "own-pin-again") { again = it; error = null }
        if (again.length == 6 && again != next) Text("PIN ไม่ตรงกัน", color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium)
        error?.let { Text(it, Modifier.testTag("staff-error"), color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
        PrimaryButton("เปลี่ยน PIN", Modifier.fillMaxWidth().testTag("own-pin-save"), enabled = current.length == 6 && next.length == 6 && next == again) {
            error = attempt { shop.changeOwnPin(who.id, current, next) }
            if (error == null) done = true
        }
    }
}

/** "ทุกคน" then everyone who ever worked the till, since old bills still name people turned off. */
@Composable
internal fun StaffFilter(shop: Shop, selected: String?, onSelect: (String?) -> Unit) {
    val staff = remember { shop.staff() }
    Pill("ทุกคน", selected == null) { onSelect(null) }
    staff.forEach { s -> DotPill(s.name, null, s.id == selected, "filter-staff-${s.name}") { onSelect(if (s.id == selected) null else s.id) } }
}
