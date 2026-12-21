package com.mekha.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.shape.CircleShape
import com.mekha.ffi.Plan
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mekha.app.LocalFiles
import com.mekha.app.Paper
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

/** A payment method; `wire` is its name in the core and in every `PaymentView.method`. */
enum class Method(val wire: String) { Cash("cash"), PromptPay("promptpay"), Lightning("lightning") }

/** Which person or items a payment covers. */
fun shareOf(p: PaymentView): Target = when {
    p.person != null -> Target.Person(p.person!!)
    p.units.isNotEmpty() -> Target.Units(p.units)
    else -> Target.Remaining
}

/** One bill at the till. Everything shown comes from the last BillView the shop returned. */
class Checkout(private val shop: Shop, orderId: String, private val staffId: String) {
    var bill by mutableStateOf(shop.bill(orderId).let { if (it.status == "draft") shop.startCheckout(orderId) else it })
    var method by mutableStateOf(Method.Cash)
    var received by mutableStateOf("")
    var replaceReceived by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var changeGiven by mutableStateOf<Long?>(null)
    var splitChangeNote by mutableStateOf<String?>(null)
    var phonePayingUnits by mutableStateOf(false)
    val promptPayId: String? = shop.settings().promptpayId
    val lightningAddress: String? = shop.settings().lightningAddress
    var busy by mutableStateOf<String?>(null)
    /** Per invoice: whether the shop can see the payment arrive by itself. */
    val automatic = mutableStateMapOf<String, Boolean>()

    /** The share being paid now. A whole bill pays what remains; a split waits for the cashier to pick a share. */
    var target by mutableStateOf<Target?>(if (bill.plan is Plan.Whole) Target.Remaining else null)
        private set
    private var shownId by mutableStateOf<String?>(null)

    val split: Boolean get() = bill.plan !is Plan.Whole
    val pendings: List<PaymentView> get() = bill.payments.filter { it.status == "pending" }
    val shown: PaymentView? get() = pendings.firstOrNull { it.id == shownId } ?: if (split) null else pendings.lastOrNull()
    val locked: Boolean get() = bill.payments.any { it.status == "pending" || it.status == "completed" }
    val receivedSatang: Long get() = parseBaht(received) ?: 0
    val due: Long get() = when (val t = target) {
        null -> 0
        is Target.Remaining -> bill.remainingSatang
        is Target.Person -> bill.personAmounts.getOrElse(t.index.toInt()) { 0 }
        is Target.Units -> t.indices.sumOf { bill.unitPrices.getOrElse(it.toInt()) { 0 } }
    }

    /** The payment that holds this share now, pending or completed. */
    fun holder(share: (PaymentView) -> Boolean): PaymentView? =
        bill.payments.lastOrNull { (it.status == "pending" || it.status == "completed") && share(it) }

    private fun run(block: () -> BillView): Boolean {
        error = try { bill = block(); null } catch (e: MekhaException) { e.text }
        return error == null
    }

    private fun showNewest() {
        shownId = pendings.lastOrNull()?.id
    }

    fun choose(t: Target?) {
        target = t
        if (t == null || t !is Target.Units) phonePayingUnits = false
        shownId = null
        received = ""
        replaceReceived = false
        error = null
    }

    fun proceedUnits() {
        if ((target as? Target.Units)?.indices?.isNotEmpty() == true) phonePayingUnits = true
    }

    fun setQuickAmount(satang: Long) {
        received = (satang / 100.0).toString().removeSuffix(".0")
        replaceReceived = true
    }

    fun pressCashKey(k: String) {
        when (k) {
            "ล้าง" -> {
                received = ""
                replaceReceived = false
            }
            "⌫" -> {
                received = received.dropLast(1)
                replaceReceived = false
            }
            else -> {
                val base = if (replaceReceived) "" else received
                val next = (base + k).trimStart('0').take(7)
                if (next.isEmpty() || parseBaht(next) != null) {
                    received = next
                    replaceReceived = false
                }
            }
        }
    }

    fun refresh() {
        run { shop.bill(bill.orderId) }
    }

    fun show(p: PaymentView) {
        target = shareOf(p)
        shownId = p.id
    }

    fun setPlan(plan: Plan) {
        if (run { shop.setSplit(bill.orderId, plan) }) {
            splitChangeNote = null
            choose(if (plan is Plan.Whole) Target.Remaining else null)
        }
    }

    fun payCash() {
        val t = target ?: return
        val change = receivedSatang - due
        if (run { shop.payCash(bill.orderId, t, staffId) }) {
            if (bill.status == "paid") {
                changeGiven = change
                splitChangeNote = null
            } else {
                changeGiven = null
                splitChangeNote = if (change > 0) "รับเงินสดแล้ว · เงินทอน ${baht(change, decimals = true)}" else null
                if (split) choose(null)
            }
        }
    }

    fun openPromptPay() {
        val t = target ?: return
        changeGiven = null
        splitChangeNote = null
        if (run { shop.openPromptpay(bill.orderId, t, staffId) }) showNewest()
    }

