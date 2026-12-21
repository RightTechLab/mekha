package com.mekha.app

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.mekha.app.ui.CheckoutScreen
import com.mekha.app.ui.CrashDialog
import com.mekha.app.ui.DashboardScreen
import com.mekha.app.ui.DismissKeyboard
import com.mekha.app.ui.MainShell
import com.mekha.app.ui.PhoneWidth
import com.mekha.app.ui.PosScreen
import com.mekha.app.ui.MenuScreen
import com.mekha.app.ui.OwnerOnly
import com.mekha.app.ui.SettingsScreen
import com.mekha.app.ui.PinScreen
import com.mekha.app.ui.Tab
import com.mekha.app.ui.TransactionsScreen
import com.mekha.app.ui.allowedFor
import com.mekha.app.ui.theme.MekhaTheme
import com.mekha.ffi.OldApp
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.StaffMember
import com.mekha.ffi.ThemeMode
import com.mekha.ffi.clearCrashReport
import com.mekha.ffi.pendingCrashReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where the till is: setting the first owner PIN, locked, or open for someone. */
sealed interface Gate {
    /** No owner PIN yet. `first` holds the first entry while it is typed again to confirm. */
    data class CreateOwnerPin(val first: String? = null, val mismatch: Boolean = false) : Gate
    /** Owners or cashiers, and who among them types the PIN; `null` while they pick their name. */
    data class Locked(val group: Role, val staff: StaffMember?) : Gate
    data class Open(val staff: StaffMember, val tab: Tab = Tab.Sell, val paying: String? = null, val tableId: String? = null) : Gate
}

/** Who can unlock the till: active, with a PIN. */
internal fun lockable(shop: Shop): List<StaffMember> = shop.staff().filter { it.active && it.hasPin }

/** A group with one person skips picking a name. */
private fun lockedTo(shop: Shop, group: Role): Gate.Locked =
    Gate.Locked(group, lockable(shop).filter { it.role == group }.singleOrNull())

/** Locks back to `last`, who most likely unlocks next; else the cashiers, who work the till most. */
private fun lockedGate(shop: Shop, last: StaffMember? = null): Gate {
    if (shop.needsFirstOwner()) return Gate.CreateOwnerPin()
    val people = lockable(shop)
    people.firstOrNull { it.id == last?.id }?.let { return Gate.Locked(it.role, it) }
    return lockedTo(shop, if (people.any { it.role == Role.CASHIER }) Role.CASHIER else Role.OWNER)
}

