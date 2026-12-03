package com.mekha.app.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mekha.app.ui.theme.DisplayFamily
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.BillView
import com.mekha.ffi.DiscountInput
import com.mekha.ffi.MekhaException
import com.mekha.ffi.PaymentView
import com.mekha.ffi.LightningStatus
import com.mekha.ffi.Role
import com.mekha.ffi.Shop
import com.mekha.ffi.Target
import com.mekha.ffi.parseBaht
import com.mekha.ffi.qrCode

enum class Method { Cash, PromptPay, Lightning }

/** One bill at the till. Everything shown comes from the last BillView the shop returned. */
class Checkout(private val shop: Shop, orderId: String, private val role: Role) {
    var bill by mutableStateOf(shop.bill(orderId).let { if (it.status == "draft") shop.startCheckout(orderId) else it })
    var method by mutableStateOf(Method.Cash)
    var received by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var changeGiven by mutableStateOf<Long?>(null)
    val promptPayId: String? = shop.settings().promptpayId
    val lightningAddress: String? = shop.settings().lightningAddress
    var busy by mutableStateOf<String?>(null)
    var automatic by mutableStateOf(true)

    val due: Long get() = bill.remainingSatang
    val pending: PaymentView? get() = bill.payments.lastOrNull { it.status == "pending" }
    val locked: Boolean get() = bill.payments.any { it.status == "pending" || it.status == "completed" }
    val receivedSatang: Long get() = parseBaht(received) ?: 0

    private fun run(block: () -> BillView) {
        error = try { bill = block(); null } catch (e: MekhaException) { e.text }
    }

    fun payCash() {
        val change = receivedSatang - due
        run { shop.payCash(bill.orderId, Target.Remaining, role) }
        if (error == null) changeGiven = change
    }

    fun openPromptPay() = run { shop.openPromptpay(bill.orderId, Target.Remaining, role) }

    suspend fun openLightning() {
        busy = "กำลังขอ invoice…"
        error = try {
            bill = withContext(Dispatchers.Default) { shop.openLightning(bill.orderId, Target.Remaining, role) }
            null
        } catch (e: MekhaException) { e.text }
        busy = null
    }

    /** Polls the payment until it is paid or over; the shop records it when the watch sees it. */
    suspend fun watch(p: PaymentView) {
        while (true) {
            when (val s = withContext(Dispatchers.Default) { shop.watchLightning(p.id, 3_000u) }) {
                is LightningStatus.Pending -> { automatic = s.automatic; if (!s.automatic) delay(3_000) }
                else -> { bill = shop.bill(bill.orderId); return }
            }
        }
    }
    fun confirm(p: PaymentView) = run { shop.confirmPayment(p.id) }
    fun cancel(p: PaymentView) = run { shop.cancelPayment(p.id) }
    fun discount(d: DiscountInput?) = run { shop.setBillDiscount(bill.orderId, d) }
    fun backToCart(): Boolean = try { shop.backToCart(bill.orderId); true } catch (e: MekhaException) { error = e.text; false }
}

