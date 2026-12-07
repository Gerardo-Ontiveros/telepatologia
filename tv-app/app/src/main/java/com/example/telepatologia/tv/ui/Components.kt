package com.example.telepatologia.tv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text

object TvColors {
    val Bg = Color(0xFF0B0F14)
    val Panel = Color(0xFF151B23)
    val Button = Color(0xFF26313F)
    val Accent = Color(0xFF2979FF)
    val FocusRing = Color(0xFFFFFFFF)
    val TextDim = Color(0xFFB0BEC5)
    val Ok = Color(0xFF69F0AE)
    val Warn = Color(0xFFFFD740)
    val Bad = Color(0xFFFF5252)
}

/**
 * Boton para D-pad. El foco SIEMPRE es visible: borde blanco grueso + escala 1.08 + fondo mas claro.
 * (onFocusChanged va antes de clickable para observar el foco del propio clickable.)
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    fontSize: Int = 26,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, label = "btnScale")
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .scale(scale)
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused) (if (primary) TvColors.Accent else Color(0xFF3B4A5E)) else if (primary) Color(0xFF1E4DB7) else TvColors.Button, shape)
            .border(if (focused) 5.dp else 2.dp, if (focused) TvColors.FocusRing else Color(0xFF455A64), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = fontSize.sp, color = Color.White, textAlign = TextAlign.Center)
    }
}

/** Campo de texto con foco visible. En Android TV, OK/Enter sobre el campo abre el teclado en pantalla. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvTextField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    numeric: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Box(modifier) {
        Text(label, fontSize = 22.sp, color = TvColors.TextDim)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 30.sp),
            cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Uri),
            modifier = Modifier
                .padding(top = 34.dp)
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
                .background(TvColors.Panel, shape)
                .border(if (focused) 5.dp else 2.dp, if (focused) TvColors.FocusRing else Color(0xFF455A64), shape)
                .padding(horizontal = 20.dp, vertical = 16.dp),
        )
    }
}
