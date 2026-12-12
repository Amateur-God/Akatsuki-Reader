package eu.kanade.tachiyomi.akatsuki

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import eu.kanade.presentation.theme.colorscheme.BaseColorScheme

/**
 * Akatsuki: the Akatsuki Reader theme, from the brand kit (`.github/branding/kit/theme/tokens.json`): obsidian
 * surfaces with Akatsuki Crimson accents. The light variant uses a deeper crimson so text on it stays readable.
 *
 * Roles: primary is the brand mark, tabs and progress; secondary the unread badge and the navigation pill; tertiary
 * the downloaded badge, kept neutral so the two badges stay apart.
 */
internal object AkatsukiColorScheme : BaseColorScheme() {

    override val darkScheme = darkColorScheme(
        primary = Color(0xFFFF1018), // Akatsuki Crimson
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF7F1D1D), // Crimson Muted
        onPrimaryContainer = Color(0xFFFFDAD6),
        inversePrimary = Color(0xFFC0000C),
        secondary = Color(0xFFFF1018),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFF7F1D1D),
        onSecondaryContainer = Color(0xFFFFDAD6),
        tertiary = Color(0xFFF4F4F5),
        onTertiary = Color(0xFF09090B),
        tertiaryContainer = Color(0xFF27272A),
        onTertiaryContainer = Color(0xFFF4F4F5),
        background = Color(0xFF09090B), // Obsidian Black
        onBackground = Color(0xFFF4F4F5), // Text Primary
        surface = Color(0xFF09090B),
        onSurface = Color(0xFFF4F4F5),
        surfaceVariant = Color(0xFF1A1A20), // Elevated Card
        onSurfaceVariant = Color(0xFFA1A1AA), // Text Secondary
        surfaceTint = Color(0xFFFF1018),
        inverseSurface = Color(0xFFF4F4F5),
        inverseOnSurface = Color(0xFF18181B),
        outline = Color(0xFF52525B),
        outlineVariant = Color(0xFF27272A), // Border Subtle
    )

    override val lightScheme = lightColorScheme(
        primary = Color(0xFFC0000C),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDAD6),
        onPrimaryContainer = Color(0xFF410002),
        inversePrimary = Color(0xFFFF5449),
        secondary = Color(0xFFC0000C),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFFDAD6),
        onSecondaryContainer = Color(0xFF410002),
        tertiary = Color(0xFF3F3F46),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE4E4E7),
        onTertiaryContainer = Color(0xFF18181B),
        background = Color(0xFFFAFAFA),
        onBackground = Color(0xFF09090B),
        surface = Color(0xFFFAFAFA),
        onSurface = Color(0xFF09090B),
        surfaceVariant = Color(0xFFF1F1F3),
        onSurfaceVariant = Color(0xFF52525B),
        surfaceTint = Color(0xFFC0000C),
        inverseSurface = Color(0xFF18181B),
        inverseOnSurface = Color(0xFFF4F4F5),
        outline = Color(0xFFA1A1AA),
        outlineVariant = Color(0xFFE4E4E7),
    )
}
