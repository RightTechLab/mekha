package com.mekha.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.key
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.mekha.app.shrinkPhoto
import com.mekha.app.photoUrl
import com.mekha.app.LocalFiles
import androidx.compose.ui.draw.clip
import com.mekha.app.MenuPhoto
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.Category
import com.mekha.ffi.MekhaException
import com.mekha.ffi.MenuItem
import com.mekha.ffi.OptionChoice
import com.mekha.ffi.OptionGroup
import com.mekha.ffi.Shop
import com.mekha.ffi.parseBaht
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
fun newId(): String = Uuid.random().toString()

fun baht(satang: Long, decimals: Boolean = false): String {
    val whole = (satang / 100).toString().reversed().chunked(3).joinToString(",").reversed()
    val cents = (satang % 100).toString().padStart(2, '0')
    return if (decimals || cents != "00") "฿$whole.$cents" else "฿$whole"
}

/** A menu being edited. Prices stay text until saved, so a half-typed "69." is not lost. */
data class MenuDraft(
    val id: String,
    val isNew: Boolean,
    val name: String,
    val price: String,
    val category: String?,
    val available: Boolean,
    val sortOrder: Long,
    val imagePath: String?,
    val groups: List<OptionGroup>,
)

/** The menu manager's state, read from and written to the shop. */
class MenuManager(private val shop: Shop) {
    var categories by mutableStateOf(shop.categories())
    var menus by mutableStateOf(shop.menus())
    var selected by mutableStateOf(categories.firstOrNull()?.name)
    var draft by mutableStateOf<MenuDraft?>(null)
    var message by mutableStateOf<String?>(null)

    val shown: List<MenuItem> get() = menus.filter { it.category == selected }

    private fun reload() {
        categories = shop.categories()
        menus = shop.menus()
    }

    fun open(m: MenuItem) {
        draft = MenuDraft(m.id, false, m.name, (m.priceSatang / 100.0).toString().removeSuffix(".0"), m.category, m.available, m.sortOrder, m.imagePath, shop.menuOptions(m.id))
        message = null
    }

    fun newMenu() {
        draft = MenuDraft(newId(), true, "", "", selected, true, (shown.maxOfOrNull { it.sortOrder } ?: -1) + 1, null, emptyList())
        message = null
    }

    fun save() {
        val d = draft ?: return
        val price = parseBaht(d.price) ?: return run { message = "ราคาไม่ถูกต้อง" }
        try {
            shop.saveMenu(MenuItem(d.id, d.name, price, d.category, d.imagePath, d.available, d.sortOrder), d.groups)
            reload()
            selected = d.category
            open(menus.first { it.id == d.id })
            message = "บันทึกแล้ว"
        } catch (e: MekhaException) {
            message = e.text
        }
    }

    fun reorder(order: List<Category>) {
        try { shop.reorderCategories(order.map { it.id }) } catch (e: MekhaException) { message = e.text }
        reload()
    }

    fun setAvailable(m: MenuItem, on: Boolean) {
        shop.setAvailable(m.id, on)
        reload()
        if (draft?.id == m.id) draft = draft?.copy(available = on)
    }

    fun delete() {
        val d = draft ?: return
        if (!d.isNew) shop.archiveMenu(d.id)
        draft = null
        reload()
    }

    fun addCategory(name: String): String? = try {
        shop.saveCategory(Category(newId(), name.trim(), null, (categories.maxOfOrNull { it.sortOrder } ?: -1) + 1))
        reload()
        selected = name.trim()
        message = null
        null
    } catch (e: MekhaException) {
        val text = if (e.text.contains("already exists", ignoreCase = true)) "มีหมวดหมู่นี้อยู่แล้ว" else e.text
        message = text
        text
    }
}

