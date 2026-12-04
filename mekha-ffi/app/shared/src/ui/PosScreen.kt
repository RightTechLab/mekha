package com.mekha.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.style.TextOverflow
import com.mekha.ffi.BillView
import androidx.compose.ui.window.DialogProperties
import com.mekha.app.ui.theme.DisplayFamily
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.CartLineView
import com.mekha.ffi.CartView
import com.mekha.ffi.MekhaException
import com.mekha.ffi.MenuItem
import com.mekha.ffi.OptionGroup
import com.mekha.ffi.Shop
import com.mekha.ffi.parseBaht

/** The till: which cart is shown, what the keypad holds, and the menu it sells. */
class Till(private val shop: Shop) {
    val tablesOn = shop.settings().tablesEnabled
    var tables by mutableStateOf(if (tablesOn) shop.tables() else emptyList())
    var tableId by mutableStateOf<String?>(null)
    var cart by mutableStateOf(shop.cart(null))
    val openBills = shop.openBills()
    var menus by mutableStateOf(shop.menusOnSale())
    var keypad by mutableStateOf(false)
    var amount by mutableStateOf("")
    var note by mutableStateOf("")
    var category by mutableStateOf<String?>(null)
    var choosing by mutableStateOf<Pair<MenuItem, List<OptionGroup>>?>(null)
    var expanded by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)

    val categories: List<String> get() = menus.mapNotNull { it.category }.distinct()
    val shown: List<MenuItem> get() = menus.filter { category == null || it.category == category }

    private fun run(block: () -> CartView) {
        error = try { cart = block(); null } catch (e: MekhaException) { e.text }
    }

    fun switchTable(id: String?) {
        tableId = id
        cart = shop.cart(id)
        tables = shop.tables()
    }

    fun tap(menu: MenuItem) {
        val groups = shop.menuOptions(menu.id)
        if (groups.isEmpty()) run { shop.addMenuToCart(cart.orderId, menu.id, emptyList(), 1u, null) } else choosing = menu to groups
    }

    fun add(menu: MenuItem, optionIds: List<String>, quantity: Int, note: String) {
        run { shop.addMenuToCart(cart.orderId, menu.id, optionIds, quantity.toUInt(), note.ifBlank { null }) }
        if (error == null) choosing = null
    }

    fun press(key: String) {
        amount = when (key) {
            "⌫" -> amount.dropLast(1)
            "." -> if ('.' in amount) amount else amount.ifEmpty { "0" } + "."
            else -> {
                val next = amount + key
                val decimals = next.substringAfter('.', "")
                if ('.' in next && decimals.length > 2 || next.substringBefore('.').length > 7) amount else next.trimStart('0').ifEmpty { "0" }.let { if (it.startsWith(".")) "0$it" else it }
            }
        }
    }

    fun addAmount() {
        val satang = parseBaht(amount) ?: return
        if (satang <= 0) return
        run { shop.addAmountToCart(cart.orderId, satang, note.ifBlank { null }) }
        if (error == null) { amount = ""; note = "" }
    }

    fun setQuantity(line: CartLineView, quantity: Int) = run { shop.setCartQuantity(cart.orderId, line.id, quantity.coerceAtLeast(0).toUInt()) }

    fun units(menuId: String): Int = cart.lines.filter { it.menuId == menuId }.sumOf { it.quantity.toInt() }
}

@Composable
fun PosScreen(shop: Shop, onPay: (orderId: String) -> Unit) {
    val t = remember { Till(shop) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cartWidth = if (maxWidth < 1000.dp) 360.dp else 440.dp
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Segmented(listOf(MekhaIcons.pos to "กรอกยอด", MekhaIcons.menu to "เลือกเมนู"), if (t.keypad) 0 else 1) { t.keypad = it == 0 }
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(8.dp).background(Mekha.colors.success, CircleShape))
                    Text("  บันทึกในเครื่อง", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
                }
                if (t.keypad) Keypad(t) else MenuGrid(t)
            }
            CartPanel(t, Modifier.width(cartWidth).fillMaxHeight(), onPay)
        }
    }
    t.choosing?.let { (menu, groups) -> AddToCart(menu, groups, t.error, onDismiss = { t.choosing = null; t.error = null }) { ids, qty, note -> t.add(menu, ids, qty, note) } }
}

