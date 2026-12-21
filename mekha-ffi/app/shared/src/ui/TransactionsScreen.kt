package com.mekha.app.ui

import com.mekha.ffi.StaffMember
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mekha.app.LocalFiles
import com.mekha.app.Paper
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.AuditView
import com.mekha.ffi.History
import com.mekha.ffi.HistoryRow
import com.mekha.ffi.MekhaException
import com.mekha.ffi.Period
import com.mekha.ffi.Role
import com.mekha.ffi.Shop
import kotlinx.coroutines.delay

private val periods = listOf("วันนี้" to Period.Today, "เมื่อวาน" to Period.Yesterday, "7 วัน" to Period.LastDays(7u), "30 วัน" to Period.LastDays(30u))

/** The transactions screen. Every figure on it comes from one `history` call, so they agree. */
class Ledger(private val shop: Shop, private val me: StaffMember) {
    var period by mutableStateOf<Period>(Period.Today)
    var methods by mutableStateOf(emptySet<String>())
    var cashier by mutableStateOf<String?>(null)
    var showVoided by mutableStateOf(false)
    var history by mutableStateOf(load())
        private set
    var selectedId by mutableStateOf<String?>(null)
    var audit by mutableStateOf(emptyList<AuditView>())
        private set

    val selected: HistoryRow? get() = history.rows.firstOrNull { it.id == selectedId }

    private fun load(): History = shop.history(period, methods.toList(), cashier, showVoided)

    fun refresh() {
        history = load()
        audit = selected?.orderId?.let { shop.audit(it) }.orEmpty()
    }

    fun select(row: HistoryRow) {
        selectedId = row.id
        audit = row.orderId?.let { shop.audit(it) }.orEmpty()
    }

    fun toggle(method: String?) {
        methods = when {
            method == null -> emptySet()
            method in methods -> methods - method
            else -> methods + method
        }
        refresh()
    }

    /** Null when done, else what went wrong. */
    fun void(orderId: String, reason: String, ownerPin: String?): String? = try {
        shop.voidBill(orderId, reason, me.id, ownerPin)
        refresh()
        null
    } catch (e: MekhaException) { e.text }
}

@Composable
fun TransactionsScreen(shop: Shop, me: StaffMember, onLock: () -> Unit = {}, onOpenBill: (String) -> Unit) {
    val l = remember { Ledger(shop, me) }
    val role = me.role
    val files = LocalFiles.current
    val receipt: (HistoryRow) -> Unit = { r -> files.sharePdf(shop.receiptHtml(r.id), "receipt-" + (r.serial?.toString()?.padStart(4, '0') ?: r.id.take(8)), Paper.Receipt) }
    var voiding by remember { mutableStateOf<HistoryRow?>(null) }
    var phone by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 1100.dp
        phone = maxWidth < PhoneWidth
        Column(Modifier.fillMaxSize().padding(if (phone) 16.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(if (phone) 12.dp else 16.dp)) {
            if (phone) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("ธุรกรรม", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                    if (role == Role.CASHIER) OutlineButton(MekhaIcons.logout, "ออกจากระบบ", Modifier.heightIn(min = 44.dp).testTag("lock-app"), onClick = onLock)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    periods.forEach { (label, p) -> Pill(label, l.period == p) { l.period = p; l.refresh() } }
                }
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ธุรกรรม", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
                periods.forEach { (label, p) -> Pill(label, l.period == p) { l.period = p; l.refresh() } }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("ทุกวิธี", l.methods.isEmpty()) { l.toggle(null) }
                Method.entries.map { it.wire }.forEach { m -> DotPill(methodName(m), methodTint(m), m in l.methods, "filter-$m") { l.toggle(m) } }
                Spacer(Modifier.width(8.dp))
                DotPill("แสดงที่ยกเลิก", null, l.showVoided, "show-voided") { l.showVoided = !l.showVoided; l.refresh() }
                Spacer(Modifier.width(8.dp))
                StaffFilter(shop, l.cashier) { l.cashier = it; l.refresh() }
            }
            Summary(l.history, compact, phone)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(8.dp)) {
                    if (l.history.rows.isEmpty()) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Empty("ไม่มีรายการ" + periods.first { it.second == l.period }.first.let { " · $it" } + if (l.methods.isEmpty()) "" else " · " + l.methods.joinToString(", ") { methodName(it) })
                            if (l.methods.isNotEmpty() || l.showVoided || l.cashier != null) TextAction(MekhaIcons.x, "ล้างตัวกรอง") { l.methods = emptySet(); l.showVoided = false; l.cashier = null; l.refresh() }
                        }
                    } else LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(l.history.rows, key = { it.id }) { r -> Line(r, r.id == l.selectedId, compact, phone) { l.select(r) } }
                    }
                }
                if (!phone) Detail(l.selected, l.audit, Modifier.width(if (compact) 300.dp else 340.dp).fillMaxHeight(), onVoid = { voiding = it }, onOpenBill = onOpenBill, onReceipt = receipt)
            }
        }
    }
    if (phone && l.selected != null) Sheet(onDismiss = { l.selectedId = null }) {
        Detail(l.selected, l.audit, Modifier.fillMaxSize(), onVoid = { voiding = it }, onOpenBill = onOpenBill, onReceipt = receipt)
    }
    voiding?.let { row -> VoidDialog(row, needsPin = role == Role.CASHIER, onDismiss = { voiding = null }) { reason, pin -> l.void(row.orderId!!, reason, pin).also { if (it == null) voiding = null } } }
}