    suspend fun openLightning() {
        val t = target ?: return
        changeGiven = null
        splitChangeNote = null
        busy = "กำลังขอ invoice…"
        error = try {
            bill = withContext(Dispatchers.Default) { shop.openLightning(bill.orderId, t, staffId) }
            showNewest()
            null
        } catch (e: MekhaException) { e.text }
        busy = null
    }

    /** Polls the payment until it is paid or over; the shop records it when the watch sees it. */
    suspend fun watch(p: PaymentView) {
        while (true) {
            val s = try {
                withContext(Dispatchers.Default) { shop.watchLightning(p.id, 3_000u) }
            } catch (_: MekhaException) {
                run { shop.bill(bill.orderId) }
                return
            }
            when (s) {
                is LightningStatus.Pending -> {
                    automatic[p.id] = s.automatic
                    delay(if (s.automatic) 500 else 3_000)
                }
                else -> {
                    run { shop.bill(bill.orderId) }
                    return
                }
            }
        }
    }

    fun confirm(p: PaymentView) {
        changeGiven = null
        splitChangeNote = null
        if (run { shop.confirmPayment(p.id) } && split) choose(null)
    }

    /** Drops this QR or invoice and keeps its share chosen, so another method can be picked. The cancelled
     *  row stays on record with what the customer was shown. */
    fun changeMethod(p: PaymentView) {
        if (run { shop.cancelPayment(p.id) }) {
            val share = shareOf(p)
            choose(share)
            if (share is Target.Units) phonePayingUnits = true
        }
    }

    fun discount(d: DiscountInput?) {
        if (run { shop.setBillDiscount(bill.orderId, d) } && bill.plan is Plan.Whole) {
            choose(Target.Remaining)
        }
    }
    fun backToCart(): Boolean = try { shop.backToCart(bill.orderId); true } catch (e: MekhaException) { error = e.text; false }
}

@Composable
fun CheckoutScreen(shop: Shop, orderId: String, staffId: String, onBack: () -> Unit, onDone: () -> Unit) {
    val c = remember(orderId) { Checkout(shop, orderId, staffId) }
    // Owned by the screen, not by a button, so a request outlives the button that started it.
    val scope = rememberCoroutineScope()
    var editingDiscount by remember { mutableStateOf(false) }
    var billOpen by remember { mutableStateOf(false) }
    // Every open invoice is watched, not only the one on screen, so a share paid in the background still lands.
    c.pendings.filter { it.method == Method.Lightning.wire }.forEach { p -> key(p.id) { LaunchedEffect(p.id) { c.watch(p) } } }
    if (c.bill.status == "paid") {
        val files = LocalFiles.current
        PaySuccess(c.bill, c.changeGiven, onDone) { id -> files.sharePdf(shop.receiptHtml(id), "receipt-${c.bill.orderId.take(8)}", Paper.Receipt) }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val compact = maxWidth < 1180.dp
    if (maxWidth < PhoneWidth) PhoneCheckout(c, onBack, onBill = { billOpen = true }) { scope.launch { c.openLightning() } }
    else Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Once money is held the cart is locked; the bill is parked and found again from the till.
            Row(Modifier.clickable { if (c.locked || c.backToCart()) onBack() }.padding(8.dp).testTag("back"), verticalAlignment = Alignment.CenterVertically) {
                Icon(MekhaIcons.left, null, tint = MaterialTheme.colorScheme.onSurface)
                Text(if (c.locked) " พักบิลไว้" else " กลับไปตะกร้า", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(24.dp))
            Text(if (c.split) "แบ่งจ่าย" else "ชำระเงิน", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("  " + listOfNotNull(c.bill.tableName, if (c.split) baht(c.bill.totalSatang, decimals = true) else null).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
            Spacer(Modifier.weight(1f))
            c.error?.let { Text(it, Modifier.testTag("checkout-error"), style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.error) }
        }
        Row(Modifier.fillMaxSize()) {
            if (c.split) SplitPanel(c, Modifier.width(if (compact) 420.dp else 520.dp).fillMaxHeight())
            else BillPanel(c, Modifier.width(if (compact) 320.dp else 420.dp).fillMaxHeight(), onSplit = { c.setPlan(Plan.Equal(2u)) }) { editingDiscount = true }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (c.split) LeftToCollect(c)
                PayArea(c, compact, phone = false) { scope.launch { c.openLightning() } }
            }
        }
    }
    }
    if (billOpen) Sheet(onDismiss = { billOpen = false }) {
        BillPanel(c, Modifier.fillMaxSize(), onSplit = { if (!c.split) c.setPlan(Plan.Equal(2u)); billOpen = false }) { editingDiscount = true }
    }
    if (editingDiscount) DiscountDialog(c.bill.discount, onDismiss = { editingDiscount = false }) { c.discount(it); editingDiscount = false }
}

/** Designs M02 and M03: one column, the total first, the full bill in a sheet. A split shows its
 *  shares first; picking one opens its payment, and "รายการแบ่งจ่าย" goes back to the list. */
