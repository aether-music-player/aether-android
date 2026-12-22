package io.github.aethermusic.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aethermusic.android.R
import io.github.aethermusic.android.data.describe
import io.github.aethermusic.android.ui.LocalNav
import io.github.aethermusic.android.ui.theme.Aether
import kotlinx.coroutines.launch
import java.io.IOException

val Corner = RoundedCornerShape(8.dp)
val Gutter = 12.dp

@Composable
fun Sym(@DrawableRes icon: Int, description: String?, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = Aether.colors.textDim) {
    Icon(painterResource(icon), description, modifier.size(size), tint)
}

@Composable
fun SymButton(
    @DrawableRes icon: Int, description: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = Aether.colors.textDim, enabled: Boolean = true,
) {
    IconButton(onClick, modifier.alpha(if (enabled) 1f else 0.4f), enabled) { Sym(icon, description, size = size, tint = tint) }
}

/** The web UI's white square button. [active] marks a filter that is on. */
@Composable
fun BoxButton(
    @DrawableRes icon: Int, description: String, onClick: () -> Unit,
    active: Boolean = false, tint: Color = Aether.colors.accent, enabled: Boolean = true,
) {
    val c = Aether.colors
    Box(
        Modifier.size(40.dp).alpha(if (enabled) 1f else 0.4f).clip(Corner).background(c.surface2).background(if (active) c.accentSoft else Color.Transparent)
            .border(1.dp, c.border, Corner).clickable(enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Sym(icon, description, size = 20.dp, tint = tint) }
}

data class Choice<T>(val value: T, val label: String, @param:DrawableRes val icon: Int? = null)

/** Buttons joined into one box, of which one is chosen. */
@Composable
fun <T> Segments(choices: List<Choice<T>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier, iconsOnly: Boolean = false) {
    val c = Aether.colors
    Row(modifier.height(40.dp).clip(Corner).background(c.surface2).border(1.dp, c.border, Corner)) {
        choices.forEachIndexed { i, choice ->
            val on = choice.value == selected
            if (i > 0) VerticalDivider(color = c.border)
            Row(
                Modifier.fillMaxHeightCompat().background(if (on) c.accentSoft else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onSelect(choice.value) }.padding(horizontal = if (iconsOnly) 15.dp else 13.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                val tint = if (on) c.accent else c.textDim
                choice.icon?.let { Sym(it, if (iconsOnly) choice.label else null, size = 18.dp, tint = tint) }
                if (!iconsOnly) Text(choice.label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

private fun Modifier.fillMaxHeightCompat() = height(40.dp)

@Composable
fun LayoutSwitch(list: Boolean, onChange: (Boolean) -> Unit) = Segments(
    listOf(Choice(true, "List", R.drawable.ms_view_list), Choice(false, "Grid", R.drawable.ms_grid_view)), list, onChange, iconsOnly = true,
)

data class MenuEntry(val label: String, @param:DrawableRes val icon: Int, val divided: Boolean = false, val danger: Boolean = false, val onClick: () -> Unit)

@Composable
fun Menu(open: Boolean, onClose: () -> Unit, entries: List<MenuEntry>) {
    val c = Aether.colors
    DropdownMenu(open, onClose, containerColor = c.surface2, border = BorderStroke(1.dp, c.border), shape = Corner) {
        entries.forEach { e ->
            if (e.divided) HorizontalDivider(color = c.border)
            DropdownMenuItem(
                text = { Text(e.label, fontSize = 15.sp, color = if (e.danger) c.danger else c.text) },
                leadingIcon = { Sym(e.icon, null, size = 20.dp, tint = if (e.danger) c.danger else c.textDim) },
                onClick = { onClose(); e.onClick() },
            )
        }
    }
}

@Composable
fun Wordmark(size: TextUnit, color: Color = Aether.colors.text, accent: Color = Aether.colors.brandAccent) {
    Text(
        buildAnnotatedString { append("A"); withStyle(SpanStyle(accent)) { append("e") }; append("ther") },
        color = color, fontSize = size, fontWeight = FontWeight.ExtraBold,
    )
}

/** The frame of every page: a header with a way back, a title with its counts, and the page's buttons. */
@Composable
fun Page(
    title: String = "",
    summary: String = "",
    detail: Boolean = false,
    onBack: (() -> Unit)? = null,
    titleActions: @Composable RowScope.() -> Unit = {},
    actions: (@Composable () -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val nav = LocalNav.current
    val c = Aether.colors
    Column(Modifier.fillMaxSize().background(c.background).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = Gutter), verticalAlignment = Alignment.CenterVertically) {
            SymButton(
                if (detail) R.drawable.ms_arrow_back else R.drawable.ms_menu, if (detail) "Back" else "Browse",
                onClick = {
                    when {
                        onBack != null -> onBack()
                        detail -> nav.popBackStack()
                        else -> nav.popBackStack("home", inclusive = false)
                    }
                },
                tint = c.accent,
            )
            Column(Modifier.weight(1f).padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
                if (title.isNotEmpty()) {
                    Text(title, Modifier.semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (summary.isNotEmpty()) Text(summary, fontSize = 14.sp, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = titleActions)
        }
        if (actions != null) {
            FlowRow(
                Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { actions() }
        }
        HorizontalDivider(color = c.border)
        Box(Modifier.weight(1f).fillMaxWidth(), content = content)
    }
}

@Composable
fun HScroll(content: @Composable RowScope.() -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), content = content)

@Composable
fun Busy(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(32.dp), Aether.colors.accent) }
}

@Composable
fun Notice(@DrawableRes icon: Int, text: String, hint: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    val c = Aether.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Sym(icon, null, size = 48.dp)
        Text(text, color = c.text, fontSize = 16.sp, textAlign = TextAlign.Center)
        if (hint != null) Text(hint, color = c.textDim, fontSize = 14.sp, textAlign = TextAlign.Center)
        if (action != null) QuietButton(action, onClick = onAction)
    }
}

@Composable
fun Failure(message: String, retry: () -> Unit) = Notice(R.drawable.ms_warning, message, action = "Try again", onAction = retry)

@Composable
fun PrimaryButton(label: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, modifier.heightIn(min = 44.dp), enabled, shape = Corner, contentPadding = PaddingValues(horizontal = 16.dp)) {
        if (icon != null) {
            Icon(painterResource(icon), null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun QuietButton(label: String, @DrawableRes icon: Int? = null, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val c = Aether.colors
    val tint = if (danger) c.danger else c.accent
    Row(
        Modifier.heightIn(min = 44.dp).alpha(if (enabled) 1f else 0.4f).clip(Corner).background(c.surface2).border(1.dp, c.border, Corner)
            .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Sym(icon, null, size = 18.dp, tint = tint)
        Text(label, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String,
    modifier: Modifier = Modifier, placeholder: String? = null, password: Boolean = false, singleLine: Boolean = true,
    keyboard: KeyboardType = KeyboardType.Text, ime: ImeAction = ImeAction.Next, onDone: (() -> Unit)? = null,
) {
    val c = Aether.colors
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, placeholder = placeholder?.let { { Text(it, color = c.textDim) } },
        singleLine = singleLine, shape = Corner, textStyle = TextStyle(fontSize = 16.sp),
        visualTransformation = if (password && !shown) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else keyboard, imeAction = ime,
            autoCorrectEnabled = if (password || keyboard != KeyboardType.Text) false else null,
        ),
        keyboardActions = if (onDone == null) KeyboardActions.Default else KeyboardActions { onDone() },
        trailingIcon = if (!password) null else ({
            SymButton(if (shown) R.drawable.ms_visibility_off else R.drawable.ms_visibility, if (shown) "Hide password" else "Show password", { shown = !shown })
        }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = c.surface2, unfocusedContainerColor = c.surface2, unfocusedBorderColor = c.border, focusedBorderColor = c.accent,
        ),
    )
}

@Composable
fun SwitchRow(title: String, hint: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val c = Aether.colors
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).toggleable(checked, enabled, Role.Switch, onValueChange = onChange).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (hint != null) Text(hint, color = c.textDim, fontSize = 13.sp)
        }
        Switch(checked, null, enabled = enabled)
    }
}

/** A dialog whose confirm button runs [action]; it stays open and says why when that fails. */
@Composable
fun ActionDialog(
    title: String, confirm: String, onClose: () -> Unit, enabled: Boolean = true, danger: Boolean = false,
    action: suspend () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    val c = Aether.colors
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content()
                error?.let { Text(it, color = c.danger, fontSize = 14.sp) }
            }
        },
        confirmButton = {
            TextButton(enabled = enabled && !busy, onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        action()
                        onClose()
                    } catch (e: IOException) {
                        error = e.describe()
                    } finally {
                        busy = false
                    }
                }
            }) { Text(confirm, color = if (danger) c.danger else Color.Unspecified, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClose, enabled = !busy) { Text("Cancel") } },
        containerColor = c.surface, shape = RoundedCornerShape(12.dp), modifier = Modifier.widthIn(max = 480.dp),
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onClose: () -> Unit, danger: Boolean = true, action: suspend () -> Unit) =
    ActionDialog(title, confirm, onClose, danger = danger, action = action) { Text(text, color = Aether.colors.textDim) }

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, size: TextUnit = 18.sp) =
    Text(text, modifier.semantics { heading() }, color = Aether.colors.text, fontSize = size, fontWeight = FontWeight.SemiBold)
