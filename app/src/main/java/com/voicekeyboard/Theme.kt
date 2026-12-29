package com.voicekeyboard

import android.content.Context
import android.graphics.Color

/** Colour palette of one keyboard theme. */
data class KeyboardTheme(
    val id: String,
    val nameRes: Int,
    val bg: Int,
    val bg2: Int,
    val panel: Int,
    val key: Int,
    val keyPressed: Int,
    val special: Int,
    val specialPressed: Int,
    val accent: Int,
    val accentPressed: Int,
    val text: Int,
    val hint: Int,
    val light: Boolean = false,
)

object Themes {
    private val list = listOf(
        KeyboardTheme(
            "midnight", R.string.theme_midnight,
            0xFF14161B.toInt(), 0xFF0B0D12.toInt(), 0xFF20232B.toInt(),
            0xFF2C303A.toInt(), 0xFF464C5A.toInt(), 0xFF1F2229.toInt(), 0xFF353A46.toInt(),
            0xFF3D8BFD.toInt(), 0xFF2E70D8.toInt(), 0xFFF3F4F6.toInt(), 0xFF8B90A0.toInt()
        ),
        KeyboardTheme(
            "ocean", R.string.theme_ocean,
            0xFF0D1B24.toInt(), 0xFF07141C.toInt(), 0xFF18303D.toInt(),
            0xFF1F4152.toInt(), 0xFF2E6076.toInt(), 0xFF142B37.toInt(), 0xFF24475A.toInt(),
            0xFF22D3EE.toInt(), 0xFF0FA5BD.toInt(), 0xFFEAF7FB.toInt(), 0xFF86A9B8.toInt()
        ),
        KeyboardTheme(
            "neon", R.string.theme_neon,
            0xFF17122B.toInt(), 0xFF0C0819.toInt(), 0xFF241C42.toInt(),
            0xFF2E2454.toInt(), 0xFF463880.toInt(), 0xFF1D1736.toInt(), 0xFF352A63.toInt(),
            0xFFE040FB.toInt(), 0xFFB02AC9.toInt(), 0xFFF5F0FF.toInt(), 0xFFA99BCB.toInt()
        ),
        KeyboardTheme(
            "sunset", R.string.theme_sunset,
            0xFF1E1418.toInt(), 0xFF120B0E.toInt(), 0xFF2C1E22.toInt(),
            0xFF3A282C.toInt(), 0xFF553B40.toInt(), 0xFF241A1D.toInt(), 0xFF3E2E31.toInt(),
            0xFFFF7A3D.toInt(), 0xFFDB5C22.toInt(), 0xFFFDF1EC.toInt(), 0xFFB39790.toInt()
        ),
        KeyboardTheme(
            "forest", R.string.theme_forest,
            0xFF101A15.toInt(), 0xFF08110D.toInt(), 0xFF1B2B23.toInt(),
            0xFF24392F.toInt(), 0xFF355648.toInt(), 0xFF16241D.toInt(), 0xFF2A4437.toInt(),
            0xFF34D399.toInt(), 0xFF1BA874.toInt(), 0xFFEDFBF4.toInt(), 0xFF87A798.toInt()
        ),
        KeyboardTheme(
            "sakura", R.string.theme_sakura,
            0xFFFDEEF4.toInt(), 0xFFF6D6E4.toInt(), 0xFFFFFFFF.toInt(),
            0xFFFFFFFF.toInt(), 0xFFF2C6D8.toInt(), 0xFFFBE3EC.toInt(), 0xFFEFAFC8.toInt(),
            0xFFE5488A.toInt(), 0xFFC42E6E.toInt(), 0xFF3D2631.toInt(), 0xFF8A6B79.toInt(),
            light = true
        ),
        KeyboardTheme(
            "mono", R.string.theme_mono,
            0xFF0A0A0A.toInt(), 0xFF000000.toInt(), 0xFF161616.toInt(),
            0xFF222222.toInt(), 0xFF3A3A3A.toInt(), 0xFF151515.toInt(), 0xFF2E2E2E.toInt(),
            0xFFE5E7EB.toInt(), 0xFFB9BDC4.toInt(), 0xFFF5F5F5.toInt(), 0xFF8A8A8A.toInt()
        ),
        KeyboardTheme(
            "light", R.string.theme_light,
            0xFFEEF2F8.toInt(), 0xFFD9E2EF.toInt(), 0xFFFFFFFF.toInt(),
            0xFFFFFFFF.toInt(), 0xFFCBD5E3.toInt(), 0xFFE1E8F1.toInt(), 0xFFBCC8D9.toInt(),
            0xFF2F7CF6.toInt(), 0xFF1F62D1.toInt(), 0xFF1B1F27.toInt(), 0xFF6B7382.toInt(),
            light = true
        ),
    )

