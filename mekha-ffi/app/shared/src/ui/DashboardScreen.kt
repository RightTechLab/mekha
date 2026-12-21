package com.mekha.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mekha.app.LocalFiles
import com.mekha.app.ui.theme.Mekha
import com.mekha.ffi.Dashboard
import com.mekha.ffi.Period
import com.mekha.ffi.Shop
import com.mekha.ffi.Totals

private val periods = listOf("วันนี้" to Period.Today, "7 วัน" to Period.LastDays(7u), "30 วัน" to Period.LastDays(30u), "90 วัน" to Period.LastDays(90u))
private val thaiMonths = listOf("ม.ค.", "ก.พ.", "มี.ค.", "เม.ย.", "พ.ค.", "มิ.ย.", "ก.ค.", "ส.ค.", "ก.ย.", "ต.ค.", "พ.ย.", "ธ.ค.")

/** "2026-12-03" as "3 ธ.ค.". */
internal fun shortDate(day: String): String {
    val (_, m, d) = day.split("-").map { it.toInt() }
    return "$d ${thaiMonths[m - 1]}"
}

/** "▲ 12.4% จาก 30 วันก่อน", or null when there is nothing to compare. */
internal fun change(now: Long, before: Long, days: Int): Pair<String, Boolean>? {
    if (before == 0L) return null
    val permille = (now - before) * 1000 / before
    val up = permille >= 0
    val abs = if (up) permille else -permille
    return "${if (up) "▲" else "▼"} ${abs / 10}.${abs % 10}% จาก $days วันก่อน" to up
}

/** Gridline top in satang: three even steps of 1, 2, 2.5 or 5 times a power of ten baht. */
private fun gridTop(maxSatang: Long): Long {
    val baht = (maxSatang + 99) / 100
    var scale = 1L
    while (true) {
        for (m in listOf(10L, 20L, 25L, 50L)) {
            val step = m * scale / 10
            if (step > 0 && step * 3 >= baht) return step * 3 * 100
        }
        scale *= 10
    }
}

private fun axis(satang: Long): String {
    val baht = satang / 100
    return when {
        baht >= 1000 && baht % 1000 == 0L -> "${baht / 1000}k"
        baht >= 1000 -> "${baht / 100 / 10.0}k"
        else -> "$baht"
    }
}

@Composable
fun DashboardScreen(shop: Shop) {
    var period by remember { mutableStateOf<Period>(Period.Today) }
    var methods by remember { mutableStateOf(emptySet<String>()) }
    var cashier by remember { mutableStateOf<String?>(null) }
    val d = remember(period, methods, cashier) { shop.dashboard(period, methods.toList(), cashier) }
    val files = LocalFiles.current
    val title: @Composable (Boolean) -> Unit = { phone ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ภาพรวม", Modifier.weight(1f), style = if (phone) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
            OutlineButton(MekhaIcons.download, "Export CSV", Modifier.testTag("export-csv")) {
                files.share(exportFile("mekha-${d.from}-${d.to}.csv", shop.transactionsCsv(period, methods.toList(), cashier)))
            }
        }
    }
    val days = (period as? Period.LastDays)?.days?.toInt() ?: 1
    fun toggle(m: String?) {
        methods = when {
            m == null -> emptySet()
            m in methods -> methods - m
            else -> methods + m
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val phone = maxWidth < PhoneWidth
        val filters: @Composable () -> Unit = {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                periods.forEach { (label, p) -> Pill(label, period == p) { period = p } }
                Box(Modifier.padding(horizontal = 8.dp).width(1.dp).height(32.dp).background(MaterialTheme.colorScheme.outlineVariant))
                Pill("ทุกวิธี", methods.isEmpty()) { toggle(null) }
                Method.entries.map { it.wire }.forEach { m -> DotPill(methodName(m), methodTint(m), m in methods, "filter-$m") { toggle(m) } }
                Box(Modifier.padding(horizontal = 8.dp).width(1.dp).height(32.dp).background(MaterialTheme.colorScheme.outlineVariant))
                StaffFilter(shop, cashier) { cashier = it }
            }
        }
        if (phone) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                title(true)
                filters()
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 112.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Sales(d, days, Modifier.weight(1f), phone = true)
                    Average(d, days, Modifier.weight(1f), phone = true)
                }
                Shares(d, Modifier.fillMaxWidth())
                Card("ยอดขาย" + if (d.hourly) "รายชั่วโมง" else "รายวัน", currentLabel(d), Modifier.fillMaxWidth().height(260.dp)) { Bars(d, Modifier.fillMaxSize()) }
                Best(d, Modifier.fillMaxWidth())
            }
        } else {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                title(false)
                filters()
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 156.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Sales(d, days, Modifier.weight(1f), phone = false)
                    Average(d, days, Modifier.weight(1f), phone = false)
                    Shares(d, Modifier.weight(1.6f).fillMaxHeight())
                }
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Card("ยอดขาย" + if (d.hourly) "รายชั่วโมง" else "รายวัน", currentLabel(d), Modifier.weight(2f).fillMaxHeight()) { Bars(d, Modifier.fillMaxSize()) }
                    Best(d, Modifier.weight(1.6f).fillMaxHeight())
                }
            }
        }
    }
}

private fun currentLabel(d: Dashboard): String {
    val now = d.bars.firstOrNull { it.current } ?: return ""
    return (if (d.hourly) "ชั่วโมงนี้ " else "วันนี้ ") + baht(now.satang)
}