@Composable
fun App(secrets: SecretStore, files: Files, oldApp: () -> OldApp = ::findOldApp) {
    val shop = remember { Shop.open("${AppDirs.data}/mekha.db", secrets) }
    // Before the gate is chosen: a carried-over owner PIN means the till opens locked, not at a new PIN.
    val adoption = remember { runCatching { shop.adoptOldApp(oldApp()) } }
    var gate by remember { mutableStateOf(lockedGate(shop)) }
    var crashReport by remember { mutableStateOf(pendingCrashReport(AppDirs.data)) }
    SideEffect {
        CrashLog.screen = when (val g = gate) {
            is Gate.CreateOwnerPin -> "create-pin"
            is Gate.Locked -> "locked"
            is Gate.Open -> if (g.paying != null) "checkout" else g.tab.name
        }
    }
    var theme by remember { mutableStateOf(shop.theme()) }
    val dark = when (theme) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val moved = adoption.fold(
        onSuccess = { if (it?.ownerPin == true) "ย้ายข้อมูลจากแอปเดิมแล้ว ใช้ PIN เดิมได้เลย" else null },
        onFailure = { "ย้ายข้อมูลจากแอปเดิมไม่สำเร็จ ตั้ง PIN แล้วกู้คืนจากไฟล์สำรองที่ ตั้งค่า" },
    )
    val shopName = remember(gate) { shop.settings().shopName }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            runCatching { shop.autoBackup(AppDirs.backups) }
            runCatching { shrinkOldPhotos(shop) }
        }
    }
    CompositionLocalProvider(LocalFiles provides files) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            MekhaTheme(dark = dark, compact = maxWidth < PhoneWidth) { DismissKeyboard(Modifier.fillMaxSize()) {
        when (val g = gate) {
            is Gate.CreateOwnerPin -> PinScreen(
                shopName = shopName,
                title = if (g.first == null) "ตั้ง PIN เจ้าของร้าน" else "ใส่ PIN อีกครั้ง",
                hint = if (g.mismatch) "PIN ไม่ตรงกัน เริ่มใหม่" else moved ?: "6 หลัก ใช้เปิดเครื่องและเข้าเมนูตั้งค่า",
            ) { pin ->
                when {
                    g.first == null -> { gate = Gate.CreateOwnerPin(first = pin); true }
                    g.first != pin -> { gate = Gate.CreateOwnerPin(mismatch = true); false }
                    else -> {
                        val owner = withContext(Dispatchers.Default) { shop.setFirstOwnerPin(pin) }
                        gate = Gate.Open(owner)
                        true
                    }
                }
            }
            is Gate.Locked -> {
                val people = remember(g) { lockable(shop) }
                val members = people.filter { it.role == g.group }
                PinScreen(
                    shopName = shopName,
                    title = if (g.staff == null) "เลือกชื่อของคุณ" else "ใส่ PIN เพื่อเริ่มขาย",
                    groups = listOf(Role.OWNER, Role.CASHIER).filter { r -> people.any { it.role == r } },
                    group = g.group,
                    onGroup = { gate = lockedTo(shop, it) },
                    chosen = g.staff,
                    onChangePerson = if (members.size > 1) ({ gate = Gate.Locked(g.group, null) }) else null,
                    picking = if (g.staff == null) members else null,
                    onPick = { gate = Gate.Locked(g.group, it) },
                    hint = moved ?: "ลืม PIN? ให้เจ้าของร้านรีเซ็ตที่ ตั้งค่า › พนักงาน",
                ) { pin ->
                    val who = g.staff ?: return@PinScreen false
                    val ok = withContext(Dispatchers.Default) { shop.unlock(who.id, pin) }
                    if (ok) gate = Gate.Open(who)
                    ok
                }
            }
            is Gate.Open -> if (g.paying != null) {
                // Design: checkout replaces the rail with its own back bar.
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(com.mekha.app.ui.theme.Mekha.colors.groundBrush)) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.windowInsetsPadding(com.mekha.app.ui.SafeArea)) {
                        CheckoutScreen(shop, g.paying, g.staff.id, onBack = { gate = g.copy(paying = null) }, onDone = { gate = g.copy(paying = null) })
                    }
                }
            } else {
                val activeTab = if (g.tab.allowedFor(g.staff.role)) g.tab else Tab.Sell
                MainShell(
                    staff = g.staff,
                    tab = activeTab,
                    onTab = { gate = g.copy(tab = it) },
                    onLock = { gate = lockedGate(shop, g.staff) },
                ) { tab ->
                    val owner = g.staff.role == Role.OWNER
                    when (tab) {
                        Tab.Sell -> PosScreen(shop, role = g.staff.role, initialTableId = g.tableId, onTableChange = { gate = g.copy(tableId = it) }, onLock = { gate = lockedGate(shop, g.staff) }) { orderId -> gate = g.copy(paying = orderId) }
                        Tab.Sales -> TransactionsScreen(shop, g.staff, onLock = { gate = lockedGate(shop, g.staff) }) { orderId -> gate = g.copy(paying = orderId) }
                        Tab.Menu -> if (owner) MenuScreen(shop) else OwnerOnly()
                        Tab.Overview -> if (owner) DashboardScreen(shop) else OwnerOnly()
                        Tab.Settings -> if (owner) SettingsScreen(shop, g.staff, theme = theme, onTheme = { theme = it }, onReset = { theme = shop.theme(); gate = lockedGate(shop) }, onLock = { gate = lockedGate(shop, g.staff) }) else OwnerOnly()
                    }
                }
            }
        }
        crashReport?.let { CrashDialog(it) { clearCrashReport(AppDirs.data); crashReport = null } }
    }
    }
    }
    }
}
