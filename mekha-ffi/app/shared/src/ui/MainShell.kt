package com.mekha.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.Role

/** The five destinations, always in this order (design README, Layout). */
enum class Tab(val label: String, val icon: () -> ImageVector) {
    Sell("ขาย", { MekhaIcons.pos }),
    Menu("เมนู", { MekhaIcons.menu }),
    Sales("ธุรกรรม", { MekhaIcons.receipt }),
    Overview("ภาพรวม", { MekhaIcons.chart }),
    Settings("ตั้งค่า", { MekhaIcons.settings }),
}

/** Tablet: nav rail on the left (the bottom edge belongs to each screen's pay button). Phone: bottom bar. */
@Composable
fun MainShell(role: Role, tab: Tab, onTab: (Tab) -> Unit, onLock: () -> Unit, content: @Composable (Tab) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Mekha.colors.groundBrush)) {
        if (maxWidth >= 840.dp) {
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier.width(104.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MekhaMark(MaterialTheme.colorScheme.primary, Modifier.size(48.dp))
                    Spacer(Modifier.height(16.dp))
                    Tab.entries.forEach { NavItem(it, it == tab) { onTab(it) } }
                    Spacer(Modifier.weight(1f))
                    Avatar(role, onLock)
                }
                Box(Modifier.weight(1f).fillMaxHeight()) { content(tab) }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) { content(tab) }
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) { Tab.entries.forEach { NavItem(it, it == tab) { onTab(it) } } }
            }
        }
    }
}

@Composable
private fun NavItem(tab: Tab, current: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(88.dp).height(72.dp).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.width(56.dp).height(32.dp).background(if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(tab.icon(), null, tint = if (current) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            tab.label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
            color = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Who is signed in. Tapping it locks the till. */
@Composable
private fun Avatar(role: Role, onLock: () -> Unit) {
    Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).clickable(onClick = onLock), contentAlignment = Alignment.Center) {
        Text(if (role == Role.OWNER) "จ" else "ค", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Until P7 fills them in. */
@Composable
fun Placeholder(tab: Tab) {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text(tab.label, style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onSurface)
        Text("หน้านี้มาใน P7", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}

/** Menus, settings and prices are the owner's (design T13, T14). */
@Composable
fun OwnerOnly() {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("เฉพาะเจ้าของร้าน", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onSurface)
        Text("ล็อกเครื่องแล้วเข้าด้วย PIN เจ้าของร้านเพื่อแก้ไข", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}

/** Until 7.4 brings the checkout screen. */
@Composable
fun CheckoutPending(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("ชำระเงิน", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onSurface)
        Text("หน้าชำระเงินมาใน 7.4", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlineButton(MekhaIcons.left, "กลับไปตะกร้า", onClick = onBack)
    }
}
