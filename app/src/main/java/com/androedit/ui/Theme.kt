package com.androedit.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** An editing room with the lights down: neutral greys, paper-white type, and grease-pencil orange for the cut. */
object Tone {
    val ink = Color(0xFF17181C)
    val bench = Color(0xFF202228)
    val raised = Color(0xFF2B2E36)
    val line = Color(0xFF3A3E48)
    val paper = Color(0xFFF1EDE6)
    val muted = Color(0xFFA9A8A6)
    val pencil = Color(0xFFFF6A3D)
    val onPencil = Color(0xFF231008)

    // One colour per kind of track
    val film = Color(0xFF7F93A6)
    val sound = Color(0xFF5FA98F)
    val words = Color(0xFFE0B04C)
    val speech = Color(0xFFE79AB4)
    val cover = Color(0xFFB08BC9)
    val effect = Color(0xFF6FB7D6)
    val alert = Color(0xFFFF8A80)
}

@Composable
fun AndroEditTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Tone.pencil, onPrimary = Tone.onPencil,
            primaryContainer = Color(0xFF4A2618), onPrimaryContainer = Color(0xFFFFD9CB),
            secondary = Tone.film, onSecondary = Tone.ink,
            secondaryContainer = Tone.raised, onSecondaryContainer = Tone.paper,
            background = Tone.ink, onBackground = Tone.paper,
            surface = Tone.bench, onSurface = Tone.paper,
            surfaceVariant = Tone.raised, onSurfaceVariant = Tone.muted,
            surfaceContainer = Tone.bench, surfaceContainerHigh = Tone.raised, surfaceContainerHighest = Tone.raised,
            surfaceContainerLow = Tone.bench,
            outline = Tone.line, outlineVariant = Tone.line, error = Tone.alert,
        ),
        shapes = Shapes(small = RoundedCornerShape(6.dp), medium = RoundedCornerShape(10.dp), large = RoundedCornerShape(16.dp)),
        typography = Typography(
            headlineLarge = TextStyle(fontWeight = FontWeight.Black, fontSize = 34.sp, lineHeight = 38.sp, letterSpacing = (-0.8).sp),
            headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp),
            titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
            titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
            bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
            labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
            labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp),
        ),
        content = content,
    )
}