@Composable
private fun PhoneCheckout(c: Checkout, onBack: () -> Unit, onBill: () -> Unit, onLightning: () -> Unit) {
    val b = c.bill
    val choosingShare = c.split && c.shown == null && (c.target == null || (b.plan is Plan.ByUnits && !c.phonePayingUnits))
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clickable { if (c.locked || c.backToCart()) onBack() }.testTag("back"), contentAlignment = Alignment.Center) {
                Icon(MekhaIcons.left, if (c.locked) "พักบิลไว้" else "กลับไปตะกร้า", tint = MaterialTheme.colorScheme.onSurface)
            }
            Text(if (c.split) "แบ่งจ่าย" else "ชำระเงิน", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            TextAction(MekhaIcons.receipt, "ดูรายการ", onClick = onBill)
        }
        c.error?.let { Text(it, Modifier.testTag("checkout-error"), style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.error) }
        if (choosingShare) {
            LeftToCollect(c)
            SplitPanel(c, Modifier.fillMaxWidth().weight(1f).padding(bottom = 16.dp), narrow = true)
            return@Column
        }
        if (c.split) TextAction(MekhaIcons.left, "รายการแบ่งจ่าย") {
            if (b.plan is Plan.ByUnits && c.shown == null) c.phonePayingUnits = false else c.choose(null)
        }
        Column {
            Row {
                Label("ยอดชำระ")
                Spacer(Modifier.weight(1f))
                Text(
                    listOfNotNull(
                        b.discountSatang.takeIf { it > 0 }?.let { "ส่วนลด −" + baht(it, decimals = true) },
                        b.serviceChargeSatang.takeIf { it > 0 }?.let { "ค่าบริการ " + baht(it, decimals = true) },
                        b.vatSatang.takeIf { it > 0 }?.let { if (b.vatIncluded) "VAT รวม" else "VAT แยก" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = Mekha.colors.inkFaint,
                    maxLines = 1,
                )
            }
            FitText(
                baht(c.shown?.amountSatang ?: c.due, decimals = true),
                Modifier.testTag("due"),
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxFontSize = 40.sp,
                minFontSize = 24.sp,
            )
        }
        Column(Modifier.fillMaxWidth().weight(1f).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PayArea(c, compact = true, phone = true, onLightning = onLightning)
        }
    }
}

/** Tablet: two panes side by side. Phone: the same panes stacked, scrolling if they do not fit. */
@Composable
private fun SideBySide(phone: Boolean, firstWidth: androidx.compose.ui.unit.Dp, first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (phone) Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        first(Modifier.fillMaxWidth())
        second(Modifier.fillMaxWidth())
    } else Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        first(Modifier.width(firstWidth))
        second(Modifier.weight(1f))
    }
}

internal fun methodName(method: String): String = when (method) { "cash" -> "เงินสด"; "promptpay" -> "พร้อมเพย์"; else -> "Lightning" }

@Composable
internal fun methodTint(method: String): Color = when (method) { "cash" -> Mekha.colors.payCash; "promptpay" -> Mekha.colors.payPromptpay; else -> Mekha.colors.payLightning }

internal fun methodIcon(method: String): ImageVector = when (method) { "cash" -> MekhaIcons.cash; "promptpay" -> MekhaIcons.qr; else -> MekhaIcons.bolt }