@Composable
fun MenuScreen(shop: Shop) {
    val m = remember { MenuManager(shop) }
    var addingCategory by remember { mutableStateOf(false) }
    var editingGroup by remember { mutableStateOf<OptionGroup?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var phoneLayout by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    phoneLayout = maxWidth < PhoneWidth
    val compact = maxWidth < 1100.dp
    // Phone: categories as pills over one list; the form opens in a sheet.
    if (maxWidth < PhoneWidth) Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("จัดการเมนู", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            OutlineButton(MekhaIcons.plus, "เมนูใหม่", Modifier.height(48.dp), enabled = m.selected != null) { m.newMenu() }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            m.categories.forEach { c -> Pill(c.name, c.name == m.selected) { m.selected = c.name; m.draft = null } }
            Pill("+ เพิ่มหมวด", false) { addingCategory = true }
        }
        if (m.draft == null) m.message?.let { Text(it, Modifier.testTag("menu-message"), style = MaterialTheme.typography.bodyMedium, color = if (it == "บันทึกแล้ว") Mekha.colors.success else Mekha.colors.error) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (m.categories.isEmpty()) Empty("เพิ่มหมวดก่อน แล้วค่อยเพิ่มเมนูในหมวดนั้น")
            else if (m.shown.isEmpty()) Empty("หมวดนี้ยังไม่มีเมนู")
            MenuRows(m, compact = true)
        }
    } else Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("จัดการเมนู", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("  ${m.menus.size} เมนู · ${m.categories.size} หมวด", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
            Spacer(Modifier.weight(1f))
            if (m.draft == null) m.message?.let { Text(it, Modifier.padding(end = 16.dp).testTag("menu-message"), style = MaterialTheme.typography.bodyMedium, color = if (it == "บันทึกแล้ว") Mekha.colors.success else Mekha.colors.error) }
            OutlineButton(MekhaIcons.plus, "เมนูใหม่", enabled = m.selected != null) { m.newMenu() }
        }
        Row(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Panel(Modifier.width(if (compact) 180.dp else 220.dp)) {
                PanelHeader("หมวดหมู่", null)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CategoryRows(m)
                    TextAction(MekhaIcons.plus, "เพิ่มหมวด") { addingCategory = true }
                }
            }
            Panel(Modifier.weight(1f)) {
                PanelHeader("${m.selected ?: "ยังไม่มีหมวด"} · ${m.shown.size} เมนู", "ขาย")
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (m.categories.isEmpty()) Empty("เพิ่มหมวดก่อน แล้วค่อยเพิ่มเมนูในหมวดนั้น")
                    else if (m.shown.isEmpty()) Empty("หมวดนี้ยังไม่มีเมนู")
                    MenuRows(m, compact)
                }
            }
            Panel(Modifier.width(if (compact) 360.dp else 440.dp)) {
                val d = m.draft
                if (d == null) {
                    Empty("เลือกเมนูเพื่อแก้ไข หรือกด เมนูใหม่")
                } else {
                    Form(d, m, onEditGroup = { editingGroup = it }, onDelete = { confirmDelete = true })
                }
            }
        }
    }
    }

    val phoneDraft = m.draft
    if (phoneDraft != null && phoneLayout) Sheet(onDismiss = { m.draft = null }) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { Form(phoneDraft, m, onEditGroup = { editingGroup = it }, onDelete = { confirmDelete = true }) }
    }
    if (addingCategory) NameDialog("เพิ่มหมวด", "ชื่อหมวด", onDismiss = { addingCategory = false }) { name ->
        val err = m.addCategory(name)
        if (err == null) addingCategory = false
        err
    }
    editingGroup?.let { g ->
        GroupDialog(g, onDismiss = { editingGroup = null }, onDelete = {
            m.draft = m.draft?.copy(groups = m.draft!!.groups.filter { it.id != g.id }); editingGroup = null
        }) { edited ->
            val groups = m.draft!!.groups
            m.draft = m.draft?.copy(groups = if (groups.any { it.id == edited.id }) groups.map { if (it.id == edited.id) edited else it } else groups + edited)
            editingGroup = null
        }
    }
    if (confirmDelete) ConfirmDialog("ลบเมนู ${m.draft?.name}?", "บิลเก่ายังเห็นเมนูนี้ตามเดิม", "ลบเมนู", onDismiss = { confirmDelete = false }) {
        m.delete(); confirmDelete = false
    }
}

