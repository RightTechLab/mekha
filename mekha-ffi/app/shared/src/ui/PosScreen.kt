package com.mekha.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import com.mekha.app.MenuPhoto
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.graphicsLayer
import com.mekha.ffi.BillView
import com.mekha.app.ui.theme.DisplayFamily
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.CartLineView
import com.mekha.ffi.CartView
import com.mekha.ffi.MekhaException
import com.mekha.ffi.MenuItem
import com.mekha.ffi.OptionGroup
import com.mekha.ffi.Role
import com.mekha.ffi.Shop
import com.mekha.ffi.parseBaht
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** The till: which cart is shown, what the keypad holds, and the menu it sells. */
class Till(private val shop: Shop, initialTableId: String? = null, private val onTableChange: (String?) -> Unit = {}) {
    val tablesOn = shop.settings().tablesEnabled
    var tables by mutableStateOf(if (tablesOn) shop.tables() else emptyList())
    var tableId by mutableStateOf(initialTableId?.takeIf { id -> tablesOn && tables.any { it.id == id } })
    var cart by mutableStateOf(shop.cart(tableId))
    val openBills = shop.openBills()
    var menus by mutableStateOf(shop.menusOnSale())
    var keypad by mutableStateOf(false)
    var amount by mutableStateOf("")
    var note by mutableStateOf("")
    var category by mutableStateOf<String?>(null)
    var choosing by mutableStateOf<Pair<MenuItem, List<OptionGroup>>?>(null)
    var expanded by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)

    val tableName: String get() = tables.firstOrNull { it.id == tableId }?.name ?: "ไม่มีโต๊ะ"
    val categories: List<String> get() = menus.mapNotNull { it.category }.distinct()
    /** Typed into the search field; a search looks through every category. */
    var query by mutableStateOf<String?>(null)
    val shown: List<MenuItem> get() = query?.trim()?.takeIf { it.isNotEmpty() }?.let { q -> menus.filter { it.name.contains(q, ignoreCase = true) } }
        ?: menus.filter { category == null || it.category == category }

    private fun run(block: () -> CartView) {
        error = try { cart = block(); null } catch (e: MekhaException) { e.text }
    }

    fun switchTable(id: String?) {
        tableId = id
        onTableChange(id)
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
internal fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = Color.Unspecified,
    maxFontSize: TextUnit = if (style.fontSize.isSpecified) style.fontSize else 16.sp,
    minFontSize: TextUnit = 12.sp,
    textAlign: TextAlign = style.textAlign,
) {
    val resolvedColor = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } }
    val minSize = if (minFontSize.value <= maxFontSize.value) minFontSize else maxFontSize
    BasicText(
        text = text,
        modifier = modifier,
        style = style.copy(
            color = resolvedColor,
            lineHeight = TextUnit.Unspecified,
            textAlign = textAlign,
        ),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        autoSize = TextAutoSize.StepBased(
            minFontSize = minSize,
            maxFontSize = maxFontSize,
            stepSize = 1.sp,
        ),
    )
}

