package io.github.aethermusic.android.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import io.github.aethermusic.android.R
import io.github.aethermusic.android.ui.theme.Aether

@Composable
fun SearchBox(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, onSubmit: () -> Unit = {}) {
    val c = Aether.colors
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), singleLine = true, shape = CircleShape, textStyle = TextStyle(fontSize = 17.sp),
        placeholder = { Text(hint, color = c.textDim, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Sym(R.drawable.ms_search, null) },
        trailingIcon = if (value.isEmpty()) null else ({ SymButton(R.drawable.ms_close, "Clear", { onChange("") }) }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); onSubmit() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = c.surface2, unfocusedContainerColor = c.surface2, unfocusedBorderColor = c.border, focusedBorderColor = c.accent,
        ),
    )
}
