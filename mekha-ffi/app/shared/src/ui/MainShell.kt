package com.mekha.app.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

/** The status bar, notch and home indicator. Not the keyboard: iOS slides the view up for a focused field. */
val SafeArea: WindowInsets
    @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/** Tablet: nav rail on the left (the bottom edge belongs to each screen's pay button). Phone: bottom bar. */
@Composable
fun MainShell(role: Role, tab: Tab, onTab: (Tab) -> Unit, onLock: () -> Unit, content: @Composable (Tab) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Mekha.colors.groundBrush)) {
        if (maxWidth >= PhoneWidth) {
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier.width(104.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .windowInsetsPadding(SafeArea.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)).padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MekhaMark(MaterialTheme.colorScheme.primary, Modifier.size(48.dp))
                    Spacer(Modifier.height(16.dp))
                    Tab.entries.forEach { NavItem(it, it == tab) { onTab(it) } }
                    Spacer(Modifier.weight(1f))
                    Avatar(role, onLock)
                }
                Box(Modifier.weight(1f).fillMaxHeight().windowInsetsPadding(SafeArea.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))) { content(tab) }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(SafeArea.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) { content(tab) }
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .windowInsetsPadding(SafeArea.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Tab.entries.forEach { NavItem(it, it == tab, Modifier.weight(1f)) { onTab(it) } }
                    // Every screen, not only the till: a phone left on Settings must still lock in one tap.
                    Box(Modifier.padding(horizontal = 8.dp)) { Avatar(role, onLock) }
                }
            }
        }
    }
}

@Composable
private fun NavItem(tab: Tab, current: Boolean, modifier: Modifier = Modifier.width(88.dp), onClick: () -> Unit) {
    Column(
        modifier.height(72.dp).clickable(onClick = onClick),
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
internal fun Avatar(role: Role, onLock: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).clickable(onClick = onLock), contentAlignment = Alignment.Center) {
        Text(if (role == Role.OWNER) "จ" else "ค", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Menus, settings, prices and the overview are the owner's (design T12, T13, T14). */
@Composable
fun OwnerOnly() {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("เฉพาะเจ้าของร้าน", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onSurface)
        Text("ล็อกเครื่องแล้วเข้าด้วย PIN เจ้าของร้านเพื่อแก้ไข", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}

/** Below this width the app uses its phone layouts: bottom bar, stacked panes, sheets. */
val PhoneWidth = 840.dp

/** A dialog as wide as `max`, or the screen less a margin when the screen is narrower. */
fun Modifier.dialog(max: androidx.compose.ui.unit.Dp): Modifier =
    padding(horizontal = 12.dp).widthIn(max = max).fillMaxWidth()

class FieldTouch { var inField = false }

val LocalFieldTouch = compositionLocalOf<FieldTouch?> { null }

/** Clears focus and hides the software keyboard on any tap outside a Field, without blocking taps or scrolls. */
@Composable
fun DismissKeyboard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val touch = remember { FieldTouch() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    CompositionLocalProvider(LocalFieldTouch provides touch) {
        Box(
            modifier.pointerInput(focus, keyboard) {
                val slop = viewConfiguration.touchSlop
                awaitPointerEventScope {
                    var down: Offset? = null
                    var moved = false
                    while (true) {
                        val init = awaitPointerEvent(PointerEventPass.Initial)
                        val first = init.changes.firstOrNull()
                        if (first != null && first.changedToDownIgnoreConsumed()) {
                            touch.inField = false
                            down = first.position
                            moved = false
                        } else if (first != null && down != null && (first.position - down).getDistance() > slop) {
                            moved = true
                        }
                        val fin = awaitPointerEvent(PointerEventPass.Final)
                        if (fin.changes.all { !it.pressed }) {
                            if (down != null && !moved && !touch.inField && fin.changes.any { it.changedToUpIgnoreConsumed() }) {
                                focus.clearFocus()
                                keyboard?.hide()
                            }
                            down = null
                        }
                    }
                }
            },
        ) { content() }
    }
}

/** A dialog window with its own keyboard-dismiss host, because Compose Dialog creates a separate focus tree. */
@Composable
fun AppDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DismissKeyboard { content() }
    }
}
