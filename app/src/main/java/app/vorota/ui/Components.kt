package app.vorota.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Палитра интерфейса: тёмная, контрастная — для экрана в машине днём и ночью. */
object Palette {
    val bgTop = Color(0xFF111A33)
    val bgBottom = Color(0xFF070B16)
    val surface = Color(0xFF151D33)
    val surfaceHi = Color(0xFF1D2742)
    val stroke = Color(0x1FFFFFFF)
    val text = Color(0xFFF4F6FB)
    val muted = Color(0xFF9AA6C4)
    val faint = Color(0xFF66718F)
    val ok = Color(0xFF34D17A)
    val error = Color(0xFFFF6B7A)
    val accent = Color(0xFF6E8BFF)
}

object Type {
    val display = TextStyle(color = Palette.text, fontSize = 40.sp, fontWeight = FontWeight.Bold, lineHeight = 46.sp)
    val title = TextStyle(color = Palette.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    val body = TextStyle(color = Palette.text, fontSize = 18.sp, lineHeight = 26.sp)
    val muted = TextStyle(color = Palette.muted, fontSize = 16.sp, lineHeight = 22.sp)
    val label = TextStyle(color = Palette.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
    val button = TextStyle(color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
fun Icon(@DrawableRes res: Int, size: Dp, tint: Color = Palette.text, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(res),
        contentDescription = null,
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier.size(size),
    )
}

/** Круглая кнопка-иконка в шапке. */
@Composable
fun RoundIconButton(@DrawableRes res: Int, onClick: () -> Unit, spinning: Boolean = false) {
    val angle = if (spinning) {
        val t = rememberInfiniteTransition(label = "spin")
        val a by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "a")
        a
    } else 0f
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(Palette.surfaceHi)
            .border(1.dp, Palette.stroke, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(res, 26.dp, Palette.text, Modifier.rotate(angle))
    }
}

/** Кнопка-«таблетка». */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    @DrawableRes icon: Int? = null,
    filled: Boolean = true,
    color: Color = Palette.accent,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (filled) color else Color.Transparent)
            .border(1.dp, if (filled) Color.Transparent else Palette.stroke, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, 20.dp, Palette.text)
            Spacer(Modifier.width(10.dp))
        }
        BasicText(text, style = Type.button)
    }
}

/** Крутилка: дуга, которая вращается. */
@Composable
fun Spinner(size: Dp, color: Color = Palette.text, stroke: Dp = 3.dp, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "spinner")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "angle")
    val sweep by t.animateFloat(
        40f, 260f,
        infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Reverse),
        label = "sweep",
    )
    Canvas(modifier.size(size)) {
        val w = stroke.toPx()
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = sweep,
            useCenter = false,
            style = Stroke(width = w, cap = StrokeCap.Round),
            topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
            size = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w),
        )
    }
}