/** Design T13: drag a category by its grip to reorder; the till follows the new order. */
@Composable
private fun CategoryRows(m: MenuManager) {
    var order by remember(m.categories) { mutableStateOf(m.categories) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableStateOf(0f) }
    // ListRow's height plus Panel's spacing.
    val step = with(LocalDensity.current) { 84.dp.toPx() }
    // Keyed, so the row being dragged keeps its gesture when it changes place.
    order.forEach { c -> key(c.id) {
        val lifted = c.id == dragging
        Box(Modifier.zIndex(if (lifted) 1f else 0f).graphicsLayer { translationY = if (lifted) offset else 0f }) {
            ListRow(selected = c.name == m.selected, onClick = { m.selected = c.name; m.draft = null }) {
                Box(
                    Modifier.size(40.dp).testTag("grip-${c.name}").pointerInput(c.id) {
                        detectDragGestures(
                            onDragStart = { dragging = c.id; offset = 0f },
                            onDragEnd = { dragging = null; offset = 0f; if (order != m.categories) m.reorder(order) },
                            onDragCancel = { dragging = null; offset = 0f; order = m.categories },
                        ) { change, drag ->
                            change.consume()
                            offset += drag.y
                            val i = order.indexOfFirst { it.id == c.id }
                            val j = when {
                                offset > step / 2 && i < order.lastIndex -> i + 1
                                offset < -step / 2 && i > 0 -> i - 1
                                else -> return@detectDragGestures
                            }
                            order = order.toMutableList().apply { add(j, removeAt(i)) }
                            offset -= (j - i) * step
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) { Icon(MekhaIcons.grip, "ลากเพื่อเรียงหมวด ${c.name}", Modifier.size(18.dp), tint = Mekha.colors.inkFaint) }
                Text(c.name, Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Text("${m.menus.count { it.category == c.name }}", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
            }
        }
    } }
}

@Composable
private fun MenuRows(m: MenuManager, compact: Boolean) {
    m.shown.forEach { item ->
        ListRow(selected = item.id == m.draft?.id, onClick = { m.open(item) }) {
            if (!compact) Thumb(item.imagePath)
            Column(Modifier.weight(1f).padding(start = if (compact) 0.dp else 16.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    if (item.available) "ON · ขายอยู่" else "OFF · ซ่อนจากหน้าขาย",
                    style = MaterialTheme.typography.labelMedium,
                    color = Mekha.colors.inkFaint,
                )
            }
            Text(baht(item.priceSatang), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(16.dp))
            Switch(
                item.available,
                { m.setAvailable(item, it) },
                Modifier.testTag("available-${item.name}"),
                colors = SwitchDefaults.colors(
                    checkedTrackColor = MaterialTheme.colorScheme.primaryContainer,
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    uncheckedThumbColor = Mekha.colors.inkFaint,
                ),
            )
        }
    }
}

@Composable
private fun Form(d: MenuDraft, m: MenuManager, onEditGroup: (OptionGroup) -> Unit, onDelete: () -> Unit) {
    val files = LocalFiles.current
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MenuPhoto(d.imagePath, Modifier.size(132.dp, 100.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), 48.dp, "form-photo")
                Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextAction(MekhaIcons.image, if (d.imagePath == null) "เลือกรูป" else "เปลี่ยนรูป", modifier = Modifier.testTag("pick-photo")) {
                        files.pickPhoto { bytes ->
                            if (bytes == null) return@pickPhoto
                            val jpeg = shrinkPhoto(bytes)
                            if (jpeg == null) m.message = "เปิดรูปนี้ไม่ได้ ลองรูปอื่น"
                            else m.draft = m.draft?.copy(imagePath = photoUrl(jpeg))
                        }
                    }
                    if (d.imagePath != null) TextAction(MekhaIcons.trash, "ลบรูป", tint = Mekha.colors.error, modifier = Modifier.testTag("remove-photo")) { m.draft = d.copy(imagePath = null) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Field("ชื่อเมนู", d.name, Modifier.weight(1f), tag = "menu-name") { m.draft = d.copy(name = it) }
                Field("ราคา", d.price, Modifier.width(130.dp), prefix = "฿", numeric = true, tag = "menu-price") { m.draft = d.copy(price = it) }
            }
            Label("หมวด")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                m.categories.forEach { c -> Pill(c.name, c.name == d.category) { m.draft = d.copy(category = c.name) } }
            }
            Label("กลุ่มตัวเลือก")
            d.groups.forEach { g ->
                Column(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)).clickable { onEditGroup(g) }.padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(g.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "  " + (if (g.required) "บังคับ" else "ไม่บังคับ") + " · " + (if (g.multiple) "หลายข้อ" else "เลือก 1"),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (g.required) Mekha.colors.primaryText else Mekha.colors.inkFaint,
                        )
                        Spacer(Modifier.weight(1f))
                        Icon(MekhaIcons.edit, "แก้กลุ่ม ${g.name}", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        g.items.joinToString(" · ") { it.name + if (it.priceDeltaSatang > 0) " +${baht(it.priceDeltaSatang)}" else "" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextAction(MekhaIcons.plus, "เพิ่มกลุ่มตัวเลือก") { onEditGroup(OptionGroup(newId(), "", required = false, multiple = false, items = emptyList())) }
        }
        m.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = if (it == "บันทึกแล้ว") Mekha.colors.success else Mekha.colors.error) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(CircleShape).clickable(onClick = onDelete), contentAlignment = Alignment.Center) {
                Icon(MekhaIcons.trash, "ลบเมนู", tint = Mekha.colors.error)
            }
            Spacer(Modifier.weight(1f))
            PrimaryButton("บันทึก", Modifier.width(200.dp)) { m.save() }
        }
    }
}