@Composable
fun CheckoutScreen(shop: Shop, orderId: String, role: Role, onBack: () -> Unit, onDone: () -> Unit) {
    val c = remember(orderId) { Checkout(shop, orderId, role) }
    // Owned by the screen, not by a button, so a request outlives the button that started it.
    val scope = rememberCoroutineScope()
    var editingDiscount by remember { mutableStateOf(false) }
    if (c.bill.status == "paid") {
        PaySuccess(c.bill, c.changeGiven, onDone)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val compact = maxWidth < 1180.dp
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clickable(enabled = !c.locked) { if (c.backToCart()) onBack() }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(MekhaIcons.left, null, tint = if (c.locked) Mekha.colors.inkDisabled else MaterialTheme.colorScheme.onSurface)
                Text(" กลับไปตะกร้า", style = MaterialTheme.typography.labelLarge, color = if (c.locked) Mekha.colors.inkDisabled else MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(24.dp))
            Text("ชำระเงิน", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("  " + listOfNotNull(c.bill.tableName).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
            Spacer(Modifier.weight(1f))
            c.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.error) }
        }
        Row(Modifier.fillMaxSize()) {
            BillPanel(c, Modifier.width(if (compact) 320.dp else 420.dp).fillMaxHeight()) { editingDiscount = true }
            Column(Modifier.weight(1f).fillMaxHeight().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MethodCard(Method.Cash, "เงินสด", "CASH", MekhaIcons.cash, Mekha.colors.payCash, c, enabled = c.pending == null, Modifier.weight(1f))
                    MethodCard(Method.PromptPay, "พร้อมเพย์", if (c.promptPayId == null) "ยังไม่ได้ตั้งค่า" else "PROMPTPAY", MekhaIcons.qr, Mekha.colors.payPromptpay, c, enabled = c.promptPayId != null && c.pending == null, Modifier.weight(1f))
                    MethodCard(Method.Lightning, "Lightning", if (c.lightningAddress == null) "ยังไม่ได้ตั้งค่า" else "BITCOIN · SATS", MekhaIcons.bolt, Mekha.colors.payLightning, c, enabled = c.lightningAddress != null && c.pending == null, Modifier.weight(1f))
                }
                when {
                    c.pending?.method == "lightning" -> LightningPane(c, c.pending!!, compact)
                    c.pending != null -> PromptPayPane(c, c.pending!!, compact)
                    c.busy != null -> Text(c.busy!!, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    c.method == Method.Cash -> CashPane(c, compact)
                    c.method == Method.PromptPay -> PrimaryButton("สร้าง QR พร้อมเพย์ · ${baht(c.due, decimals = true)}", Modifier.fillMaxWidth().testTag("open-promptpay")) { c.openPromptPay() }
                    c.method == Method.Lightning -> {
                        PrimaryButton("ขอ invoice Lightning · ${baht(c.due, decimals = true)}", Modifier.fillMaxWidth().testTag("open-lightning")) { scope.launch { c.openLightning() } }
                    }
                }
            }
        }
    }
    }
    if (editingDiscount) DiscountDialog(c.bill.discount, onDismiss = { editingDiscount = false }) { c.discount(it); editingDiscount = false }
}