@Composable
private fun Card(title: String, aside: String, modifier: Modifier, stackHeader: Boolean = false, content: @Composable () -> Unit) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (stackHeader && aside.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint, maxLines = 1, softWrap = false)
                Text(aside, style = MaterialTheme.typography.labelSmall, color = Mekha.colors.inkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(aside, style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint, maxLines = 1, softWrap = false)
            }
        }
        content()
    }
}

@Composable
private fun Figure(text: String, tag: String, phone: Boolean) {
    FitText(
        text,
        Modifier.fillMaxWidth().testTag(tag),
        style = if (phone) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineLarge,
        color = MaterialTheme.colorScheme.onSurface,
        minFontSize = 14.sp,
    )
}

@Composable
private fun Delta(now: Long, before: Totals?, pick: (Totals) -> Long, days: Int, tag: String) {
    val c = before?.let { change(now, pick(it), days) } ?: return
    Text(c.first, Modifier.testTag(tag), style = MaterialTheme.typography.labelMedium, color = if (c.second) Mekha.colors.success else Mekha.colors.inkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Sales(d: Dashboard, days: Int, modifier: Modifier, phone: Boolean) {
    Card("ยอดขาย", if (d.from == d.to) shortDate(d.to) else "${shortDate(d.from)} ถึง ${shortDate(d.to)}", modifier.fillMaxHeight(), stackHeader = phone && d.from != d.to) {
        Figure(baht(d.now.netSatang), "sales-net", phone)
        Delta(d.now.netSatang, d.before, { it.netSatang }, days, "sales-delta")
    }
}

@Composable
private fun Average(d: Dashboard, days: Int, modifier: Modifier, phone: Boolean) {
    Card("เฉลี่ยต่อบิล", "${d.now.billCount} บิล", modifier.fillMaxHeight()) {
        Figure(baht(d.now.averageSatang), "sales-average", phone)
        Delta(d.now.averageSatang, d.before, { it.averageSatang }, days, "average-delta")
    }
}

@Composable
private fun Shares(d: Dashboard, modifier: Modifier) {
    val total = d.byMethod.sumOf { it.satang }
    Card("สัดส่วนวิธีชำระ", "ตามยอดเงิน", modifier) {
        Row(Modifier.fillMaxWidth().height(20.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (total == 0L) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(6.dp)))
            d.byMethod.filter { it.satang > 0 }.forEach { m -> Box(Modifier.weight(m.satang.toFloat()).fillMaxHeight().background(methodTint(m.method), RoundedCornerShape(6.dp))) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            d.byMethod.forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("share-${m.method}")) {
                    Box(Modifier.size(8.dp).background(methodTint(m.method), RoundedCornerShape(2.dp)))
                    Text(" ${methodName(m.method)} ", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                    Text(baht(m.satang), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
                    Text(" ${if (total == 0L) 0 else m.satang * 100 / total}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun Bars(d: Dashboard, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val label = MaterialTheme.typography.labelSmall.copy(color = Mekha.colors.inkFaint)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val bar = Mekha.colors.lavender
    val now = MaterialTheme.colorScheme.primary
    val top = gridTop(d.bars.maxOfOrNull { it.satang } ?: 0)
    val n = d.bars.size
    val every = if (d.hourly) 6 else maxOf(1, (n + 4) / 5)
    val ticks = (0 until n step every).filter { it == 0 || n - 1 - it >= every / 2 }.toSet() + (n - 1)
    Canvas(modifier.testTag("bars")) {
        val left = 36.dp.toPx()
        val bottom = size.height - 24.dp.toPx()
        val ceiling = 8.dp.toPx()
        for (i in 0..3) {
            val y = bottom - (bottom - ceiling) * i / 3
            drawLine(grid, Offset(left, y), Offset(size.width, y), 1.dp.toPx())
            drawText(measurer, axis(top * i / 3), Offset(0f, y - 8.dp.toPx()), label)
        }
        val slot = (size.width - left) / n
        val w = minOf(slot * 0.7f, 24.dp.toPx())
        d.bars.forEachIndexed { i, b ->
            val x = left + slot * i + (slot - w) / 2
            val h = (bottom - ceiling) * b.satang / top
            if (b.satang > 0) drawRoundRect(if (b.current) now else bar, Offset(x, bottom - h), Size(w, h), CornerRadius(minOf(4.dp.toPx(), w / 2)))
            if (i in ticks) {
                val text = when {
                    d.hourly -> b.key
                    i == 0 || i == n - 1 -> shortDate(b.key)
                    else -> b.key.takeLast(2).trimStart('0')
                }
                val m = measurer.measure(text, label)
                val tx = (x + w / 2 - m.size.width / 2).coerceIn(left, size.width - m.size.width)
                drawText(m, topLeft = Offset(tx, bottom + 4.dp.toPx()))
            }
        }
    }
}

@Composable
private fun Best(d: Dashboard, modifier: Modifier) {
    Card("เมนูขายดี", "จำนวน · ยอดเงิน", modifier) {
        if (d.top.isEmpty()) Empty("ยังไม่มียอดขายในช่วงนี้")
        val first = d.top.firstOrNull()?.quantity?.coerceAtLeast(1u) ?: 1u
        d.top.forEachIndexed { i, t ->
            Column(Modifier.testTag("top-$i").semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("0${i + 1}  ", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
                    Text(t.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${t.quantity}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(" · ${baht(t.revenueSatang)}", style = MaterialTheme.typography.labelMedium, color = Mekha.colors.inkFaint)
                }
                Box(Modifier.fillMaxWidth().height(6.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth(t.quantity.toFloat() / first.toFloat()).fillMaxHeight().background(Mekha.colors.lavender, RoundedCornerShape(3.dp)))
                }
            }
        }
    }
}