@Composable
internal fun DotPill(text: String, dot: Color?, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 44.dp)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape)
            .border(1.5.dp, if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) Box(Modifier.size(8.dp).background(dot, CircleShape))
        else Icon(MekhaIcons.ban, null, Modifier.size(18.dp), tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
        Text("  $text", style = MaterialTheme.typography.labelLarge, color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Summary(h: History, compact: Boolean, phone: Boolean) {
    if (phone) {
        // Phone: net and bills on one line, voids and the method bar on the next.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 84.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tile("ยอดสุทธิ", Modifier.weight(2f)) { FitText(baht(h.netSatang, decimals = true), Modifier.testTag("net"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, minFontSize = 13.sp) }
                Tile("บิล", Modifier.weight(1f)) { FitText("${h.billCount}", Modifier.testTag("bill-count"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, minFontSize = 13.sp) }
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 84.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tile("ยกเลิก", Modifier.weight(1f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        FitText("${h.voidCount}", Modifier.testTag("void-count"), style = MaterialTheme.typography.titleMedium, color = Mekha.colors.voided, minFontSize = 13.sp)
                        FitText(baht(h.voidSatang, decimals = true), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.voided, minFontSize = 10.sp)
                    }
                }
                MethodShares(h, Modifier.weight(2f))
            }
        }
        return
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = if (compact) 104.dp else 120.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Tile("ยอดสุทธิ", Modifier.weight(1.4f)) { FitText(baht(h.netSatang, decimals = true), Modifier.testTag("net"), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface, minFontSize = 16.sp) }
        Tile("บิล", Modifier.weight(0.7f)) { FitText("${h.billCount}", Modifier.testTag("bill-count"), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface, minFontSize = 16.sp) }
        Tile("ยกเลิก", Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${h.voidCount}", Modifier.testTag("void-count"), style = MaterialTheme.typography.headlineMedium, color = Mekha.colors.voided, maxLines = 1, softWrap = false)
                FitText("  · " + baht(h.voidSatang, decimals = true), style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.voided, minFontSize = 12.sp)
            }
        }
        MethodShares(h, Modifier.weight(1.6f))
    }
}

