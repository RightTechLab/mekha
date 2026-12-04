package com.mekha.app

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mekha.app.ui.CheckoutScreen
import com.mekha.app.ui.MainShell
import com.mekha.app.ui.PosScreen
import com.mekha.app.ui.MenuScreen
import com.mekha.app.ui.OwnerOnly
import com.mekha.app.ui.SettingsScreen
import com.mekha.app.ui.PinScreen
import com.mekha.app.ui.Placeholder
import com.mekha.app.ui.Tab
import com.mekha.app.ui.TransactionsScreen
import com.mekha.app.ui.theme.MekhaTheme
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where the till is: setting the first owner PIN, locked, or open for a role. */
sealed interface Gate {
    /** No owner PIN yet. `first` holds the first entry while it is typed again to confirm. */
    data class CreateOwnerPin(val first: String? = null, val mismatch: Boolean = false) : Gate
    data class Locked(val role: Role) : Gate
    data class Open(val role: Role, val tab: Tab = Tab.Sell, val paying: String? = null) : Gate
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
fun App(secrets: SecretStore) {
    val shop = remember { Shop.open("${AppDirs.data}/mekha.db", secrets) }
    val shopName = remember { shop.settings().shopName }
    var gate by remember { mutableStateOf(lockedGate(shop)) }
    MekhaTheme {
        when (val g = gate) {
            is Gate.CreateOwnerPin -> PinScreen(
                shopName = shopName,
                title = if (g.first == null) "ตั้ง PIN เจ้าของร้าน" else "ใส่ PIN อีกครั้ง",
                roles = emptyList(),
                role = Role.OWNER,
                onRole = {},
                hint = if (g.mismatch) "PIN ไม่ตรงกัน เริ่มใหม่" else "6 หลัก ใช้เปิดเครื่องและเข้าเมนูตั้งค่า",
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
                hint = "ลืม PIN? ให้เจ้าของร้านรีเซ็ตที่ ตั้งค่า › ผู้ใช้",
            ) { pin ->
                val ok = withContext(Dispatchers.Default) { shop.unlock(g.role, pin) }
                if (ok) gate = Gate.Open(g.role)
                ok
            }
            is Gate.Open -> if (g.paying != null) {
                // Design: checkout replaces the rail with its own back bar.
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(com.mekha.app.ui.theme.Mekha.colors.groundBrush)) {
                    CheckoutScreen(shop, g.paying, g.role, onBack = { gate = g.copy(paying = null) }, onDone = { gate = g.copy(paying = null) })
                }
            } else MainShell(
                role = g.role,
                tab = g.tab,
                onTab = { gate = g.copy(tab = it) },
                onLock = { gate = lockedGate(shop) },
            ) { tab ->
                when {
                    tab == Tab.Sell -> PosScreen(shop, g.role, onLock = { gate = lockedGate(shop) }) { orderId -> gate = g.copy(paying = orderId) }
                    tab == Tab.Sales -> TransactionsScreen(shop, g.role) { orderId -> gate = g.copy(paying = orderId) }
                    tab == Tab.Menu && g.role == Role.OWNER -> MenuScreen(shop)
                    tab == Tab.Menu -> OwnerOnly()
                    tab == Tab.Settings && g.role == Role.OWNER -> SettingsScreen(shop)
                    tab == Tab.Settings -> OwnerOnly()
                    else -> Placeholder(tab)
                }
            }
        }
    }
}
