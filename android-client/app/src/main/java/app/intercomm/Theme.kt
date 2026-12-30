package app.intercomm

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em

/** Colours and type from the design linked in plan.md. The design has one dark look only. */
object Ink {
    val Background = Color(0xFF121416)
    val Panel = Color(0xFF1E2225)
    val Control = Color(0xFF2B3034)
    val Avatar = Color(0xFF3D444A)
    val Outline = Color(0xFF7C848B)
    val Text = Color(0xFFF4F2ED)
    val Dim = Color(0xFFB0B5BA)
    val Warning = Color(0xFFFFB4A8)
    val OnShift = Color(0xFF7EDB94)
    val Unread = Color(0xFF62BCFF)
    val Red = Color(0xFFC92A2A)
    /** The server gives each group a number, which picks its colour. */
    val Groups = listOf(
        Color(0xFFFF86B0), Color(0xFFFFD23F), Color(0xFF62BCFF), Color(0xFFFFA25C), Color(0xFFB9A2FF), Color(0xFF5FE0D0),
    )
}

private val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)
private val BarlowSemiCondensed = FontFamily(Font(R.font.barlow_semi_condensed_bold, FontWeight.Bold))

fun heading(size: TextUnit, color: Color = Ink.Text) = TextStyle(
    fontFamily = BarlowSemiCondensed, fontWeight = FontWeight.Bold, fontSize = size, lineHeight = 1.1.em, color = color,
)

fun body(size: TextUnit, color: Color = Ink.Text, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = Barlow, fontWeight = weight, fontSize = size, lineHeight = 1.4.em, color = color,
)