@Composable
private fun ColumnScope.PayArea(c: Checkout, compact: Boolean, phone: Boolean, onLightning: () -> Unit) {
    val shown = c.shown
    if (shown == null && c.target == null) {
        Empty(if (c.bill.plan is Plan.ByUnits) "แตะรายการทางซ้ายที่ลูกค้าคนนี้จะจ่าย" else "เลือกคนที่จะจ่ายทางซ้าย")
        return
    }
    val free = shown == null && c.busy == null
    // Phone: an open QR takes the whole screen (design M03), so the method cards step aside.
    if (!phone || shown == null) Row(horizontalArrangement = Arrangement.spacedBy(if (phone) 8.dp else 12.dp)) {
        MethodCard(Method.Cash, "CASH", c, enabled = free, phone, Modifier.weight(1f))
        MethodCard(Method.PromptPay, if (c.promptPayId == null) "ยังไม่ได้ตั้งค่า" else "PROMPTPAY", c, enabled = c.promptPayId != null && free, phone, Modifier.weight(1f))
        MethodCard(Method.Lightning, if (c.lightningAddress == null) "ยังไม่ได้ตั้งค่า" else "BITCOIN · SATS", c, enabled = c.lightningAddress != null && free, phone, Modifier.weight(1f))
    }
    when {
        shown?.method == Method.Lightning.wire -> LightningPane(c, shown, compact, phone)
        shown != null -> PromptPayPane(c, shown, compact, phone)
        c.busy != null -> Text(c.busy!!, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        c.due <= 0 -> Empty("ไม่มียอดให้จ่ายในส่วนนี้")
        c.method == Method.Cash -> if (phone) PhoneCashPane(c) else CashPane(c, compact)
        c.method == Method.PromptPay -> PrimaryButton("สร้าง QR พร้อมเพย์ · ${baht(c.due, decimals = true)}", Modifier.fillMaxWidth().testTag("open-promptpay")) { c.openPromptPay() }
        c.method == Method.Lightning -> PrimaryButton("ขอ invoice Lightning · ${baht(c.due, decimals = true)}", Modifier.fillMaxWidth().testTag("open-lightning"), onClick = onLightning)
    }
}

/** Design T08: equal shares by head count, or the cart's items ticked off one customer at a time. */
@Composable
private fun SplitPanel(c: Checkout, modifier: Modifier, narrow: Boolean = false) {
    val b = c.bill
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(if (narrow) 16.dp else 0.dp)).padding(if (narrow) 16.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Segmented(listOf(MekhaIcons.users to "เท่ากัน", MekhaIcons.receipt to "ตามรายการ"), if (b.plan is Plan.ByUnits) 1 else 0) { i ->
                val wantByUnits = i == 1
                if (wantByUnits && b.plan !is Plan.ByUnits) c.setPlan(Plan.ByUnits)
                else if (!wantByUnits && b.plan !is Plan.Equal) c.setPlan(Plan.Equal(2u))
            }
        }
        val plan = b.plan
        if (plan is Plan.Equal) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("จำนวนคน", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            StepCircle(MekhaIcons.minus, "ลดคน") { if (plan.people > 2u) c.setPlan(Plan.Equal(plan.people - 1u)) }
            Text("${plan.people}", Modifier.width(56.dp).testTag("people"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
            StepCircle(MekhaIcons.plus, "เพิ่มคน") { c.setPlan(Plan.Equal(plan.people + 1u)) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (b.plan) {
                is Plan.Equal -> b.personAmounts.forEachIndexed { i, amount ->
                    val holder = c.holder { it.person == i.toUInt() }
                    ShareRow(c, holder, selected = c.target == Target.Person(i.toUInt()), tag = "person-${i + 1}", narrow = narrow, onPick = { c.choose(Target.Person(i.toUInt())) }) {
                        Badge("${i + 1}")
                        if (narrow) Column(Modifier.weight(1f)) {
                            Text("คนที่ ${i + 1}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                            Text(baht(amount, decimals = true), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            FitText("คนที่ ${i + 1}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, minFontSize = 14.sp)
                            FitText(baht(amount, decimals = true), Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, minFontSize = 14.sp)
                        }
                    }
                }
                else -> {
                    val units = b.lines.flatMap { l -> List(l.quantity.toInt()) { l } }
                    // While a QR is on screen its items are its own, not a new pick.
                    val picked = if (c.shown == null) (c.target as? Target.Units)?.indices.orEmpty() else emptyList()
                    units.forEachIndexed { i, line ->
                        val u = i.toUInt()
                        val holder = c.holder { u in it.units }
                        ShareRow(c, holder, selected = u in picked, tag = "unit-$i", narrow = narrow, onPick = {
                            val next = if (u in picked) picked - u else (picked + u).sorted()
                            c.choose(if (next.isEmpty()) null else Target.Units(next))
                        }) {
                            Box(Modifier.size(28.dp).border(2.dp, if (u in picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)).background(if (u in picked) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                                if (u in picked) Icon(MekhaIcons.check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimary)
                            }
                            if (narrow) {
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Text(line.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val opt = line.options.joinToString(" · ") { it.name }
                                    val sub = listOfNotNull(baht(b.unitPrices.getOrElse(i) { 0 }, decimals = true), opt.ifEmpty { null }).joinToString(" · ")
                                    Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            } else {
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(line.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (line.options.isNotEmpty()) Text(line.options.joinToString(" · ") { it.name }, style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint, maxLines = 1)
                                }
                                Text(baht(b.unitPrices.getOrElse(i) { 0 }, decimals = true), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }
        Text(
            if (b.plan is Plan.ByUnits) "ราคาต่อชิ้นรวมส่วนลด ค่าบริการ และ VAT แล้ว · แตะรายการที่รอชำระเพื่อเปิด QR อีกครั้ง"
            else "เศษสตางค์ปัดให้คนแรก ๆ · แตะคนที่รอชำระเพื่อเปิด QR อีกครั้ง",
            style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.inkFaint,
        )
        if (narrow && b.plan is Plan.ByUnits) {
            val picked = (c.target as? Target.Units)?.indices.orEmpty()
            PrimaryButton(
                if (picked.isEmpty()) "เลือกรายการที่จะชำระ" else "ชำระที่เลือก (${picked.size} ชิ้น · ${baht(c.due, decimals = true)})",
                Modifier.fillMaxWidth().testTag("pay-selected-units"),
                enabled = picked.isNotEmpty(),
            ) { c.proceedUnits() }
        }
        if (!c.locked) TextAction(MekhaIcons.x, "ไม่แบ่ง จ่ายทั้งบิล") { c.setPlan(Plan.Whole) }
    }
}

@Composable
private fun ShareRow(c: Checkout, holder: PaymentView?, selected: Boolean, tag: String, narrow: Boolean = false, onPick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val onScreen = holder != null && c.shown?.id == holder.id
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp)
            .background(if (selected || onScreen) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(enabled = holder?.status != "completed") { if (holder != null) c.show(holder) else onPick() }
            .padding(horizontal = if (narrow) 12.dp else 16.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        when (holder?.status) {
            "completed" -> Status(holder.method, MekhaIcons.check, "จ่ายแล้ว", Mekha.colors.success, Mekha.colors.successSoft, narrow)
            "pending" -> Status(holder.method, MekhaIcons.clock, "รอชำระ", Mekha.colors.pending, Mekha.colors.pendingSoft, narrow)
            else -> Text(
                if (selected) "กำลังเลือก" else "ยังไม่จ่าย",
                Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                color = Mekha.colors.inkFaint,
                textAlign = TextAlign.End,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun Status(method: String, icon: ImageVector, text: String, ink: Color, ground: Color, narrow: Boolean = false) {
    Row(if (narrow) Modifier.padding(start = 8.dp) else Modifier.width(132.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).background(methodTint(method), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Icon(methodIcon(method), methodName(method), Modifier.size(16.dp), tint = Mekha.colors.onPay)
        }
        Spacer(Modifier.width(8.dp))
        Row(Modifier.background(ground, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(14.dp), tint = ink)
            Text(" $text", style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun Badge(text: String) {
    Box(Modifier.padding(end = 12.dp).size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
        FitText(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxFontSize = 20.sp, minFontSize = 14.sp, textAlign = TextAlign.Center)
    }
}

/** What the till still has to take, and a bar of what came in, coloured by method. */
@Composable
private fun LeftToCollect(c: Checkout) {
    val b = c.bill
    val paid = b.payments.filter { it.status == "completed" }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row {
            Label("เหลือต้องเก็บ")
            Spacer(Modifier.weight(1f))
            val plan = b.plan
            if (plan is Plan.Equal) Text("จ่ายแล้ว ${paid.size} จาก ${plan.people} คน", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
        }
        FitText(baht(b.totalSatang - b.completedSatang, decimals = true), Modifier.testTag("left-to-collect"), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurface, minFontSize = 20.sp)
        Row(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(4.dp))) {
            paid.forEach { p -> Box(Modifier.weight(p.amountSatang.coerceAtLeast(1).toFloat()).fillMaxHeight().background(methodTint(p.method))) }
            if (b.totalSatang > b.completedSatang) Spacer(Modifier.weight((b.totalSatang - b.completedSatang).toFloat()))
        }
        Text("จ่ายแล้ว ${baht(b.completedSatang, decimals = true)} · ยอดรวม ${baht(b.totalSatang, decimals = true)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        c.splitChangeNote?.let { note ->
            Text(note, Modifier.testTag("split-change-note"), style = MaterialTheme.typography.labelLarge, color = Mekha.colors.success)
        }
    }
}

@Composable
private fun BillPanel(c: Checkout, modifier: Modifier, onSplit: () -> Unit, onDiscount: () -> Unit) {
    val b = c.bill
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("สรุปรายการ · ${b.lines.sumOf { it.quantity.toInt() }} ชิ้น")
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            b.lines.forEach { l -> MoneyRow("${l.quantity}× ${l.name}", baht(l.totalSatang, decimals = true)) }
        }
        Spacer(Modifier.height(4.dp))
        MoneyRow("ยอดรวม", baht(b.subtotalSatang, decimals = true))
        Row(Modifier.heightIn(min = 44.dp).clickable(enabled = !c.locked, onClick = onDiscount).testTag("discount-row"), verticalAlignment = Alignment.CenterVertically) {
            val d = b.discount
            Text("ส่วนลด" + when { d == null -> ""; d.percent -> " ${bpToPercent(d.value.toUInt())}%"; else -> "" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (b.discountSatang > 0) "−" + baht(b.discountSatang, decimals = true) else "แตะเพื่อใส่", style = MaterialTheme.typography.bodyLarge, color = if (b.discountSatang > 0) Mekha.colors.success else Mekha.colors.inkFaint)
        }
        if (b.serviceChargeSatang > 0) MoneyRow("ค่าบริการ", baht(b.serviceChargeSatang, decimals = true))
        if (b.vatSatang > 0) MoneyRow("VAT" + if (b.vatIncluded) " · รวมในราคา" else " · แยก", baht(b.vatSatang, decimals = true))
        Spacer(Modifier.height(8.dp))
        Label("ยอดชำระ")
        FitText(
            baht(b.totalSatang, decimals = true),
            Modifier.fillMaxWidth().testTag("bill-total"),
            style = MaterialTheme.typography.displayMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxFontSize = 48.sp,
            minFontSize = 22.sp,
        )
        if (!c.locked) OutlineButton(MekhaIcons.users, "แบ่งจ่าย", Modifier.fillMaxWidth().testTag("split"), onClick = onSplit)
    }
}

@Composable
internal fun MoneyRow(label: String, value: String) {
    Row {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun MethodCard(m: Method, sub: String, c: Checkout, enabled: Boolean, phone: Boolean, modifier: Modifier) {
    val on = c.method == m
    val title = methodName(m.wire)
    val icon = methodIcon(m.wire)
    val tint = methodTint(m.wire)
    if (phone) {
        Column(
            modifier.heightIn(min = 76.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp))
                .border(2.dp, if (on) tint else Color.Transparent, RoundedCornerShape(16.dp))
                .clickable(enabled = enabled) { c.method = m }.padding(horizontal = 6.dp, vertical = 8.dp).testTag("method-$title"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Box(Modifier.size(32.dp).background(if (enabled) tint else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(18.dp), tint = if (enabled) Mekha.colors.onPay else Mekha.colors.inkDisabled)
            }
            FitText(title, style = MaterialTheme.typography.labelLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else Mekha.colors.inkDisabled, minFontSize = 11.sp, textAlign = TextAlign.Center)
        }
        return
    }
    Row(
        modifier.heightIn(min = 84.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp))
            .border(2.dp, if (on) tint else Color.Transparent, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled) { c.method = m }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("method-$title"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(if (enabled) tint else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (enabled) Mekha.colors.onPay else Mekha.colors.inkDisabled)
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

/** Design M02: received and change side by side, quick notes, the keys, and confirm pinned at the bottom. */
@Composable
private fun ColumnScope.PhoneCashPane(c: Checkout) {
    val short = c.receivedSatang < c.due
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val compactHeight = maxHeight < 470.dp
        val body: @Composable ColumnScope.() -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).heightIn(min = if (compactHeight) 68.dp else 80.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = if (compactHeight) 8.dp else 12.dp)) {
                    Label("รับมา")
                    FitText(
                        baht(c.receivedSatang),
                        Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxFontSize = 24.sp,
                        minFontSize = 14.sp,
                        textAlign = TextAlign.End,
                    )
                }
                Column(Modifier.weight(1f).heightIn(min = if (compactHeight) 68.dp else 80.dp).background(if (short) Mekha.colors.errorSoft else Mekha.colors.payCashSoft, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = if (compactHeight) 8.dp else 12.dp)) {
                    Label(if (short) "ยังขาด" else "เงินทอน")
                    FitText(
                        baht(kotlin.math.abs(c.receivedSatang - c.due), decimals = true),
                        Modifier.fillMaxWidth().testTag("change"),
                        style = MaterialTheme.typography.headlineMedium,
                        color = if (short) Mekha.colors.error else MaterialTheme.colorScheme.onSurface,
                        maxFontSize = 24.sp,
                        minFontSize = 14.sp,
                        textAlign = TextAlign.End,
                    )
                }
            }
            QuickNotes(c, 44.dp)
            if (compactHeight) CashKeys(c, Modifier.height(48.dp * 4 + 24.dp), compact = true) else CashKeys(c, Modifier.weight(1f), compact = true)
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (compactHeight) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp), content = body)
            } else {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), content = body)
            }
            ConfirmCash(c, if (compactHeight) 56.dp else 64.dp)
        }
    }
}

@Composable
private fun QuickNotes(c: Checkout, height: androidx.compose.ui.unit.Dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        quickAmounts(c.due).forEach { a ->
            Box(
                Modifier.weight(1f).heightIn(min = height)
                    .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                    .clickable { c.setQuickAmount(a) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                FitText(
                    if (a == c.due) "พอดี" else baht(a).removePrefix("฿"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxFontSize = 18.sp,
                    minFontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** The number keys, sharing whatever height `modifier` gives them. */
@Composable
private fun CashKeys(c: Checkout, modifier: Modifier, compact: Boolean = false) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(listOf("7", "8", "9"), listOf("4", "5", "6"), listOf("1", "2", "3"), listOf("ล้าง", "0", "⌫")).forEach { row ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { k ->
                    Box(
                        Modifier.weight(1f).fillMaxHeight().background(if (k.length == 1 && k != "⌫") MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent, RoundedCornerShape(12.dp))
                            .then(if (k.length > 1 || k == "⌫") Modifier.border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)) else Modifier)
                            .clickable { c.pressCashKey(k) }
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            k == "⌫" -> Icon(MekhaIcons.backspace, "ลบ", tint = MaterialTheme.colorScheme.onSurface)
                            k.length == 1 -> FitText(
                                k,
                                style = TextStyle(fontFamily = DisplayFamily(), fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxFontSize = if (compact) 26.sp else 30.sp,
                                minFontSize = 16.sp,
                                textAlign = TextAlign.Center,
                            )
                            else -> FitText(
                                k,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxFontSize = if (compact) 16.sp else 18.sp,
                                minFontSize = 12.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfirmCash(c: Checkout, height: androidx.compose.ui.unit.Dp) {
    val short = c.receivedSatang < c.due
    Row(
        Modifier.fillMaxWidth().heightIn(min = height).background(if (!short) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(16.dp))
            .clickable(enabled = !short) { c.payCash() }.padding(horizontal = 20.dp, vertical = 8.dp).testTag("confirm-cash"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (!short) MaterialTheme.colorScheme.onPrimary else Mekha.colors.inkDisabled
        FitText("ยืนยันรับเงิน", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = ink, maxFontSize = 22.sp, minFontSize = 14.sp)
        FitText(baht(c.due, decimals = true), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge, color = ink, maxFontSize = 20.sp, minFontSize = 14.sp)
    }
}

@Composable
private fun CashPane(c: Checkout, compact: Boolean) {
    val big = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium
    val short = c.receivedSatang < c.due
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(16.dp)).padding(20.dp)) {
                Label("รับเงินมา")
                FitText(
                    baht(c.receivedSatang, decimals = true),
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxFontSize = 40.sp,
                    minFontSize = 20.sp,
                    textAlign = TextAlign.End,
                )
            }
            Column(Modifier.fillMaxWidth().heightIn(min = 160.dp).background(if (short) Mekha.colors.errorSoft else Mekha.colors.payCashSoft, RoundedCornerShape(16.dp)).padding(20.dp), verticalArrangement = Arrangement.Center) {
                Label(if (short) "ยังขาด" else "เงินทอน")
                FitText(
                    baht(kotlin.math.abs(c.receivedSatang - c.due), decimals = true),
                    Modifier.fillMaxWidth().testTag("change"),
                    style = big,
                    color = if (short) Mekha.colors.error else MaterialTheme.colorScheme.onSurface,
                    maxFontSize = if (compact) 40.sp else 52.sp,
                    minFontSize = 20.sp,
                    textAlign = TextAlign.End,
                )
            }
            ConfirmCash(c, 80.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickNotes(c, 56.dp)
            CashKeys(c, Modifier.height(72.dp * 4 + 24.dp))
        }
    }
}

@Composable
private fun PromptPayPane(c: Checkout, p: PaymentView, compact: Boolean, phone: Boolean) {
    SideBySide(phone, if (compact) 300.dp else 360.dp, first = { m ->
        Column(m.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp))) {
            Row(Modifier.fillMaxWidth().background(Mekha.colors.payPromptpaySoft, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(MekhaIcons.qr, null, tint = Mekha.colors.payPromptpay)
                Text("  พร้อมเพย์", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(maskId(c.promptPayId), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
            }
            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                Qr(p.promptpayPayload ?: "", Modifier.size(if (compact) 240.dp else 300.dp).testTag("promptpay-qr"))
            }
        }
    }) { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.background(Mekha.colors.pendingSoft, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text("รอยืนยันจากแคชเชียร์", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.pending)
            }
            FitText(baht(p.amountSatang, decimals = true), style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.onSurface, minFontSize = 20.sp)
            Text("1. ดูสลิปของลูกค้าว่าโอนสำเร็จ\n2. ยอด ${baht(p.amountSatang, decimals = true)} ตรงกับที่ขึ้นจอ\n3. ชื่อผู้รับเป็นของร้าน", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            PrimaryButton("ยืนยันรับเงิน", Modifier.fillMaxWidth().testTag("confirm-promptpay")) { c.confirm(p) }
            OutlineButton(MekhaIcons.refresh, "เปลี่ยนวิธีจ่าย", Modifier.fillMaxWidth().testTag("change-method")) { c.changeMethod(p) }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
internal fun LightningPane(c: Checkout, p: PaymentView, compact: Boolean, phone: Boolean) {
    val files = LocalFiles.current
    var copied by remember(p.id) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    val invoice = p.lightningInvoice?.takeIf { it.isNotBlank() }
    val copyInvoice: () -> Unit = {
        invoice?.let {
            files.copyText(it)
            copied = true
        }
    }
    var now by remember { mutableStateOf(Clock.System.now().epochSeconds) }
    LaunchedEffect(p.id) { while (true) { delay(1_000); now = Clock.System.now().epochSeconds } }
    val left = ((p.expiresAt ?: now) - now).coerceAtLeast(0)
    LaunchedEffect(p.id, left == 0L) { if (left == 0L && p.expiresAt != null) c.refresh() }
    val total = remember(p.id) { left.coerceAtLeast(1) }
    SideBySide(phone, if (compact) 300.dp else 360.dp, first = { m ->
        Column(m.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp))) {
            Row(Modifier.fillMaxWidth().background(Mekha.colors.payLightningSoft, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(MekhaIcons.bolt, null, tint = Mekha.colors.payLightning)
                Text("  Lightning", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
                Text(c.lightningAddress ?: "", Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.labelSmall, color = Mekha.colors.inkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            }
            Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
                Qr(
                    (p.lightningInvoice ?: "").uppercase(),
                    Modifier.size(if (compact) 240.dp else 300.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = invoice != null, onClick = copyInvoice)
                        .testTag("lightning-qr"),
                )
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp)
                    .clickable(enabled = invoice != null, onClick = copyInvoice)
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (copied) {
                    Icon(MekhaIcons.check, null, Modifier.size(16.dp), tint = Mekha.colors.success)
                    Text(
                        " คัดลอก invoice แล้ว",
                        Modifier.testTag("lightning-copied"),
                        style = MaterialTheme.typography.labelMedium,
                        color = Mekha.colors.success,
                    )
                } else {
                    Icon(MekhaIcons.copy, null, Modifier.size(16.dp), tint = Mekha.colors.inkFaint)
                    Text(
                        " แตะที่ QR เพื่อคัดลอก invoice",
                        style = MaterialTheme.typography.labelMedium,
                        color = Mekha.colors.inkFaint,
                    )
                }
            }
            Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(6.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth((left.toFloat() / total).coerceIn(0f, 1f)).height(6.dp).background(Mekha.colors.payLightning, RoundedCornerShape(3.dp)))
                }
                Text("  " + countdown(left), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }) { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.background(Mekha.colors.pendingSoft, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(MekhaIcons.clock, null, Modifier.size(16.dp), tint = Mekha.colors.pending)
                Text(" รอชำระ", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.pending)
            }
            Label("ยอดเป็น SATS")
            FitText("${p.amountSat ?: 0} sats", style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.onSurface, minFontSize = 20.sp)
            Text("เท่ากับ ${baht(p.amountSatang, decimals = true)}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            p.btcRateThb?.let { Text("เรทที่ใช้ ${baht(it.toLong() * 100)} / BTC", style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.inkFaint) }
            if (c.automatic[p.id] ?: true) {
                Text("ไม่ต้องกดอะไร เมื่อลูกค้าจ่าย สถานะจะเปลี่ยนเอง", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("บริการนี้แจ้งการจ่ายกลับมาไม่ได้ ตรวจในกระเป๋าว่าเงินเข้าแล้วก่อนกดยืนยัน", style = MaterialTheme.typography.bodyMedium, color = Mekha.colors.error)
                PrimaryButton("ได้รับเงินแล้ว", Modifier.fillMaxWidth().testTag("confirm-lightning")) { c.confirm(p) }
            }
            OutlineButton(MekhaIcons.refresh, "เปลี่ยนวิธีจ่าย", Modifier.fillMaxWidth().testTag("change-method")) { c.changeMethod(p) }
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
    AppDialog(onDismiss) {
        Column(Modifier.dialog(420.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
private fun PaySuccess(bill: BillView, change: Long?, onDone: () -> Unit, onReceipt: (paymentId: String) -> Unit) {
    val paid = bill.payments.filter { it.status == "completed" }
    Box(Modifier.fillMaxSize().background(Mekha.colors.nebulaBrush)) {
        Stars(Mekha.colors.star, Modifier.fillMaxSize())
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val phone = maxWidth < PhoneWidth
        val panes: @Composable (@Composable (Modifier) -> Unit, @Composable (Modifier) -> Unit) -> Unit = { a, b ->
            if (phone) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) { a(Modifier.fillMaxWidth()); b(Modifier.fillMaxWidth()) }
            else Row(Modifier.fillMaxSize().padding(64.dp)) { a(Modifier.weight(1f).fillMaxHeight()); b(Modifier.width(380.dp).fillMaxHeight()) }
        }
        panes({ m ->
            Column(m, verticalArrangement = if (phone) Arrangement.spacedBy(16.dp) else Arrangement.SpaceBetween) {
                Column {
                    Row(Modifier.background(Mekha.colors.successSoft, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(MekhaIcons.check, null, Modifier.size(18.dp), tint = Mekha.colors.success)
                        Text(" ชำระเงินสำเร็จ", style = MaterialTheme.typography.labelLarge, color = Mekha.colors.success)
                    }
                    Spacer(Modifier.height(24.dp))
                    Label("ยอดชำระ")
                    FitText(
                        baht(bill.totalSatang, decimals = true),
                        Modifier.fillMaxWidth().testTag("paid-total"),
                        style = TextStyle(fontFamily = DisplayFamily(), fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxFontSize = if (phone) 52.sp else 96.sp,
                        minFontSize = 24.sp,
                    )
                }
                if (change != null && change > 0) Column {
                    Label("เงินทอน")
                    FitText(
                        baht(change, decimals = true),
                        Modifier.fillMaxWidth().testTag("change-given"),
                        style = if (phone) MaterialTheme.typography.displayMedium else MaterialTheme.typography.displayLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxFontSize = if (phone) 40.sp else 72.sp,
                        minFontSize = 22.sp,
                    )
                }
            }
        }) { m ->
            Column(m, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)) {
                paid.forEach { p ->
                    MoneyRow(
                        (p.person?.let { "คนที่ ${it + 1u} · " } ?: "") + methodName(p.method) + (p.amountSat?.let { " · ${it} sats" } ?: ""),
                        baht(p.amountSatang, decimals = true),
                    )
                }
                if (bill.discountSatang > 0) MoneyRow("ส่วนลด", "−" + baht(bill.discountSatang, decimals = true))
                if (bill.vatSatang > 0) MoneyRow("VAT" + if (bill.vatIncluded) " (รวม)" else "", baht(bill.vatSatang, decimals = true))
                Spacer(Modifier.height(16.dp))
                PrimaryButton("เริ่มบิลใหม่", Modifier.fillMaxWidth().testTag("new-bill"), onClick = onDone)
                paid.lastOrNull()?.let { last -> OutlineButton(MekhaIcons.receipt, "พิมพ์ใบเสร็จ", Modifier.fillMaxWidth().testTag("print-receipt")) { onReceipt(last.id) } }
            }
        }
        }
    }
}