@Composable
private fun MethodShares(h: History, modifier: Modifier) {
    run {
        val total = h.byMethod.sumOf { it.satang }.coerceAtLeast(1)
        Column(modifier.fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().height(12.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(6.dp))) {
                h.byMethod.forEach { m -> Box(Modifier.weight(m.satang.coerceAtLeast(1).toFloat()).fillMaxHeight().background(methodTint(m.method))) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                h.byMethod.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(methodTint(m.method), RoundedCornerShape(2.dp)))
                        Text(" ${if (m.method == Method.Lightning.wire) "LN" else methodName(m.method)} ${m.satang * 100 / total}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Tile(label: String, modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(label)
        content()
    }
}

private fun statusText(status: String): String = when (status) {
    "completed" -> "สำเร็จ"; "pending" -> "รอชำระ"; "expired" -> "หมดเวลา"; "cancelled" -> "เปลี่ยนวิธี"; else -> "ยกเลิกแล้ว"
}

@Composable
private fun StatusBadge(status: String) {
    val (icon: ImageVector, ink: Color, ground: Color) = when (status) {
        "completed" -> Triple(MekhaIcons.check, Mekha.colors.success, Mekha.colors.successSoft)
        "pending" -> Triple(MekhaIcons.clock, Mekha.colors.pending, Mekha.colors.pendingSoft)
        "expired" -> Triple(MekhaIcons.alert, Mekha.colors.error, Mekha.colors.errorSoft)
        else -> Triple(MekhaIcons.ban, Mekha.colors.voided, Mekha.colors.voidedSoft)
    }
    Row(Modifier.background(ground, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), tint = ink)
        Text(" " + statusText(status), style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 1, softWrap = false)
    }
}

private fun struck(status: String) = status != "completed" && status != "pending"

@Composable
private fun Line(r: HistoryRow, selected: Boolean, compact: Boolean, phone: Boolean, onClick: () -> Unit) {
    if (phone) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 72.dp).background(if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, RoundedCornerShape(12.dp))
                .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp).testTag("row-${r.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(32.dp).background(methodTint(r.method), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Icon(methodIcon(r.method), methodName(r.method), Modifier.size(18.dp), tint = Mekha.colors.onPay)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(listOfNotNull(r.person?.let { "คนที่ ${it + 1u}" }, r.items.ifEmpty { null }).joinToString(" · "), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(r.time + (r.serial?.let { " · #" + it.toString().padStart(4, '0') } ?: ""), style = MaterialTheme.typography.labelSmall, color = Mekha.colors.inkFaint)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    baht(r.amountSatang, decimals = true),
                    style = MaterialTheme.typography.titleMedium.copy(textDecoration = if (struck(r.status)) TextDecoration.LineThrough else null),
                    color = if (struck(r.status)) Mekha.colors.voided else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (r.status != "completed") Text(statusText(r.status), style = MaterialTheme.typography.labelSmall, color = if (r.status == "pending") Mekha.colors.pending else Mekha.colors.voided)
            }
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).background(if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp).testTag("row-${r.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(72.dp)) {
            Text(r.time, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            r.serial?.let { Text("#" + it.toString().padStart(4, '0'), style = MaterialTheme.typography.labelSmall, color = Mekha.colors.inkFaint) }
        }
        Text(listOfNotNull(r.person?.let { "คนที่ ${it + 1u}" }, r.items.ifEmpty { null }).joinToString(" · "), Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.size(32.dp).background(methodTint(r.method), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Icon(methodIcon(r.method), methodName(r.method), Modifier.size(18.dp), tint = Mekha.colors.onPay)
        }
        if (!compact) Text("  " + methodName(r.method), Modifier.width(96.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.width(112.dp)) { StatusBadge(r.status) }
        Text(
            baht(r.amountSatang, decimals = true),
            Modifier.width(112.dp),
            style = MaterialTheme.typography.titleLarge.copy(textDecoration = if (struck(r.status)) TextDecoration.LineThrough else null),
            color = if (struck(r.status)) Mekha.colors.voided else MaterialTheme.colorScheme.onSurface,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun Detail(r: HistoryRow?, audit: List<AuditView>, modifier: Modifier, onVoid: (HistoryRow) -> Unit, onOpenBill: (String) -> Unit, onReceipt: (HistoryRow) -> Unit) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (r == null) {
            Empty("แตะรายการเพื่อดูรายละเอียด")
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row {
                Text(listOfNotNull(r.serial?.let { "#" + it.toString().padStart(4, '0') }, r.date, r.time).joinToString(" · "), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
                r.tableName?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint) }
            }
            StatusBadge(r.status)
            FitText(baht(r.amountSatang, decimals = true), Modifier.testTag("detail-amount"), style = MaterialTheme.typography.displaySmall.copy(textDecoration = if (struck(r.status)) TextDecoration.LineThrough else null), color = MaterialTheme.colorScheme.onSurface, minFontSize = 20.sp)
            if (r.items.isNotEmpty()) Text(r.items, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MoneyRow("วิธีชำระ", methodName(r.method) + (r.amountSat?.let { " · $it sats" } ?: ""))
            r.person?.let { MoneyRow("ส่วนของ", "คนที่ ${it + 1u}") }
            r.cashier?.let { MoneyRow("รับโดย", it) }
            r.lightningPreimage?.let { Text("preimage $it", style = MaterialTheme.typography.labelSmall, color = Mekha.colors.inkFaint, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (r.status == "voided") Column(Modifier.fillMaxWidth().background(Mekha.colors.voidedSoft, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Label("เหตุผลที่ยกเลิก")
                Text(r.voidReason ?: "", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                audit.filter { it.action == "void" }.forEach { a ->
                    Text("${a.by ?: "-"} · ${a.at}", Modifier.testTag("voided-by"), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.voided)
                }
            }
            val files = LocalFiles.current
            val lightningInvoice = r.lightningInvoice?.takeIf { it.isNotBlank() && r.promptpayPayload == null }
            val qr = r.promptpayPayload ?: lightningInvoice?.uppercase()
            if (qr != null) {
                if (lightningInvoice != null) {
                    var copied by remember(r.id) { mutableStateOf(false) }
                    val copyInvoice = { files.copyText(lightningInvoice); copied = true }
                    LaunchedEffect(r.id, copied) {
                        if (copied) {
                            delay(2_000)
                            copied = false
                        }
                    }
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Qr(qr, Modifier.size(180.dp).clickable(onClick = copyInvoice).testTag("history-qr"))
                        Row(
                            Modifier.clickable(onClick = copyInvoice).let { if (copied) it.testTag("history-lightning-copied") else it },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                if (copied) MekhaIcons.check else MekhaIcons.copy,
                                null,
                                Modifier.size(16.dp),
                                tint = if (copied) Mekha.colors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                if (copied) "คัดลอก invoice แล้ว" else "แตะที่ QR เพื่อคัดลอก invoice",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (copied) Mekha.colors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Qr(qr, Modifier.size(180.dp).testTag("history-qr")) }
                }
            }
        }
        val orderId = r.orderId
        if (r.status == "completed") OutlineButton(MekhaIcons.receipt, "ใบเสร็จ", Modifier.fillMaxWidth().testTag("receipt")) { onReceipt(r) }
        if (orderId != null && r.status == "pending") OutlineButton(MekhaIcons.right, "เปิดบิลนี้เก็บเงินต่อ", Modifier.fillMaxWidth().testTag("open-from-history")) { onOpenBill(orderId) }
        if (orderId != null && (r.status == "completed" || r.status == "pending")) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).border(1.5.dp, Mekha.colors.error, RoundedCornerShape(12.dp)).clickable { onVoid(r) }.padding(horizontal = 12.dp, vertical = 8.dp).testTag("void"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(MekhaIcons.ban, null, tint = Mekha.colors.error)
                Text("  ยกเลิกบิล", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.error)
            }
        }
    }
}

private val reasons = listOf("กดผิดรายการ", "ลูกค้ายกเลิก", "คืนเงินแล้ว", "อื่นๆ")

/** Design T11. The reason is required; "อื่นๆ" needs the detail line. A cashier also gives the owner's PIN. */
@Composable
private fun VoidDialog(r: HistoryRow, needsPin: Boolean, onDismiss: () -> Unit, onVoid: (reason: String, pin: String?) -> String?) {
    var reason by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val ready = reason != null && (reason != "อื่นๆ" || detail.isNotBlank()) && (!needsPin || pin.length == 6)
    AppDialog(onDismiss) {
        Column(Modifier.dialog(600.dp).windowInsetsPadding(SafeArea).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(20.dp).testTag("void-dialog"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).background(Mekha.colors.errorSoft, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Icon(MekhaIcons.ban, null, tint = Mekha.colors.error) }
                    Column(Modifier.padding(start = 16.dp)) {
                        Text("ยกเลิกบิลนี้?", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                        Text("ทุกส่วนของบิลถูกยกเลิกพร้อมกัน บิลยังอยู่ในประวัติ แต่ไม่นับในยอดขายและรายงาน", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Label("เหตุผล (บังคับ)")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { reasons.forEach { Pill(it, reason == it) { reason = it } } }
                Field("รายละเอียดเพิ่ม" + if (reason == "อื่นๆ") " (บังคับ)" else "", detail, Modifier.fillMaxWidth(), tag = "void-detail") { detail = it }
                if (needsPin) {
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(MekhaIcons.lock, null, tint = MaterialTheme.colorScheme.onSurface)
                        Text("  ต้องใช้ PIN เจ้าของร้าน แคชเชียร์ยกเลิกบิลเองไม่ได้", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                    Field("PIN เจ้าของร้าน", pin, Modifier.fillMaxWidth(), secret = true, digits = 6, tag = "owner-pin") { pin = it }
                }
                error?.let { Text(it, Modifier.testTag("void-error"), style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.error) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextAction(MekhaIcons.x, "ไม่ยกเลิก", onClick = onDismiss)
                Row(
                    Modifier.weight(1f).heightIn(min = 56.dp).border(1.5.dp, if (ready) Mekha.colors.error else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .clickable(enabled = ready) { error = onVoid(listOfNotNull(reason, detail.trim().ifEmpty { null }).joinToString(" · "), if (needsPin) pin else null) }
                        .padding(horizontal = 12.dp, vertical = 8.dp).testTag("confirm-void"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(MekhaIcons.ban, null, tint = if (ready) Mekha.colors.error else Mekha.colors.inkDisabled)
                    Text("  ยืนยันยกเลิกบิล", style = MaterialTheme.typography.labelLarge, color = if (ready) Mekha.colors.error else Mekha.colors.inkDisabled)
                }
            }
        }
    }
}