    val all: List<KeyboardTheme> get() = list
    val default: KeyboardTheme get() = list[0]
    fun byId(id: String?): KeyboardTheme = list.firstOrNull { it.id == id } ?: list[0]
}

// Colour effects.
const val EFFECT_NONE = "none"
const val EFFECT_GRADIENT = "gradient"
const val EFFECT_GLOW = "glow"
const val EFFECT_PULSE = "pulse"

/** User settings of the keyboard, stored in SharedPreferences. */
data class KbSettings(
    val themeId: String = Themes.default.id,
    val effect: String = EFFECT_NONE,
    val radiusId: String = "soft",
    val heightId: String = "normal",
    val fontSizeId: String = "normal",
    val vibration: Boolean = true,
    val sound: Boolean = false,
    val numberRow: Boolean = false,
) {
    val theme: KeyboardTheme get() = Themes.byId(themeId)

    val radiusDp: Int
        get() = when (radiusId) {
            "round" -> 18
            "square" -> 4
            else -> 11
        }

    val keyHeightDp: Int
        get() = when (heightId) {
            "compact" -> 44
            "tall" -> 56
            else -> 50
        }

    val fontScale: Float
        get() = when (fontSizeId) {
            "small" -> 0.9f
            "large" -> 1.14f
            else -> 1f
        }

    companion object {
        private const val FILE = "kb_settings"
        private const val K_THEME = "theme"
        private const val K_EFFECT = "effect"
        private const val K_RADIUS = "radius"
        private const val K_HEIGHT = "height"
        private const val K_FONT = "font"
        private const val K_VIBRATION = "vibration"
        private const val K_SOUND = "sound"
        private const val K_NUMBER_ROW = "number_row"

        fun load(context: Context): KbSettings {
            val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            return KbSettings(
                themeId = p.getString(K_THEME, Themes.default.id) ?: Themes.default.id,
                effect = p.getString(K_EFFECT, EFFECT_NONE) ?: EFFECT_NONE,
                radiusId = p.getString(K_RADIUS, "soft") ?: "soft",
                heightId = p.getString(K_HEIGHT, "normal") ?: "normal",
                fontSizeId = p.getString(K_FONT, "normal") ?: "normal",
                vibration = p.getBoolean(K_VIBRATION, true),
                sound = p.getBoolean(K_SOUND, false),
                numberRow = p.getBoolean(K_NUMBER_ROW, false),
            )
        }

        fun save(context: Context, s: KbSettings) {
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
                .putString(K_THEME, s.themeId)
                .putString(K_EFFECT, s.effect)
                .putString(K_RADIUS, s.radiusId)
                .putString(K_HEIGHT, s.heightId)
                .putString(K_FONT, s.fontSizeId)
                .putBoolean(K_VIBRATION, s.vibration)
                .putBoolean(K_SOUND, s.sound)
                .putBoolean(K_NUMBER_ROW, s.numberRow)
                .apply()
        }
    }
}

/** Mixes two colours; f = 0 gives a, f = 1 gives b. */
fun blend(a: Int, b: Int, f: Float): Int {
    val t = f.coerceIn(0f, 1f)
    val r = (Color.red(a) * (1 - t) + Color.red(b) * t + 0.5f).toInt()
    val g = (Color.green(a) * (1 - t) + Color.green(b) * t + 0.5f).toInt()
    val bl = (Color.blue(a) * (1 - t) + Color.blue(b) * t + 0.5f).toInt()
    return Color.rgb(r.coerceIn(0, 255), g.coerceIn(0, 255), bl.coerceIn(0, 255))
}