@Composable
private fun GroupDialog(group: OptionGroup, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (OptionGroup) -> Unit) {
    var name by remember { mutableStateOf(group.name) }
    var required by remember { mutableStateOf(group.required) }
    var multiple by remember { mutableStateOf(group.multiple) }
    var items by remember { mutableStateOf(group.items.map { Triple(it.id, it.name, if (it.priceDeltaSatang == 0L) "" else (it.priceDeltaSatang / 100.0).toString().removeSuffix(".0")) }) }
    var error by remember { mutableStateOf<String?>(null) }
    AppDialog(onDismiss) {
        Column(
            Modifier.dialog(520.dp).windowInsetsPadding(SafeArea).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(if (group.name.isEmpty()) "กลุ่มตัวเลือกใหม่" else "แก้กลุ่มตัวเลือก", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Field("ชื่อกลุ่ม", name, Modifier.fillMaxWidth(), tag = "group-name") { name = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("บังคับเลือก", required) { required = !required }
                    Pill("เลือกได้หลายข้อ", multiple) { multiple = !multiple }
                }
                items.forEachIndexed { i, (id, itemName, delta) ->
                    key(id) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                            Field("ตัวเลือก ${i + 1}", itemName, Modifier.weight(1f), tag = "choice-name-$i") { v ->
                                items = items.map { if (it.first == id) Triple(id, v, it.third) else it }
                            }
                            Field("บวกเพิ่ม", delta, Modifier.width(104.dp), prefix = "+฿", numeric = true, tag = "choice-price-$i") { v ->
                                items = items.map { if (it.first == id) Triple(id, it.second, v) else it }
                            }
                            Box(Modifier.size(48.dp).clickable { items = items.filter { it.first != id } }, contentAlignment = Alignment.Center) {
                                Icon(MekhaIcons.x, "ลบตัวเลือก", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                TextAction(MekhaIcons.plus, "เพิ่มตัวเลือก") { items = items + Triple(newId(), "", "") }
            }
            error?.let { Text(it, color = Mekha.colors.error, style = MaterialTheme.typography.bodyMedium) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (group.name.isNotEmpty()) TextAction(MekhaIcons.trash, "ลบกลุ่ม", tint = Mekha.colors.error, onClick = onDelete)
                Spacer(Modifier.weight(1f))
                PrimaryButton("ตกลง", Modifier.width(160.dp)) {
                    val choices = items.filter { it.second.isNotBlank() }.map { (id, n, p) -> OptionChoice(id, n.trim(), if (p.isBlank()) 0 else parseBaht(p) ?: -1) }
                    error = when {
                        name.isBlank() -> "ใส่ชื่อกลุ่ม"
                        choices.isEmpty() -> "เพิ่มตัวเลือกอย่างน้อย 1 ข้อ"
                        choices.any { it.priceDeltaSatang < 0 } -> "ราคาบวกเพิ่มไม่ถูกต้อง"
                        else -> null
                    }
                    if (error == null) onSave(OptionGroup(group.id, name.trim(), required, multiple, choices))
                }
            }
        }
    }
}

@Composable
fun NameDialog(title: String, label: String, onDismiss: () -> Unit, onSave: (String) -> String?) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AppDialog(onDismiss) {
        Column(
            Modifier.dialog(420.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Field(label, name, Modifier.fillMaxWidth(), tag = "dialog-name") { name = it; error = null }
            error?.let { Text(it, Modifier.testTag("dialog-error"), style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.error) }
            PrimaryButton("เพิ่ม", Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { error = onSave(name) }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, body: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AppDialog(onDismiss) {
        Column(
            Modifier.dialog(420.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlineButton(null, "ยกเลิก", Modifier.weight(1f), onClick = onDismiss)
                Box(
                    Modifier.weight(1f).height(56.dp).background(Mekha.colors.errorSoft, RoundedCornerShape(12.dp)).clickable(onClick = onConfirm),
                    contentAlignment = Alignment.Center,
                ) { Text(action, style = MaterialTheme.typography.labelLarge, color = Mekha.colors.error) }
            }
        }
    }
}

@Composable
fun Panel(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}

@Composable
fun PanelHeader(left: String, right: String?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(left, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint, maxLines = 1)
        if (right != null) Text(right, style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
    }
}

@Composable
fun ListRow(selected: Boolean, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(80.dp)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
fun Thumb(photo: String?) {
    MenuPhoto(photo, Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), 28.dp)
}

@Composable
fun Empty(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(24.dp), style = MaterialTheme.typography.bodyLarge, color = Mekha.colors.inkFaint)
}

@Composable
fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
}

@Composable
fun Field(label: String, value: String, modifier: Modifier, prefix: String? = null, numeric: Boolean = false, secret: Boolean = false, digits: Int? = null, tag: String? = null, inlineLabel: Boolean = false, onChange: (String) -> Unit) {
    // The field owns its cursor and takes the caller's value only when that value changes. A caller whose
    // value comes back a frame late (seen inside a sheet on a real iPhone) would otherwise move the cursor to 0.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    var given by remember { mutableStateOf(value) }
    if (value != given) {
        given = value
        if (value != field.text) field = TextFieldValue(value, TextRange(value.length))
    }
    val touch = LocalFieldTouch.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!inlineLabel) Label(label)
        Row(
            Modifier.fillMaxWidth().height(56.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(12.dp))
                .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                .pointerInput(touch) {
                    if (touch == null) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (e.changes.any { it.changedToDownIgnoreConsumed() }) touch.inField = true
                        }
                    }
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (prefix != null) Text("$prefix ", style = MaterialTheme.typography.bodyLarge, color = Mekha.colors.inkFaint)
            BasicTextField(
                field,
                { next ->
                    val text = if (digits == null) next.text else next.text.filter { it in '0'..'9' }.take(digits)
                    val changed = text != field.text
                    field = if (text == next.text) next else TextFieldValue(text, TextRange(text.length))
                    if (changed) onChange(text)
                },
                Modifier.weight(1f).then(if (tag != null) Modifier.testTag(tag) else Modifier),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.merge(TextStyle(color = MaterialTheme.colorScheme.onSurface)),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (secret) KeyboardType.NumberPassword else if (numeric) KeyboardType.Decimal else KeyboardType.Text,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); keyboard?.hide() }),
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                decorationBox = { input ->
                    Box {
                        if (inlineLabel && field.text.isEmpty()) Text(label, style = MaterialTheme.typography.bodyLarge, color = Mekha.colors.inkFaint)
                        input()
                    }
                },
            )
        }
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(44.dp)
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape)
            .border(1.5.dp, if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.height(56.dp).clip(RoundedCornerShape(12.dp)).background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) MaterialTheme.colorScheme.onPrimary else Mekha.colors.inkDisabled)
    }
}

@Composable
fun OutlineButton(icon: ImageVector?, text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier.height(56.dp).clip(RoundedCornerShape(12.dp)).border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface)
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else Mekha.colors.inkDisabled)
    }
}

@Composable
fun TextAction(icon: ImageVector, text: String, tint: Color = MaterialTheme.colorScheme.onSurface, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(modifier.height(56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, tint = tint)
        Text(text, style = MaterialTheme.typography.labelLarge, color = tint)
    }
}