@Composable
private fun BillPanel(c: Checkout, modifier: Modifier, onDiscount: () -> Unit) {
    val b = c.bill
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("สรุปรายการ · ${b.lines.sumOf { it.quantity.toInt() }} ชิ้น")
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            b.lines.forEach { l -> MoneyRow("${l.quantity}× ${l.name}", baht(l.totalSatang, decimals = true)) }
        }
        Spacer(Modifier.height(4.dp))
        MoneyRow("ยอดรวม", baht(b.subtotalSatang, decimals = true))
        Row(Modifier.clickable(enabled = !c.locked, onClick = onDiscount).testTag("discount-row"), verticalAlignment = Alignment.CenterVertically) {
            val d = b.discount
            Text("ส่วนลด" + when { d == null -> ""; d.percent -> " ${bpToPercent(d.value.toUInt())}%"; else -> "" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (b.discountSatang > 0) "−" + baht(b.discountSatang, decimals = true) else "แตะเพื่อใส่", style = MaterialTheme.typography.bodyLarge, color = if (b.discountSatang > 0) Mekha.colors.success else Mekha.colors.inkFaint)
        }
        if (b.serviceChargeSatang > 0) MoneyRow("ค่าบริการ", baht(b.serviceChargeSatang, decimals = true))
        if (b.vatSatang > 0) MoneyRow("VAT" + if (b.vatIncluded) " · รวมในราคา" else " · แยก", baht(b.vatSatang, decimals = true))
        Spacer(Modifier.height(8.dp))
        Label("ยอดชำระ")
        Text(baht(b.totalSatang, decimals = true), Modifier.testTag("bill-total"), style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun MoneyRow(label: String, value: String) {
    Row {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun MethodCard(m: Method, title: String, sub: String, icon: ImageVector, tint: Color, c: Checkout, enabled: Boolean, modifier: Modifier) {
    val on = c.method == m
    Row(
        modifier.height(88.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp))
            .border(2.dp, if (on) tint else Color.Transparent, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled) { c.method = m }.padding(horizontal = 16.dp).testTag("method-$title"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(if (enabled) tint else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Mekha.colors.onPay)
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else Mekha.colors.inkDisabled, maxLines = 1, softWrap = false)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = Mekha.colors.inkFaint, maxLines = 1)
        }
    }
}

/** Notes a customer is likely to hand over: the exact amount, then the next 100, 500 and 1000. */
fun quickAmounts(due: Long): List<Long> {
    fun up(step: Long) = ((due + step - 1) / step) * step
    return (listOf(due) + listOf(up(10_000), up(50_000), up(100_000))).distinct().take(4)
}

@Composable
private fun CashPane(c: Checkout, compact: Boolean) {
    val big = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium
    val short = c.receivedSatang < c.due
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(16.dp)).padding(20.dp)) {
                Label("รับเงินมา")
                Text(baht(c.receivedSatang, decimals = true), Modifier.fillMaxWidth(), maxLines = 1, softWrap = false, style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End)
            }
            Column(Modifier.fillMaxWidth().height(180.dp).background(if (short) Mekha.colors.errorSoft else Mekha.colors.payCashSoft, RoundedCornerShape(16.dp)).padding(20.dp), verticalArrangement = Arrangement.Center) {
                Label(if (short) "ยังขาด" else "เงินทอน")
                Text(
                    baht(kotlin.math.abs(c.receivedSatang - c.due), decimals = true),
                    Modifier.fillMaxWidth().testTag("change"),
                    maxLines = 1,
                    softWrap = false,
                    style = big,
                    color = if (short) Mekha.colors.error else MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.End,
                )
            }
            Row(
                Modifier.fillMaxWidth().height(80.dp).background(if (!short) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp))
                    .clickable(enabled = !short) { c.payCash() }.padding(horizontal = 28.dp).testTag("confirm-cash"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ink = if (!short) MaterialTheme.colorScheme.onPrimary else Mekha.colors.inkDisabled
                Text("ยืนยันรับเงิน", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 1, softWrap = false)
                Text(baht(c.due, decimals = true), style = MaterialTheme.typography.titleLarge, color = ink)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                quickAmounts(c.due).forEach { a ->
                    Box(Modifier.weight(1f).height(56.dp).border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable { c.received = (a / 100.0).toString().removeSuffix(".0") }, contentAlignment = Alignment.Center) {
                        Text(if (a == c.due) "พอดี" else baht(a).removePrefix("฿"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            listOf(listOf("7", "8", "9"), listOf("4", "5", "6"), listOf("1", "2", "3"), listOf("ล้าง", "0", "⌫")).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { k ->
                        Box(
                            Modifier.weight(1f).height(72.dp).background(if (k.length == 1 && k != "⌫") MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent, RoundedCornerShape(12.dp))
                                .then(if (k.length > 1 || k == "⌫") Modifier.border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)) else Modifier)
                                .clickable {
                                    c.received = when (k) {
                                        "ล้าง" -> ""
                                        "⌫" -> c.received.dropLast(1)
                                        else -> (c.received + k).trimStart('0').take(7)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (k == "⌫") Icon(MekhaIcons.backspace, "ลบ", tint = MaterialTheme.colorScheme.onSurface)
                            else Text(k, fontFamily = if (k.length == 1) DisplayFamily() else null, fontWeight = FontWeight.Medium, fontSize = if (k.length == 1) 30.sp else 18.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PromptPayPane(c: Checkout, p: PaymentView, compact: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.width(if (compact) 300.dp else 360.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp))) {
            Row(Modifier.fillMaxWidth().background(Mekha.colors.payPromptpaySoft, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(MekhaIcons.qr, null, tint = Mekha.colors.payPromptpay)
                Text("  พร้อมเพย์", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(maskId(c.promptPayId), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
            }
            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                Qr(p.promptpayPayload ?: "", Modifier.size(if (compact) 240.dp else 300.dp).testTag("promptpay-qr"))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.background(Mekha.colors.pendingSoft, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text("รอยืนยันจากแคชเชียร์", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.pending)
            }
            Text(baht(p.amountSatang, decimals = true), style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
            Text("1. ดูสลิปของลูกค้าว่าโอนสำเร็จ\n2. ยอด ${baht(p.amountSatang, decimals = true)} ตรงกับที่ขึ้นจอ\n3. ชื่อผู้รับเป็นของร้าน", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            PrimaryButton("ยืนยันรับเงิน", Modifier.fillMaxWidth().testTag("confirm-promptpay")) { c.confirm(p) }
            OutlineButton(MekhaIcons.x, "ยกเลิก QR นี้", Modifier.fillMaxWidth()) { c.cancel(p) }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun LightningPane(c: Checkout, p: PaymentView, compact: Boolean) {
    LaunchedEffect(p.id) { c.watch(p) }
    var now by remember { mutableStateOf(Clock.System.now().epochSeconds) }
    LaunchedEffect(p.id) { while (true) { delay(1_000); now = Clock.System.now().epochSeconds } }
    val left = ((p.expiresAt ?: now) - now).coerceAtLeast(0)
    val total = remember(p.id) { left.coerceAtLeast(1) }
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(Modifier.width(if (compact) 300.dp else 360.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp))) {
            Row(Modifier.fillMaxWidth().background(Mekha.colors.payLightningSoft, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(MekhaIcons.bolt, null, tint = Mekha.colors.payLightning)
                Text("  Lightning", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
                Text(c.lightningAddress ?: "", Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.labelSmall, color = Mekha.colors.inkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            }
            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                Qr((p.lightningInvoice ?: "").uppercase(), Modifier.size(if (compact) 240.dp else 300.dp).testTag("lightning-qr"))
            }
            Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(6.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth((left.toFloat() / total).coerceIn(0f, 1f)).height(6.dp).background(Mekha.colors.payLightning, RoundedCornerShape(3.dp)))
                }
                Text("  " + countdown(left), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.background(Mekha.colors.pendingSoft, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(MekhaIcons.clock, null, Modifier.size(16.dp), tint = Mekha.colors.pending)
                Text(" รอชำระ", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.pending)
            }
            Label("ยอดเป็น SATS")
            Text("${p.amountSat ?: 0} sats", style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
            Text("เท่ากับ ${baht(p.amountSatang, decimals = true)}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            p.btcRateThb?.let { Text("เรทที่ใช้ ${baht(it.toLong() * 100)} / BTC", style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.inkFaint) }
            if (c.automatic) {
                Text("ไม่ต้องกดอะไร เมื่อลูกค้าจ่าย สถานะจะเปลี่ยนเอง", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("บริการนี้แจ้งการจ่ายกลับมาไม่ได้ ตรวจในกระเป๋าว่าเงินเข้าแล้วก่อนกดยืนยัน", style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.error)
                PrimaryButton("ได้รับเงินแล้ว", Modifier.fillMaxWidth().testTag("confirm-lightning")) { c.confirm(p) }
            }
            OutlineButton(MekhaIcons.x, "ยกเลิก invoice นี้", Modifier.fillMaxWidth()) { c.cancel(p) }
        }
    }
}

/** mm:ss, or h:mm:ss for invoices that live longer than an hour (Wallet of Satoshi's last 24). */
fun countdown(seconds: Long): String {
    fun two(n: Long) = n.toString().padStart(2, '0')
    return if (seconds >= 3600) "${seconds / 3600}:${two(seconds % 3600 / 60)}:${two(seconds % 60)}" else "${seconds / 60}:${two(seconds % 60)}"
}

private fun maskId(id: String?): String {
    val digits = id?.filter { it.isDigit() } ?: return ""
    return if (digits.length > 4) "•••" + digits.takeLast(4) else digits
}

/** A QR code from Rust's encoder, dark modules on white with a quiet zone, the same on every platform. */
@Composable
fun Qr(text: String, modifier: Modifier) {
    val code = remember(text) { qrCode(text) }
    Canvas(modifier.background(Mekha.colors.qrGround, RoundedCornerShape(12.dp))) {
        val n = code.size.toInt()
        val cell = size.minDimension / (n + 8)
        val origin = Offset(4 * cell, 4 * cell)
        for (y in 0 until n) for (x in 0 until n) {
            if (code.modules[y * n + x]) drawRect(Color(0xFF1D164D), origin + Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

@Composable
private fun DiscountDialog(current: DiscountInput?, onDismiss: () -> Unit, onSave: (DiscountInput?) -> Unit) {
    var percent by remember { mutableStateOf(current?.percent ?: true) }
    var text by remember { mutableStateOf(current?.let { if (it.percent) bpToPercent(it.value.toUInt()) else (it.value / 100.0).toString().removeSuffix(".0") } ?: "") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(420.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("ส่วนลด", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("%", percent) { percent = true }
                Pill("฿", !percent) { percent = false }
            }
            Field(if (percent) "เปอร์เซ็นต์" else "บาท", text, Modifier.fillMaxWidth(), numeric = true, tag = "discount-value") { text = it }
            val value: Long? = if (percent) percentToBp(text)?.toLong() else parseBaht(text)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlineButton(null, "ไม่มีส่วนลด", Modifier.weight(1f)) { onSave(null) }
                PrimaryButton("ใช้ส่วนลด", Modifier.weight(1f), enabled = value != null && value > 0) { onSave(DiscountInput(percent, value!!)) }
            }
        }
    }
}

/** Design T09: the paid amount large, the change for a cash bill, and a way to the next bill. */
@Composable
private fun PaySuccess(bill: BillView, change: Long?, onDone: () -> Unit) {
    val paid = bill.payments.filter { it.status == "completed" }
    Box(Modifier.fillMaxSize().background(Mekha.colors.nebulaBrush)) {
        Stars(Mekha.colors.star, Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize().padding(64.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Row(Modifier.background(Mekha.colors.successSoft, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(MekhaIcons.check, null, Modifier.size(18.dp), tint = Mekha.colors.success)
                        Text(" ชำระเงินสำเร็จ", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.success)
                    }
                    Spacer(Modifier.height(24.dp))
                    Label("ยอดชำระ")
                    Text(baht(bill.totalSatang, decimals = true), Modifier.testTag("paid-total"), fontFamily = DisplayFamily(), fontWeight = FontWeight.SemiBold, fontSize = 104.sp, lineHeight = 104.sp, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurface)
                }
                if (change != null && change > 0) Column {
                    Label("เงินทอน")
                    Text(baht(change, decimals = true), Modifier.testTag("change-given"), style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Column(Modifier.width(380.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)) {
                paid.forEach { p ->
                    MoneyRow(
                        when (p.method) { "cash" -> "เงินสด"; "promptpay" -> "พร้อมเพย์"; else -> "Lightning" } + (p.amountSat?.let { " · ${it} sats" } ?: ""),
                        baht(p.amountSatang, decimals = true),
                    )
                }
                if (bill.discountSatang > 0) MoneyRow("ส่วนลด", "−" + baht(bill.discountSatang, decimals = true))
                if (bill.vatSatang > 0) MoneyRow("VAT" + if (bill.vatIncluded) " (รวม)" else "", baht(bill.vatSatang, decimals = true))
                Spacer(Modifier.height(16.dp))
                PrimaryButton("เริ่มบิลใหม่", Modifier.fillMaxWidth().testTag("new-bill"), onClick = onDone)
            }
        }
    }
}
