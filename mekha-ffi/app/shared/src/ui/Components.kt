package com.mekha.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mekha.app.ui.theme.Mekha

fun baht(satang: Long, decimals: Boolean = false): String {
    val whole = (satang / 100).toString().reversed().chunked(3).joinToString(",").reversed()
    val cents = (satang % 100).toString().padStart(2, '0')
    return if (decimals || cents != "00") "฿$whole.$cents" else "฿$whole"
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
                    Modifier.weight(1f).heightIn(min = 52.dp).background(Mekha.colors.errorSoft, RoundedCornerShape(12.dp)).clickable(onClick = onConfirm).padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { FitText(action, style = MaterialTheme.typography.labelLarge, color = Mekha.colors.error, minFontSize = 12.sp, textAlign = TextAlign.Center) }
            }
        }
    }
}

@Composable
fun ListRow(
    selected: Boolean,
    onClick: () -> Unit,
    fixedHeight: Boolean = true,
    horizontalPadding: Dp = 16.dp,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = if (fixedHeight) 72.dp else 80.dp)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 10.dp),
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
            Modifier.fillMaxWidth().heightIn(min = 52.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(12.dp))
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
                .padding(horizontal = 16.dp, vertical = 10.dp),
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
        Modifier.heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape)
            .border(1.5.dp, if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 52.dp).then(modifier).clip(RoundedCornerShape(12.dp)).background(if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        FitText(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) MaterialTheme.colorScheme.onPrimary else Mekha.colors.inkDisabled, minFontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
fun OutlineButton(icon: ImageVector?, text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).then(modifier).clip(RoundedCornerShape(12.dp)).border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface)
        FitText(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else Mekha.colors.inkDisabled, minFontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

@Composable
fun TextAction(icon: ImageVector, text: String, tint: Color = MaterialTheme.colorScheme.onSurface, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(Modifier.heightIn(min = 48.dp).then(modifier).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, tint = tint)
        Text(text, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1, softWrap = false)
    }
}
