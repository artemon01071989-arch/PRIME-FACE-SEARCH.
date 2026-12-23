package ua.prime.facesearch

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * The 8 supported visual themes.
 *
 * Each theme provides a complete Material 3 color scheme (dark + light) so the
 * whole app can be re-skinned at runtime without a restart.
 */
enum class AppTheme(val displayName: String) {
    EYE_OF_GOD("Око Бога"),
    UKRAINE("Україна"),
    STEALTH("Stealth"),
    INTEL("Intel"),
    ECHELON("Echelon"),
    CYBER_GRID("Cyber Grid"),
    NEON_MATRIX("Neon Matrix"),
    QUANTUM("Quantum");

    companion object {
        fun fromName(name: String): AppTheme =
            entries.firstOrNull { it.name == name } ?: EYE_OF_GOD
    }
}

private val EyeOfGodDark = darkColorScheme(
    primary = Color(0xFFE9B949),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFF8B7355),
    background = Color(0xFF0A0A0A),
    surface = Color(0xFF141414),
    onBackground = Color(0xFFF4F4F4),
    onSurface = Color(0xFFF4F4F4)
)

private val UkraineDark = darkColorScheme(
    primary = Color(0xFF1E5BB8),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFFE9B949),
    background = Color(0xFF0A0E14),
    surface = Color(0xFF121820),
    onBackground = Color(0xFFF0F4FA),
    onSurface = Color(0xFFF0F4FA)
)

private val StealthDark = darkColorScheme(
    primary = Color(0xFF808080),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFF404040),
    background = Color(0xFF050505),
    surface = Color(0xFF0F0F0F),
    onBackground = Color(0xFFE0E0E0),
    onSurface = Color(0xFFE0E0E0)
)

private val IntelDark = darkColorScheme(
    primary = Color(0xFF1A3A6B),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF4A90D9),
    background = Color(0xFF080C14),
    surface = Color(0xFF0E1420),
    onBackground = Color(0xFFDCE4F0),
    onSurface = Color(0xFFDCE4F0)
)

private val EchelonDark = darkColorScheme(
    primary = Color(0xFFE9B949),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFFB8860B),
    background = Color(0xFF080808),
    surface = Color(0xFF121212),
    onBackground = Color(0xFFF4F4F4),
    onSurface = Color(0xFFF4F4F4)
)

private val CyberGridDark = darkColorScheme(
    primary = Color(0xFF00E5FF),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFF00B8D4),
    background = Color(0xFF04080C),
    surface = Color(0xFF081018),
    onBackground = Color(0xFFE0F7FA),
    onSurface = Color(0xFFE0F7FA)
)

private val NeonMatrixDark = darkColorScheme(
    primary = Color(0xFF00FF41),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFF00C853),
    background = Color(0xFF000500),
    surface = Color(0xFF001000),
    onBackground = Color(0xFFB9F6CA),
    onSurface = Color(0xFFB9F6CA)
)

private val QuantumDark = darkColorScheme(
    primary = Color(0xFFBB86FC),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFF03DAC6),
    background = Color(0xFF08040C),
    surface = Color(0xFF100818),
    onBackground = Color(0xFFE8E0F0),
    onSurface = Color(0xFFE8E0F0)
)

fun colorSchemeFor(theme: AppTheme) = when (theme) {
    AppTheme.EYE_OF_GOD -> EyeOfGodDark
    AppTheme.UKRAINE -> UkraineDark
    AppTheme.STEALTH -> StealthDark
    AppTheme.INTEL -> IntelDark
    AppTheme.ECHELON -> EchelonDark
    AppTheme.CYBER_GRID -> CyberGridDark
    AppTheme.NEON_MATRIX -> NeonMatrixDark
    AppTheme.QUANTUM -> QuantumDark
}

@Composable
fun PrimeFaceSearchTheme(theme: AppTheme, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colorSchemeFor(theme), content = content)
}
