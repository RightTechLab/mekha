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
import com.mekha.ffi.ThemeMode
import com.mekha.ffi.clearCrashReport
import com.mekha.ffi.pendingCrashReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where the till is: setting the first owner PIN, locked, or open for a role. */
sealed interface Gate {
    /** No owner PIN yet. `first` holds the first entry while it is typed again to confirm. */
    data class CreateOwnerPin(val first: String? = null, val mismatch: Boolean = false) : Gate
    data class Locked(val role: Role) : Gate
    data class Open(val role: Role, val tab: Tab = Tab.Sell, val paying: String? = null, val tableId: String? = null) : Gate
}

private fun lockedGate(shop: Shop): Gate {
    val pins = shop.pinSetup()
    return when {
        !pins.owner -> Gate.CreateOwnerPin()
        pins.cashier -> Gate.Locked(Role.CASHIER)
        else -> Gate.Locked(Role.OWNER)
    }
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
                roles = emptyList(),
                role = Role.OWNER,
                onRole = {},
                hint = if (g.mismatch) "PIN ไม่ตรงกัน เริ่มใหม่" else moved ?: "6 หลัก ใช้เปิดเครื่องและเข้าเมนูตั้งค่า",
            ) { pin ->
                when {
                    g.first == null -> { gate = Gate.CreateOwnerPin(first = pin); true }
                    g.first != pin -> { gate = Gate.CreateOwnerPin(mismatch = true); false }
                    else -> {
                        withContext(Dispatchers.Default) { shop.setPin(Role.OWNER, pin) }
                        gate = Gate.Open(Role.OWNER)
                        true
                    }
                }
            }
            is Gate.Locked -> PinScreen(
                shopName = shopName,
                title = "ใส่ PIN เพื่อเริ่มขาย",
                roles = if (shop.pinSetup().cashier) listOf(Role.CASHIER, Role.OWNER) else listOf(Role.OWNER),
                role = g.role,
                onRole = { gate = Gate.Locked(it) },
                hint = moved ?: "ลืม PIN? ให้เจ้าของร้านรีเซ็ตที่ ตั้งค่า › ผู้ใช้",
            ) { pin ->
                val ok = withContext(Dispatchers.Default) { shop.unlock(g.role, pin) }
                if (ok) gate = Gate.Open(g.role)
                ok
            }
            is Gate.Open -> if (g.paying != null) {
                // Design: checkout replaces the rail with its own back bar.
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(com.mekha.app.ui.theme.Mekha.colors.groundBrush)) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.windowInsetsPadding(com.mekha.app.ui.SafeArea)) {
                        CheckoutScreen(shop, g.paying, g.role, onBack = { gate = g.copy(paying = null) }, onDone = { gate = g.copy(paying = null) })
                    }
                }
            } else {
                val activeTab = if (g.tab.allowedFor(g.role)) g.tab else Tab.Sell
                MainShell(
                    role = g.role,
                    tab = activeTab,
                    onTab = { gate = g.copy(tab = it) },
                    onLock = { gate = lockedGate(shop) },
                ) { tab ->
                    val owner = g.role == Role.OWNER
                    when (tab) {
                        Tab.Sell -> PosScreen(shop, role = g.role, initialTableId = g.tableId, onTableChange = { gate = g.copy(tableId = it) }, onLock = { gate = lockedGate(shop) }) { orderId -> gate = g.copy(paying = orderId) }
                        Tab.Sales -> TransactionsScreen(shop, g.role, onLock = { gate = lockedGate(shop) }) { orderId -> gate = g.copy(paying = orderId) }
                        Tab.Menu -> if (owner) MenuScreen(shop) else OwnerOnly()
                        Tab.Overview -> if (owner) DashboardScreen(shop) else OwnerOnly()
                        Tab.Settings -> if (owner) SettingsScreen(shop, theme = theme, onTheme = { theme = it }, onReset = { theme = shop.theme(); gate = lockedGate(shop) }, onLock = { gate = lockedGate(shop) }) else OwnerOnly()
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