@Composable
internal fun Segmented(items: List<Pair<androidx.compose.ui.graphics.vector.ImageVector, String>>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape).padding(4.dp)) {
        items.forEachIndexed { i, (icon, label) ->
            val on = i == selected
            Row(
                Modifier.height(48.dp).background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, CircleShape).clickable { onSelect(i) }.padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(icon, null, tint = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Keypad(t: Till) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(16.dp)).padding(horizontal = 24.dp, vertical = 16.dp)) {
            Row { Label("ยอดที่กรอก"); Spacer(Modifier.weight(1f)); Label("THB") }
            Text(
                "฿" + (t.amount.ifEmpty { "0" }),
                Modifier.fillMaxWidth().testTag("keypad-amount"),
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End,
            )
        }
        Field("โน้ต", t.note, Modifier.fillMaxWidth(), tag = "keypad-note") { t.note = it }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(listOf("7", "8", "9"), listOf("4", "5", "6"), listOf("1", "2", "3"), listOf("00", "0", ".")).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { key -> Key(key, Modifier.weight(1f)) { if (key == "00") { t.press("0"); t.press("0") } else t.press(key) } }
                    }
                }
            }
            Column(Modifier.weight(1.3f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth().height(88.dp).border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable { t.press("⌫") }, contentAlignment = Alignment.Center) {
                    Icon(MekhaIcons.backspace, "ลบตัวเลข", tint = MaterialTheme.colorScheme.onSurface)
                }
                Box(Modifier.fillMaxWidth().height(88.dp).border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable { t.amount = "" }, contentAlignment = Alignment.Center) {
                    Text("ล้าง", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(
                    Modifier.fillMaxWidth().height(188.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp))
                        .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable { t.addAmount() },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(MekhaIcons.plus, null, tint = MaterialTheme.colorScheme.onSurface)
                    Text("เพิ่มลงตะกร้า", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun Key(key: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(88.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(key, fontFamily = DisplayFamily(), fontWeight = FontWeight.Medium, fontSize = 36.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun MenuGrid(t: Till) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("ทั้งหมด", t.category == null) { t.category = null }
        t.categories.forEach { c -> Pill(c, t.category == c) { t.category = c } }
    }
    if (t.menus.isEmpty()) {
        Empty("ยังไม่มีเมนูที่เปิดขาย เพิ่มเมนูได้ที่แท็บ เมนู หรือใช้ กรอกยอด")
        return
    }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items(t.shown, key = { it.id }) { menu ->
            val count = t.units(menu.id)
            Box {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).clickable { t.tap(menu) }.testTag("menu-${menu.name}")) {
                    Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)), contentAlignment = Alignment.Center) {
                        Icon(MekhaIcons.cup, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.secondary)
                    }
                    Column(Modifier.padding(16.dp)) {
                        Text(menu.name, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                        Text(baht(menu.priceSatang), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (count > 0) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(36.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Text("$count", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
    }
}

@Composable
private fun CartPanel(t: Till, modifier: Modifier, onPay: (String) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf(false) }
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ตะกร้า", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("  ${t.cart.units} รายการ", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
            Spacer(Modifier.weight(1f))
            if (t.tablesOn) {
                val name = t.tables.firstOrNull { it.id == t.tableId }?.name ?: "ไม่มีโต๊ะ"
                OutlineButton(MekhaIcons.table, name, Modifier.testTag("table-chip")) { picking = true }
            }
        }
        if (t.openBills.isNotEmpty()) {
            Row(
                Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp).fillMaxWidth().background(Mekha.colors.pendingSoft, RoundedCornerShape(12.dp))
                    .clickable { listing = true }.padding(horizontal = 16.dp, vertical = 12.dp).testTag("open-bills"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MekhaIcons.clock, null, Modifier.size(18.dp), tint = Mekha.colors.pending)
                Text("  ค้างจ่าย ${t.openBills.size} บิล", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = Mekha.colors.pending)
                Text("เก็บต่อ", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.pending)
                Icon(MekhaIcons.right, null, Modifier.size(18.dp), tint = Mekha.colors.pending)
            }
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (t.cart.lines.isEmpty()) item { Empty("ยังไม่มีรายการ แตะเมนูหรือกรอกยอดเพื่อเริ่มบิล") }
            items(t.cart.lines, key = { it.id }) { line -> CartRow(line, expanded = t.expanded == line.id, onTap = { t.expanded = if (t.expanded == line.id) null else line.id }) { t.setQuantity(line, it) } }
        }
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            t.error?.let { if (t.choosing == null) Text(it, color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
            Row { Text("ยอดรวม", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(baht(t.cart.subtotalSatang, decimals = true), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface) }
            Row { Text("ส่วนลด · ค่าบริการ · VAT", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("คิดตอนชำระ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val enabled = t.cart.lines.isNotEmpty()
            Row(
                Modifier.fillMaxWidth().height(80.dp).background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp))
                    .clickable(enabled = enabled) { onPay(t.cart.orderId) }.padding(horizontal = 32.dp).testTag("pay"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ink = if (enabled) MaterialTheme.colorScheme.onPrimary else Mekha.colors.inkDisabled
                Text("ชำระเงิน", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = ink)
                Text(baht(t.cart.subtotalSatang, decimals = true), style = MaterialTheme.typography.displaySmall.copy(fontSize = 30.sp), color = ink)
            }
        }
    }
    if (picking) TablePicker(t, onDismiss = { picking = false }, onResume = onPay)
    if (listing) OpenBills(t.openBills, onDismiss = { listing = false }, onResume = onPay)
}

/** Bills whose payment started and did not finish, so the cashier can collect the rest. */
@Composable
private fun OpenBills(bills: List<BillView>, onDismiss: () -> Unit, onResume: (String) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(480.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("บิลค้างจ่าย", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                bills.forEach { b ->
                    ListRow(selected = false, onClick = { onResume(b.orderId) }) {
                        Column(Modifier.weight(1f).testTag("open-bill")) {
                            Text(b.tableName ?: "หน้าร้าน", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(b.lines.joinToString(", ") { "${it.quantity}× ${it.name}" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("เหลือ " + baht(b.totalSatang - b.completedSatang, decimals = true), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text("จาก " + baht(b.totalSatang, decimals = true), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CartRow(line: CartLineView, expanded: Boolean, onTap: () -> Unit, onQuantity: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)).clickable(onClick = onTap).padding(16.dp)) {
        Row {
            Column(Modifier.weight(1f)) {
                Text(line.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                val detail = line.options.joinToString(" · ") { it.name + if (it.priceDeltaSatang > 0) " +${baht(it.priceDeltaSatang)}" else "" }
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                line.note?.let { Row(verticalAlignment = Alignment.CenterVertically) { Icon(MekhaIcons.note, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant); Text(" $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(baht(line.totalSatang), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                Text("${line.quantity} × ${baht(line.unitSatang)}", style = MaterialTheme.typography.labelSmall, color = Mekha.colors.inkFaint)
            }
        }
        if (expanded) Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            StepCircle(if (line.quantity.toInt() == 1) MekhaIcons.trash else MekhaIcons.minus, "ลดจำนวน ${line.name}") { onQuantity(line.quantity.toInt() - 1) }
            Text("${line.quantity}", Modifier.width(48.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            StepCircle(MekhaIcons.plus, "เพิ่มจำนวน ${line.name}") { onQuantity(line.quantity.toInt() + 1) }
        }
    }
}

@Composable
internal fun StepCircle(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun TablePicker(t: Till, onDismiss: () -> Unit, onResume: (String) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(420.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("เลือกโต๊ะ", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ListRow(selected = t.tableId == null, onClick = { t.switchTable(null); onDismiss() }) {
                    Text("ไม่มีโต๊ะ (หน้าร้าน)", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                t.tables.forEach { table ->
                    val bill = table.openOrderId
                    ListRow(selected = table.id == t.tableId, onClick = { if (bill != null) onResume(bill) else { t.switchTable(table.id); onDismiss() } }) {
                        Text(table.name, Modifier.weight(1f).testTag("table-${table.name}"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        if (bill != null) Text("ค้างจ่าย · เปิดบิล", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.pending)
                    }
                }
            }
        }
    }
}

/** Design T04: one block per option group; the add button waits until every required group has a choice. */
@Composable
private fun AddToCart(menu: MenuItem, groups: List<OptionGroup>, error: String?, onDismiss: () -> Unit, onAdd: (List<String>, Int, String) -> Unit) {
    var chosen by remember { mutableStateOf(groups.associate { it.id to emptyList<String>() }) }
    var quantity by remember { mutableStateOf(1) }
    var note by remember { mutableStateOf("") }
    val delta = groups.flatMap { g -> g.items.filter { it.id in chosen.getValue(g.id) } }.sumOf { it.priceDeltaSatang }
    val ready = groups.none { it.required && chosen.getValue(it.id).isEmpty() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(720.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumb(MekhaIcons.cup)
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    Text(menu.name, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text(baht(menu.priceSatang), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box(Modifier.size(48.dp).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) { Icon(MekhaIcons.x, "ปิด", tint = MaterialTheme.colorScheme.onSurface) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                groups.forEach { g ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(g.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "  " + (if (g.required) "บังคับ · " else "") + (if (g.multiple) "เลือกได้หลายข้อ" else "เลือก 1"),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (g.required) Mekha.colors.primaryText else Mekha.colors.inkFaint,
                        )
                    }
                    g.items.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { o ->
                                val on = o.id in chosen.getValue(g.id)
                                Row(
                                    Modifier.weight(1f).height(56.dp)
                                        .background(if (on) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(12.dp))
                                        .border(1.5.dp, if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                        .clickable {
                                            val current = chosen.getValue(g.id)
                                            chosen = chosen + (g.id to when {
                                                on -> current - o.id
                                                g.multiple -> current + o.id
                                                else -> listOf(o.id)
                                            })
                                        }
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val mark = if (g.multiple) RoundedCornerShape(4.dp) else CircleShape
                                    Box(Modifier.size(22.dp).then(if (on) Modifier.background(MaterialTheme.colorScheme.primaryContainer, mark) else Modifier.border(2.dp, Mekha.colors.inkFaint, mark)), contentAlignment = Alignment.Center) {
                                        if (on) Icon(MekhaIcons.check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                    }
                                    Text(o.name, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                                    Text("+${baht(o.priceDeltaSatang)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                Field("โน้ต", note, Modifier.fillMaxWidth(), tag = "line-note") { note = it }
            }
            error?.let { Text(it, color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    StepCircle(MekhaIcons.minus, "ลดจำนวน") { quantity = (quantity - 1).coerceAtLeast(1) }
                    Text("$quantity", Modifier.width(48.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    StepCircle(MekhaIcons.plus, "เพิ่มจำนวน") { quantity += 1 }
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.width(380.dp).height(80.dp).background(if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp))
                        .clickable(enabled = ready) { onAdd(chosen.values.flatten(), quantity, note) }.padding(horizontal = 32.dp).testTag("add-to-cart"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ink = if (ready) MaterialTheme.colorScheme.onPrimary else Mekha.colors.inkDisabled
                    Text("เพิ่มลงตะกร้า", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = ink)
                    Text(baht((menu.priceSatang + delta) * quantity), style = MaterialTheme.typography.displaySmall.copy(fontSize = 30.sp), color = ink)
                }
            }
        }
    }
}
