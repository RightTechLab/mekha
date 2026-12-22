package com.mekha.app.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.mekha.app.BangkokNow
import com.mekha.app.bangkokNow
import com.mekha.app.ui.theme.DisplayFamily
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.Role
import com.mekha.ffi.StaffMember
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PIN_LENGTH = 6

/**
 * Design T01. `groups` is which of owners and cashiers can be chosen (empty while the first owner
 * PIN is being set). While `picking` is set, the keypad gives way to those names; otherwise the PIN
 * is checked against `chosen` only. `onPin` gets six digits and answers whether they were accepted;
 * a refusal shakes and clears.
 */
@Composable
fun PinScreen(
    shopName: String,
    title: String,
    groups: List<Role> = emptyList(),
    group: Role? = null,
    onGroup: (Role) -> Unit = {},
    chosen: StaffMember? = null,
    onChangePerson: (() -> Unit)? = null,
    picking: List<StaffMember>? = null,
    onPick: (StaffMember) -> Unit = {},
    hint: String?,
    onPin: suspend (String) -> Boolean,
) {
    var pin by remember(title, chosen?.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var now by remember { mutableStateOf(bangkokNow()) }
    LaunchedEffect(Unit) { while (true) { delay(10_000); now = bangkokNow() } }

    fun press(key: String) {
        if (busy) return
        pin = if (key == "⌫") pin.dropLast(1) else (pin + key).take(PIN_LENGTH)
        if (pin.length == PIN_LENGTH) {
            busy = true
            val entered = pin
            scope.launch {
                if (!onPin(entered)) {
                    shake.animateTo(0f, keyframes { durationMillis = 360; -16f at 60; 14f at 120; -10f at 180; 6f at 240; 0f at 360 })
                }
                pin = ""
                busy = false
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Mekha.colors.nebulaBrush)) {
        Stars(Mekha.colors.star, Modifier.fillMaxSize())
        val wide = maxWidth >= 840.dp
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(SafeArea)) {
        // On a short phone the keys and gaps shrink together so all of it fits; the text keeps its size.
        // Sized for the keypad whether or not names are showing, so the header never moves or resizes.
        val switch = groups.size > 1
        val personRows = if (groups.isNotEmpty()) 1 else 0
        val text = 180.dp + (if (switch) 56.dp else 0.dp) + 46.dp * personRows
        val shrinkable = 444.dp + 64.dp + 28.dp * ((if (switch) 5 else 4) + personRows)
        val fit = ((maxHeight - text) / shrinkable).coerceIn(0.5f, 1f)
        val gap = Arrangement.spacedBy(24.dp * fit)
        Row(Modifier.fillMaxSize()) {
            if (wide) Brand(shopName, now, Modifier.weight(1f).fillMaxHeight().padding(64.dp))
            Column(
                Modifier.then(if (wide) Modifier.width(560.dp) else Modifier.weight(1f)).fillMaxHeight().padding(horizontal = 16.dp, vertical = 24.dp * fit),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = gap,
            ) {
                if (!wide) MekhaMark(MaterialTheme.colorScheme.primary, Modifier.size(56.dp * fit.coerceAtLeast(0.75f)))
                if (switch && group != null) GroupSwitch(groups, group, onGroup)
                FitText(title, style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onSurface, minFontSize = 18.sp, textAlign = TextAlign.Center)
                if (picking != null) {
                    StaffGrid(picking, onPick, Modifier.weight(1f))
                } else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    // The keys take the height left under the header: name, dots, hint and the gaps between keys
                    // keep their size, the keys and the gaps between rows share the rest. Scrolls only below half size.
                    val named = chosen?.takeIf { groups.isNotEmpty() }
                    val rows = listOf(named != null, true, true, hint != null).count { it }
                    val fixed = (if (named != null) 48.dp else 0.dp) + 20.dp + (if (hint != null) 40.dp else 0.dp)
                    val keyFit = minOf(
                        (maxHeight - fixed - KEY_ROW_GAPS * fit) / (KEY * 4 + 24.dp * (rows - 1)),
                        (maxWidth - KEY_COLUMN_GAPS * fit) / (KEY * 3),
                    ).coerceIn(0.5f, 1f)
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(24.dp * keyFit),
                    ) {
                        if (named != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(named.name, Modifier.testTag("chosen-name"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            if (onChangePerson != null) TextAction(MekhaIcons.users, "เปลี่ยนคน", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("change-person"), onClick = onChangePerson)
                        }
                        // As wide as the keys, so the dots line up with the outer columns.
                        Row(Modifier.width(KEY * 3 * keyFit + KEY_COLUMN_GAPS * fit).offset(x = shake.value.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            repeat(PIN_LENGTH) { i ->
                                val on = i < pin.length
                                Box(
                                    Modifier.size(20.dp).border(2.dp, if (on) MaterialTheme.colorScheme.onSurface else Mekha.colors.inkFaint, CircleShape)
                                        .then(if (on) Modifier.background(MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
                                )
                            }
                        }
                        Keypad(keyFit, fit, ::press)
                        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = Mekha.colors.inkFaint, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun Brand(shopName: String, now: BangkokNow, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            Text(now.dayLabel, style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
            Text(now.time, style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 8.dp))
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(shopName, style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(8.dp).background(Mekha.colors.success, CircleShape))
                    Text("บันทึกในเครื่อง", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
                }
            }
        }
        Column {
            MekhaMark(MaterialTheme.colorScheme.primary, Modifier.size(88.dp))
            Text(
                "Mekha",
                fontFamily = DisplayFamily(),
                fontWeight = FontWeight.SemiBold,
                fontSize = 88.sp,
                lineHeight = 84.sp,
                letterSpacing = (-0.03).em,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text("เมฆา · ขายหน้าร้าน ไม่ต้องพึ่งอินเทอร์เน็ต", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GroupSwitch(groups: List<Role>, group: Role, onGroup: (Role) -> Unit) {
    Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        groups.forEach { r ->
            val selected = r == group
            Box(
                Modifier.heightIn(min = 44.dp)
                    .clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape)
                    .clickable { onGroup(r) }
                    .testTag(if (r == Role.OWNER) "group-owner" else "group-staff")
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (r == Role.OWNER) "เจ้าของร้าน" else "พนักงาน",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Names as cards that scroll down, so a long staff list stays easy to scan. */
@Composable
private fun StaffGrid(people: List<StaffMember>, onPick: (StaffMember) -> Unit, modifier: Modifier) {
    LazyVerticalGrid(
        GridCells.Adaptive(140.dp),
        modifier.widthIn(max = 520.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(people, key = { it.id }) { p ->
            Box(
                Modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp))
                    .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                    .clickable { onPick(p) }
                    .testTag("staff-card-${p.name}")
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                FitText(p.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, minFontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Three 96dp keys a row with two 32dp gaps; four rows with three 20dp gaps. Keys and gaps scale separately. */
private val KEY = 96.dp
private val KEY_COLUMN_GAPS = 32.dp * 2
private val KEY_ROW_GAPS = 20.dp * 3

@Composable
private fun Keypad(fit: Float, gapFit: Float, press: (String) -> Unit) {
    val keySize = KEY * fit
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "⌫"))
    Column(verticalArrangement = Arrangement.spacedBy(20.dp * gapFit)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp * gapFit)) {
                row.forEach { key ->
                    when (key) {
                        "" -> Spacer(Modifier.size(keySize))
                        "⌫" -> Box(Modifier.size(keySize).clip(CircleShape).clickable { press(key) }, contentAlignment = Alignment.Center) {
                            Icon(MekhaIcons.backspace, "ลบ", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                        }
                        else -> Box(
                            Modifier.size(keySize).clip(CircleShape).border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable { press(key) },
                            contentAlignment = Alignment.Center,
                        ) {
                            FitText(
                                key,
                                style = TextStyle(fontFamily = DisplayFamily(), fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxFontSize = (36f * fit).coerceIn(20f, 36f).sp,
                                minFontSize = 16.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}