@Composable
fun PosScreen(
    shop: Shop,
    role: Role = Role.OWNER,
    initialTableId: String? = null,
    onTableChange: (String?) -> Unit = {},
    onLock: () -> Unit = {},
    onPay: (orderId: String) -> Unit,
) {
    val t = remember { Till(shop, initialTableId, onTableChange) }
    var picking by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf(false) }
    var cartOpen by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth < PhoneWidth) {
            // Design M01: one column, the cart folded into a bar above the nav.
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MekhaMark(MaterialTheme.colorScheme.primary, Modifier.size(32.dp))
                    Text("ขาย", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (t.tablesOn) OutlineButton(MekhaIcons.table, t.tableName, Modifier.heightIn(min = 44.dp).testTag("table-chip")) { picking = true }
                    if (role == Role.CASHIER) {
                        if (t.tablesOn) {
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                                    .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                                    .clickable(onClick = onLock).testTag("lock-app"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(MekhaIcons.logout, "ออกจากระบบ", tint = MaterialTheme.colorScheme.onSurface)
                            }
                        } else {
                            OutlineButton(MekhaIcons.logout, "ออกจากระบบ", Modifier.heightIn(min = 44.dp).testTag("lock-app"), onClick = onLock)
                        }
                    }
                }
                Segmented(listOf(MekhaIcons.pos to "กรอกยอด", MekhaIcons.menu to "เลือกเมนู"), if (t.keypad) 0 else 1, Modifier.fillMaxWidth()) { t.keypad = it == 0 }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { if (t.keypad) Keypad(t, compact = true) else MenuGrid(t, columns = GridCells.Fixed(2)) }
                CartBar(t, onOpen = { cartOpen = true }, onListBills = { listing = true }, onPay = onPay)
            }
        } else {
            val cartWidth = if (maxWidth < 1000.dp) 360.dp else 440.dp
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Segmented(listOf(MekhaIcons.pos to "กรอกยอด", MekhaIcons.menu to "เลือกเมนู"), if (t.keypad) 0 else 1) { t.keypad = it == 0 }
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.size(8.dp).background(Mekha.colors.success, CircleShape))
                        Text("  บันทึกในเครื่อง", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
                    }
                    if (t.keypad) Keypad(t, compact = false) else MenuGrid(t, columns = GridCells.Adaptive(150.dp))
                }
                CartPanel(t, Modifier.width(cartWidth).fillMaxHeight(), onPickTable = { picking = true }, onListBills = { listing = true }, onPay = onPay)
            }
        }
    }
    if (cartOpen) Sheet(onDismiss = { cartOpen = false }) {
        CartPanel(t, Modifier.fillMaxSize(), onPickTable = { picking = true }, onListBills = { listing = true }, onPay = { cartOpen = false; onPay(it) })
    }
    if (picking) TablePicker(t, onDismiss = { picking = false }, onResume = onPay)
    if (listing) OpenBills(t.openBills, onDismiss = { listing = false }, onResume = onPay)
    t.choosing?.let { (menu, groups) -> AddToCart(menu, groups, t.error, onDismiss = { t.choosing = null; t.error = null }) { ids, qty, note -> t.add(menu, ids, qty, note) } }
}

