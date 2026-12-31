package com.dk.enough

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val light = lightColorScheme(
    primary = Color(0xFF0F6B54), onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBDF), onPrimaryContainer = Color(0xFF06372B),
    secondaryContainer = Color(0xFFCDEBDF), onSecondaryContainer = Color(0xFF06372B),
    tertiary = Color(0xFF9A4F00), tertiaryContainer = Color(0xFFFFE3C7), onTertiaryContainer = Color(0xFF4A2600),
    background = Color(0xFFF2F6F4), onBackground = Color(0xFF14211C),
    surface = Color(0xFFF2F6F4), onSurface = Color(0xFF14211C),
    surfaceVariant = Color(0xFFDFE8E4), onSurfaceVariant = Color(0xFF4A5B54),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE3EBE7),
    outline = Color(0xFF74857D), outlineVariant = Color(0xFFC9D5CF),
)
private val dark = darkColorScheme(
    primary = Color(0xFF6FD3B2), onPrimary = Color(0xFF00382A),
    primaryContainer = Color(0xFF14493A), onPrimaryContainer = Color(0xFFCDEBDF),
    secondaryContainer = Color(0xFF14493A), onSecondaryContainer = Color(0xFFCDEBDF),
    tertiary = Color(0xFFFFB873), tertiaryContainer = Color(0xFF4F2D08), onTertiaryContainer = Color(0xFFFFE3C7),
    background = Color(0xFF0D1513), onBackground = Color(0xFFE3EDE8),
    surface = Color(0xFF0D1513), onSurface = Color(0xFFE3EDE8),
    surfaceVariant = Color(0xFF26332E), onSurfaceVariant = Color(0xFFA9BBB3),
    surfaceContainer = Color(0xFF16211D), surfaceContainerHigh = Color(0xFF1B2723), surfaceContainerHighest = Color(0xFF26332E),
    outline = Color(0xFF84968E), outlineVariant = Color(0xFF34433D),
)

/** Phone and PC in charts. Checked for colour blindness together, on both backgrounds. */
val phoneColor @Composable get() = if (isSystemInDarkTheme()) Color(0xFF2BA07E) else Color(0xFF12876A)
val pcColor @Composable get() = if (isSystemInDarkTheme()) Color(0xFF9A85F0) else Color(0xFF7A5AD6)

@Composable
fun EnoughTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)

/** "45 min", "1 h 20 min". Anything above zero but under a minute reads "under 1 min". */
fun minutes(ms: Long): String {
    val m = ms.coerceAtLeast(0) / MIN
    return when {
        m == 0L && ms > 0 -> "under 1 min"
        m < 60 -> "$m min"
        m % 60 == 0L -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }
}

fun clock(minuteOfDay: Int) = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)

fun count(n: Int, noun: String) = "$n $noun" + if (n == 1) "" else "s"