/** Phone: what is in the cart, a way to open it, and the pay button, always above the nav. */
@Composable
private fun CartBar(t: Till, onOpen: () -> Unit, onListBills: () -> Unit, onPay: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).padding(horizontal = 4.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (t.openBills.isNotEmpty()) OpenBillsBanner(t, Modifier, onListBills)
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onOpen).padding(horizontal = 12.dp, vertical = 6.dp).testTag("cart-bar"), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.defaultMinSize(minWidth = 28.dp, minHeight = 28.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
                Text("${t.cart.units}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary, maxLines = 1, softWrap = false)
            }
            Text("  ตะกร้า · ดูรายการ", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(MekhaIcons.down, null, Modifier.graphicsLayer(rotationZ = 180f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        t.error?.let { if (t.choosing == null) Text(it, Modifier.padding(horizontal = 12.dp), color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
        PayButton(t, 64.dp, onPay)
    }
}

/** A sheet that rises from the bottom and covers most of a phone screen. */
@Composable
internal fun Sheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val offsetY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissPx = with(density) { 120.dp.toPx() }
    val flingPx = with(density) { 800.dp.toPx() }
    var sheetHeight by remember { mutableStateOf(0f) }
    var dismissing by remember { mutableStateOf(false) }

    fun dragBy(delta: Float) {
        if (dismissing) return
        val next = (offsetY.value + delta).coerceAtLeast(0f)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetY.snapTo(next) }
    }

    fun settle(velocityY: Float) {
        if (dismissing) return
        if (offsetY.value > dismissPx || (offsetY.value > 0f && velocityY > flingPx)) {
            dismissing = true
            scope.launch {
                offsetY.animateTo(sheetHeight.coerceAtLeast(dismissPx * 2))
                currentOnDismiss()
            }
        } else if (offsetY.value > 0f) {
            scope.launch { offsetY.animateTo(0f) }
        }
    }

    val nestedScrollConnection = remember(dismissPx, flingPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (dismissing) return available
                if (offsetY.value > 0f && available.y < 0f) {
                    val next = (offsetY.value + available.y).coerceAtLeast(0f)
                    val consumed = next - offsetY.value
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetY.snapTo(next) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (dismissing) return available
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    dragBy(available.y)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (offsetY.value > 0f) {
                    settle(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (offsetY.value > 0f) {
                    settle(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    AppDialog(onDismiss) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(SafeArea.only(WindowInsetsSides.Top))) {
            Box(Modifier.fillMaxWidth().height(56.dp).clickable(onClick = onDismiss).testTag("close-sheet"))
            Column(
                Modifier.fillMaxWidth().weight(1f)
                    .onSizeChanged { sheetHeight = it.height.toFloat() }
                    .graphicsLayer { translationY = offsetY.value }
                    .nestedScroll(nestedScrollConnection)
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { delta -> dragBy(delta) },
                        onDragStopped = { velocity -> settle(velocity) },
                    )
                    .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .windowInsetsPadding(SafeArea.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
            ) {
                Box(
                    Modifier.fillMaxWidth().height(32.dp).testTag("sheet-handle")
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { delta -> dragBy(delta) },
                            onDragStopped = { velocity -> settle(velocity) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.width(40.dp).height(4.dp).background(MaterialTheme.colorScheme.outline, CircleShape))
                }
                content()
            }
        }
    }
}

@Composable
internal fun Segmented(items: List<Pair<androidx.compose.ui.graphics.vector.ImageVector, String>>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val fill = modifier != Modifier
    Row(modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape).padding(4.dp)) {
        items.forEachIndexed { i, (icon, label) ->
            val on = i == selected
            Row(
                (if (fill) Modifier.weight(1f) else Modifier).heightIn(min = 44.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, CircleShape).clickable { onSelect(i) }.padding(horizontal = if (fill) 10.dp else 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                Icon(icon, null, tint = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                FitText(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    minFontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun Keypad(t: Till, compact: Boolean) {
    val gap = if (compact) 8.dp else 12.dp
    var top by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    // The keys take the height the amount and note leave, between a size a finger can hit and their full size.
    // A phone too short even for that scrolls instead of squeezing them.
    BoxWithConstraints(Modifier.fillMaxHeight()) {
    val keyHeight = ((maxHeight - top - gap * 4) / 4).coerceIn(48.dp, if (compact) 60.dp else 88.dp)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(gap)) {
        Column(Modifier.onSizeChanged { top = with(density) { it.height.toDp() } }, verticalArrangement = Arrangement.spacedBy(gap)) {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(16.dp)).padding(horizontal = if (compact) 16.dp else 24.dp, vertical = if (compact) 12.dp else 16.dp)) {
                if (!compact) Row { Label("ยอดที่กรอก"); Spacer(Modifier.weight(1f)); Label("THB") }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (compact) Text("ยอดที่กรอก", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint, maxLines = 1, softWrap = false)
                    FitText(
                        "฿" + (t.amount.ifEmpty { "0" }),
                        Modifier.weight(1f).testTag("keypad-amount"),
                        style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxFontSize = if (compact) 36.sp else 48.sp,
                        minFontSize = 18.sp,
                        textAlign = TextAlign.End,
                    )
                }
            }
            Field("โน้ต", t.note, Modifier.fillMaxWidth(), tag = "keypad-note", inlineLabel = compact) { t.note = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(gap)) {
                listOf(listOf("7", "8", "9"), listOf("4", "5", "6"), listOf("1", "2", "3"), listOf("00", "0", ".")).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { key -> Key(key, compact, Modifier.weight(1f).height(keyHeight)) { if (key == "00") { t.press("0"); t.press("0") } else t.press(key) } }
                    }
                }
            }
            Column(Modifier.weight(1.3f), verticalArrangement = Arrangement.spacedBy(gap)) {
                Box(Modifier.fillMaxWidth().height(keyHeight).border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable { t.press("⌫") }, contentAlignment = Alignment.Center) {
                    Icon(MekhaIcons.backspace, "ลบตัวเลข", tint = MaterialTheme.colorScheme.onSurface)
                }
                Box(Modifier.fillMaxWidth().height(keyHeight).border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable { t.amount = "" }.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                    FitText(
                        "ล้าง",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxFontSize = 18.sp,
                        minFontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                }
                Column(
                    Modifier.fillMaxWidth().height(keyHeight * 2 + gap).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp))
                        .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable { t.addAmount() }.padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(MekhaIcons.plus, null, Modifier.size(if (compact) 20.dp else 24.dp), tint = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "เพิ่มลงตะกร้า",
                        style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun Key(key: String, compact: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        FitText(
            key,
            style = TextStyle(fontFamily = DisplayFamily(), fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            maxFontSize = if (compact) 28.sp else 36.sp,
            minFontSize = 16.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun MenuGrid(t: Till, columns: GridCells) {
    val q = t.query
    if (q != null) Row(verticalAlignment = Alignment.CenterVertically) {
        Field("ค้นหาเมนู", q, Modifier.weight(1f), tag = "search-field") { t.query = it }
        Box(Modifier.padding(start = 8.dp).size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).clickable { t.query = null }.testTag("search-close"), contentAlignment = Alignment.Center) {
            Icon(MekhaIcons.x, "ปิดการค้นหา", tint = MaterialTheme.colorScheme.onSurface)
        }
    } else Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("ทั้งหมด", t.category == null) { t.category = null }
            t.categories.forEach { c -> Pill(c, t.category == c) { t.category = c } }
        }
        Box(Modifier.padding(start = 8.dp).size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape).border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape).clickable { t.query = "" }.testTag("search"), contentAlignment = Alignment.Center) {
            Icon(MekhaIcons.search, "ค้นหาเมนู", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (t.menus.isEmpty()) {
        Empty("ยังไม่มีเมนูที่เปิดขาย เพิ่มเมนูได้ที่แท็บ เมนู หรือใช้ กรอกยอด")
        return
    }
    if (t.shown.isEmpty()) Empty("ไม่พบเมนูที่มีคำว่า \"${t.query?.trim()}\"")
    LazyVerticalGrid(columns, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items(t.shown, key = { it.id }) { menu ->
            val count = t.units(menu.id)
            Box {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).clickable { t.tap(menu) }.testTag("menu-${menu.name}")) {
                    MenuPhoto(
                        menu.imagePath,
                        Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        44.dp,
                        "photo-${menu.name}",
                    )
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            menu.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            minLines = 2,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FitText(
                            baht(menu.priceSatang),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxFontSize = 18.sp,
                            minFontSize = 13.sp,
                        )
                    }
                }
                if (count > 0) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).defaultMinSize(minWidth = 32.dp, minHeight = 32.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
                    Text("$count", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun OpenBillsBanner(t: Till, modifier: Modifier, onListBills: () -> Unit) {
    Row(
        modifier.fillMaxWidth().background(Mekha.colors.pendingSoft, RoundedCornerShape(12.dp))
            .clickable(onClick = onListBills).padding(horizontal = 16.dp, vertical = 12.dp).testTag("open-bills"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MekhaIcons.clock, null, Modifier.size(18.dp), tint = Mekha.colors.pending)
        Text("  ค้างจ่าย ${t.openBills.size} บิล", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = Mekha.colors.pending)
        Text("เก็บต่อ", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.pending)
        Icon(MekhaIcons.right, null, Modifier.size(18.dp), tint = Mekha.colors.pending)
    }
}

@Composable
private fun PayButton(t: Till, height: androidx.compose.ui.unit.Dp, onPay: (String) -> Unit) {
    val enabled = t.cart.lines.isNotEmpty()
    Row(
        Modifier.fillMaxWidth().heightIn(min = height).background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled) { onPay(t.cart.orderId) }.padding(horizontal = 20.dp, vertical = 8.dp).testTag("pay"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val ink = if (enabled) MaterialTheme.colorScheme.onPrimary else Mekha.colors.inkDisabled
        FitText("ชำระเงิน", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = ink, minFontSize = 14.sp)
        FitText(
            baht(t.cart.subtotalSatang, decimals = true),
            style = MaterialTheme.typography.displaySmall,
            color = ink,
            maxFontSize = if (height < 72.dp) 26.sp else 30.sp,
            minFontSize = 16.sp,
        )
    }
}

@Composable
private fun CartPanel(t: Till, modifier: Modifier, onPickTable: () -> Unit, onListBills: () -> Unit, onPay: (String) -> Unit) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ตะกร้า", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("  ${t.cart.units} รายการ", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
            Spacer(Modifier.weight(1f))
            if (t.tablesOn) OutlineButton(MekhaIcons.table, t.tableName, Modifier.testTag("table-chip")) { onPickTable() }
        }
        if (t.openBills.isNotEmpty()) OpenBillsBanner(t, Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp), onListBills)
        LazyColumn(Modifier.weight(1f).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (t.cart.lines.isEmpty()) item { Empty("ยังไม่มีรายการ แตะเมนูหรือกรอกยอดเพื่อเริ่มบิล") }
            items(t.cart.lines, key = { it.id }) { line -> CartRow(line, expanded = t.expanded == line.id, onTap = { t.expanded = if (t.expanded == line.id) null else line.id }) { t.setQuantity(line, it) } }
        }
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            t.error?.let { if (t.choosing == null) Text(it, color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
            Row { Text("ยอดรวม", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(baht(t.cart.subtotalSatang, decimals = true), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface) }
            Row { Text("ส่วนลด · ค่าบริการ · VAT", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("คิดตอนชำระ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            PayButton(t, 80.dp, onPay)
        }
    }
}

/** Bills whose payment started and did not finish, so the cashier can collect the rest. */
@Composable
private fun OpenBills(bills: List<BillView>, onDismiss: () -> Unit, onResume: (String) -> Unit) {
    AppDialog(onDismiss) {
        Column(Modifier.dialog(480.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun TablePicker(t: Till, onDismiss: () -> Unit, onResume: (String) -> Unit) {
    AppDialog(onDismiss) {
        Column(Modifier.dialog(420.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        else if (table.hasDraft) Text("มีรายการในตะกร้า", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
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
    AppDialog(onDismiss) {
        BoxWithConstraints(Modifier.dialog(720.dp).windowInsetsPadding(SafeArea)) {
            val narrow = maxWidth < 520.dp
            val cols = when { maxWidth < 460.dp -> 1; maxWidth < 620.dp -> 2; else -> 3 }
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(if (narrow) 20.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Thumb(menu.imagePath)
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
                        g.items.chunked(cols).forEach { row ->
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
                                        Text(o.name, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("+${baht(o.priceDeltaSatang)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                                    }
                                }
                                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    Field("โน้ต", note, Modifier.fillMaxWidth(), tag = "line-note") { note = it }
                }
                error?.let { Text(it, color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
                val stepper: @Composable () -> Unit = {
                    Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        StepCircle(MekhaIcons.minus, "ลดจำนวน") { quantity = (quantity - 1).coerceAtLeast(1) }
                        Text("$quantity", Modifier.width(48.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                        StepCircle(MekhaIcons.plus, "เพิ่มจำนวน") { quantity += 1 }
                    }
                }
                val addButton: @Composable (Modifier) -> Unit = { mod ->
                    Row(
                        mod.background(if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp))
                            .clickable(enabled = ready) { onAdd(chosen.values.flatten(), quantity, note) }.padding(horizontal = if (narrow) 20.dp else 32.dp).testTag("add-to-cart"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val ink = if (ready) MaterialTheme.colorScheme.onPrimary else Mekha.colors.inkDisabled
                        Text("เพิ่มลงตะกร้า", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 1, softWrap = false)
                        Text(baht((menu.priceSatang + delta) * quantity), style = MaterialTheme.typography.displaySmall.copy(fontSize = 30.sp), color = ink, maxLines = 1, softWrap = false)
                    }
                }
                if (narrow) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("จำนวน", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            stepper()
                        }
                        addButton(Modifier.fillMaxWidth().height(64.dp))
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        stepper()
                        Spacer(Modifier.weight(1f))
                        addButton(Modifier.width(380.dp).height(80.dp))
                    }
                }
            }
        }
    }
}
