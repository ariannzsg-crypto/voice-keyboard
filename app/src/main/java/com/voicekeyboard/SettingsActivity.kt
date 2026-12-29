package com.voicekeyboard

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * Keyboard settings: live preview, eight colour themes, colour effects, key shape/size,
 * vibration, click sound and the number row. Every change applies at once and is stored
 * in SharedPreferences (KbSettings), so the keyboard picks it up the next time it opens.
 */
class SettingsActivity : Activity() {

    private var settings = KbSettings()
    private lateinit var previewHost: LinearLayout
    private lateinit var themeGrid: LinearLayout
    private lateinit var effectList: LinearLayout
    private lateinit var radiusRow: LinearLayout
    private lateinit var heightRow: LinearLayout
    private lateinit var fontRow: LinearLayout
    private var swVib: Switch? = null
    private var swSound: Switch? = null
    private var swNum: Switch? = null

    private class PKey(val label: String, val weight: Float, val kind: String, val icon: Int = 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = KbSettings.load(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(32))
        }

        // ---- Header ----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(TEXT)
            scaleType = ImageView.ScaleType.CENTER
            background = stateBg(0xFF1B2029.toInt(), 0xFF283040.toInt(), 50f)
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        }
        val headText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }
        headText.addView(TextView(this).apply {
            text = getString(R.string.settings_title)
            textSize = 21f
            setTextColor(TEXT)
            setTypeface(typeface, Typeface.BOLD)
        })
        headText.addView(TextView(this).apply {
            text = getString(R.string.settings_subtitle)
            textSize = 12.5f
            setTextColor(HINT)
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(back)
        header.addView(headText)
        column.addView(header)

        // ---- Live preview ----
        column.addView(sectionTitle(getString(R.string.settings_preview)))
        previewHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(previewHost)

        // ---- Themes ----
        column.addView(sectionTitle(getString(R.string.settings_section_theme)))
        themeGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(themeGrid)

        // ---- Colour effects ----
        column.addView(sectionTitle(getString(R.string.settings_section_effect)))
        effectList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(effectList)

        // ---- Key shape and size ----
        column.addView(sectionTitle(getString(R.string.settings_section_size)))
        val sizeCard = card()
        sizeCard.addView(label(getString(R.string.settings_radius_title)))
        radiusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sizeCard.addView(radiusRow, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        sizeCard.addView(divider(top = 14))
        sizeCard.addView(label(getString(R.string.settings_height_title)))
        heightRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sizeCard.addView(heightRow, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        sizeCard.addView(divider(top = 14))
        sizeCard.addView(label(getString(R.string.settings_font_title)))
        fontRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sizeCard.addView(fontRow, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        column.addView(sizeCard)

        // ---- Touch feedback ----
        column.addView(sectionTitle(getString(R.string.settings_section_feedback)))
        val fbCard = card()
        swVib = addSwitchRow(
            fbCard, R.string.settings_vibration_title, R.string.settings_vibration_desc, settings.vibration
        ) { value ->
            settings = settings.copy(vibration = value)
            KbSettings.save(this, settings)
        }
        fbCard.addView(divider(top = 0))
        swSound = addSwitchRow(
            fbCard, R.string.settings_sound_title, R.string.settings_sound_desc, settings.sound
        ) { value ->
            settings = settings.copy(sound = value)
            KbSettings.save(this, settings)
        }
        column.addView(fbCard)

        // ---- Number row ----
        column.addView(sectionTitle(getString(R.string.settings_section_layout)))
        val numCard = card()
        swNum = addSwitchRow(
            numCard, R.string.settings_number_row_title, R.string.settings_number_row_desc, settings.numberRow
        ) { value ->
            settings = settings.copy(numberRow = value)
            KbSettings.save(this, settings)
        }
        column.addView(numCard)

        // ---- Reset ----
        val resetNote = TextView(this).apply {
            text = getString(R.string.settings_note)
            textSize = 12f
            setTextColor(HINT)
            setPadding(0, dp(10), 0, 0)
        }
        column.addView(
            actionButton(getString(R.string.settings_reset)) {
                settings = KbSettings()
                KbSettings.save(this, settings)
                renderAll()
                resetNote.text = getString(R.string.settings_reset_done)
            },
            LinearLayout.LayoutParams(MATCH, dp(46)).apply { topMargin = dp(22) }
        )
        column.addView(resetNote)

        // ---- Link back to setup / update ----
        column.addView(
            actionButton(getString(R.string.settings_setup_button)) {
                startActivity(Intent(this@SettingsActivity, SetupActivity::class.java))
            },
            LinearLayout.LayoutParams(MATCH, dp(50)).apply { topMargin = dp(10) }
        )

        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
        }
        scroll.addView(
            column,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        setContentView(scroll)
        renderAll()
    }

    // ---------------------------------------------------------------- rendering

    private fun renderAll() {
        renderPreview()
        renderThemeGrid()
        renderEffects()
        fillChips(
            radiusRow,
            listOf(
                "soft" to getString(R.string.settings_radius_soft),
                "round" to getString(R.string.settings_radius_round),
                "square" to getString(R.string.settings_radius_square)
            ),
            settings.radiusId
        ) { id ->
            settings = settings.copy(radiusId = id)
            KbSettings.save(this, settings)
            renderAll()
        }
        fillChips(
            heightRow,
            listOf(
                "compact" to getString(R.string.settings_height_compact),
                "normal" to getString(R.string.settings_height_normal),
                "tall" to getString(R.string.settings_height_tall)
            ),
            settings.heightId
        ) { id ->
            settings = settings.copy(heightId = id)
            KbSettings.save(this, settings)
            renderAll()
        }
        fillChips(
            fontRow,
            listOf(
                "small" to getString(R.string.settings_font_small),
                "normal" to getString(R.string.settings_font_normal),
                "large" to getString(R.string.settings_font_large)
            ),
            settings.fontSizeId
        ) { id ->
            settings = settings.copy(fontSizeId = id)
            KbSettings.save(this, settings)
            renderAll()
        }
        swVib?.isChecked = settings.vibration
        swSound?.isChecked = settings.sound
        swNum?.isChecked = settings.numberRow
    }

    /** Live preview that uses the selected theme, effect, key radius and key height. */
    private fun renderPreview() {
        val t = settings.theme
        previewHost.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (settings.effect == EFFECT_GRADIENT)
                GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(t.bg, t.bg2)
                ).apply {
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(1), blend(t.bg, t.text, 0.18f))
                }
            else GradientDrawable().apply {
                setColor(t.bg)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), blend(t.bg, t.text, 0.18f))
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(4)
            }
        }

        // transcript strip
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                if (settings.effect == EFFECT_GRADIENT) {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(t.panel, blend(t.panel, t.accent, 0.16f))
                } else {
                    setColor(t.panel)
                }
                if (settings.effect == EFFECT_GLOW) {
                    setStroke(dp(1), blend(t.panel, t.accent, 0.7f))
                }
            }
            setPadding(dp(10), dp(6), dp(8), dp(6))
        }
        val dotColor = when (settings.effect) {
            EFFECT_PULSE, EFFECT_GLOW -> t.accent
            else -> blend(t.hint, t.bg, 0.35f)
        }
        strip.addView(View(this).apply {
            background = circle(dotColor)
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8))
        })
        strip.addView(TextView(this).apply {
            text = getString(R.string.settings_preview_text)
            setTextColor(t.hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(6)
            }
        })
        strip.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_settings)
            setColorFilter(t.hint)
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        })
        box.addView(strip, LinearLayout.LayoutParams(MATCH, dp(38)))

        // sample key rows
        val rowH = (settings.keyHeightDp * 0.62f).toInt().coerceIn(26, 40)
        addPreviewRow(
            box,
            listOf(
                PKey("ض", 1f, "char"), PKey("ص", 1f, "char"),
                PKey("ث", 1f, "char"), PKey("ق", 1f, "char")
            ),
            rowH
        )
        addPreviewRow(
            box,
            listOf(
                PKey("?123", 1.25f, "special"), PKey(getString(R.string.key_lang_fa), 1f, "special"),
                PKey(getString(R.string.settings_preview_space), 2.4f, "space"),
                PKey("", 1.15f, "mic", R.drawable.ic_mic),
                PKey("", 1.1f, "special", R.drawable.ic_enter)
            ),
            rowH
        )
        previewHost.addView(box)
    }

    private fun addPreviewRow(parent: LinearLayout, keys: List<PKey>, heightDp: Int) {
        val t = settings.theme
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        keys.forEach { k ->
            val view: View = if (k.icon != 0) {
                ImageView(this).apply {
                    setImageResource(k.icon)
                    setColorFilter(if (k.kind == "mic") Color.WHITE else t.text)
                    scaleType = ImageView.ScaleType.CENTER
                }
            } else {
                TextView(this).apply {
                    text = k.label
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextSize(
                        TypedValue.COMPLEX_UNIT_SP,
                        when (k.kind) {
                            "char" -> 15f
                            else -> 10.5f
                        }
                    )
                    setTextColor(
                        when (k.kind) {
                            "char" -> t.text
                            "space" -> t.hint
                            else -> t.text
                        }
                    )
                }
            }
            val normal = when (k.kind) {
                "mic" -> t.accent
                "char" -> t.key
                else -> t.special
            }
            view.background = previewKeyBg(normal, k.kind)
            row.addView(
                view,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, k.weight).apply {
                    leftMargin = dp(2)
                    rightMargin = dp(2)
                }
            )
        }
        parent.addView(
            row,
            LinearLayout.LayoutParams(MATCH, dp(heightDp)).apply { topMargin = dp(5) }
        )
    }

    private fun previewKeyBg(normal: Int, kind: String): GradientDrawable {
        val t = settings.theme
        return GradientDrawable().apply {
            cornerRadius = dp((settings.radiusDp * 0.62f).toInt().coerceAtLeast(4)).toFloat()
            if (settings.effect == EFFECT_GRADIENT) {
                val top = when (kind) {
                    "mic" -> blend(normal, Color.WHITE, 0.25f)
                    "char" -> blend(normal, Color.WHITE, 0.08f)
                    else -> blend(normal, t.accent, 0.16f)
                }
                val bottom = if (kind == "char") blend(normal, t.bg2, 0.10f) else normal
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(top, bottom)
            } else {
                setColor(normal)
            }
            if (settings.effect == EFFECT_GLOW && kind != "mic") {
                setStroke(dp(1), blend(normal, t.accent, 0.65f))
            }
        }
    }

    private fun renderThemeGrid() {
        themeGrid.removeAllViews()
        var row: LinearLayout? = null
        Themes.all.forEachIndexed { i, t ->
            if (i % 2 == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(10)
                    }
                }
                themeGrid.addView(row)
            }
            val cell = themeCard(t)
            row?.addView(
                cell,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i % 2 == 0) rightMargin = dp(5) else leftMargin = dp(5)
                }
            )
        }
        if (Themes.all.size % 2 == 1) {
            row?.addView(
                View(this),
                LinearLayout.LayoutParams(0, dp(1), 1f).apply { leftMargin = dp(5) }
            )
        }
    }

    private fun themeCard(t: KeyboardTheme): View {
        val selected = settings.themeId == t.id
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (selected) roundedBg(0xFF1B2537.toInt(), 16f, ACCENT)
            else roundedBg(CARD, 16f, BORDER)
            setPadding(dp(8), dp(8), dp(8), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                settings = settings.copy(themeId = t.id)
                KbSettings.save(this@SettingsActivity, settings)
                renderThemeGrid()
                renderPreview()
            }
        }
        card.addView(buildSwatch(t), LinearLayout.LayoutParams(MATCH, dp(58)))
        card.addView(TextView(this).apply {
            text = getString(t.nameRes)
            textSize = 13.5f
            setTextColor(if (selected) Color.WHITE else TEXT)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        })
        card.addView(TextView(this).apply {
            text = if (selected) getString(R.string.settings_theme_selected) else " "
            textSize = 11f
            setTextColor(ACCENT)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(3)
            }
        })
        return card
    }

    /** Mini keyboard drawing used as the theme thumbnail. */
    private fun buildSwatch(t: KeyboardTheme): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, intArrayOf(t.bg, t.bg2)
            ).apply {
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), blend(t.bg, t.text, if (t.light) 0.18f else 0.28f))
            }
            setPadding(dp(7), dp(7), dp(7), dp(7))
        }
        val rows = listOf(
            intArrayOf(t.key, t.key, t.key, t.key),
            intArrayOf(t.special, t.special, t.special, t.accent)
        )
        rows.forEachIndexed { ri, colors ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            colors.forEachIndexed { i, c ->
                row.addView(
                    View(this).apply { background = roundedBg(c, 4f, null) },
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT, if (ri == 1 && i == 3) 1.2f else 1f
                    ).apply {
                        leftMargin = dp(2)
                        rightMargin = dp(2)
                    }
                )
            }
            box.addView(
                row,
                LinearLayout.LayoutParams(MATCH, 0, 1f).apply { if (ri == 0) bottomMargin = dp(4) }
            )
        }
        return box
    }

    private fun renderEffects() {
        effectList.removeAllViews()
        val effects = listOf(
            Triple(EFFECT_NONE, R.string.settings_effect_none, R.string.settings_effect_none_desc),
            Triple(EFFECT_GRADIENT, R.string.settings_effect_gradient, R.string.settings_effect_gradient_desc),
            Triple(EFFECT_GLOW, R.string.settings_effect_glow, R.string.settings_effect_glow_desc),
            Triple(EFFECT_PULSE, R.string.settings_effect_pulse, R.string.settings_effect_pulse_desc),
        )
        effects.forEach { (id, titleRes, descRes) ->
            val selected = settings.effect == id
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (selected) roundedBg(0xFF1C2941.toInt(), 14f, ACCENT)
                else roundedBg(CARD, 14f, BORDER)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    settings = settings.copy(effect = id)
                    KbSettings.save(this@SettingsActivity, settings)
                    renderEffects()
                    renderPreview()
                }
                layoutParams = LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            }
            row.addView(TextView(this).apply {
                text = if (selected) "●" else "○"
                textSize = 16f
                setTextColor(if (selected) ACCENT else HINT)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            })
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                }
            }
            texts.addView(TextView(this).apply {
                text = getString(titleRes)
                textSize = 14.5f
                setTextColor(TEXT)
                setTypeface(typeface, Typeface.BOLD)
            })
            texts.addView(TextView(this).apply {
                text = getString(descRes)
                textSize = 12f
                setTextColor(HINT)
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(texts)
            effectList.addView(row)
        }
    }

    private fun fillChips(
        host: LinearLayout,
        options: List<Pair<String, String>>,
        selected: String,
        onPick: (String) -> Unit,
    ) {
        host.removeAllViews()
        options.forEach { (id, label) ->
            val isSelected = id == selected
            val chip = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 13f
                includeFontPadding = false
                setTypeface(typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (isSelected) Color.WHITE else TEXT)
                background = if (isSelected) pillBackground(ACCENT, ACCENT_PRESSED, 10f, false)
                else pillBackground(0xFF232A36.toInt(), 0xFF303A4A.toInt(), 10f, true)
                isClickable = true
                isFocusable = true
                setOnClickListener { onPick(id) }
            }
            host.addView(
                chip,
                LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    leftMargin = dp(3)
                    rightMargin = dp(3)
                }
            )
        }
    }

    private fun addSwitchRow(
        parent: LinearLayout,
        titleRes: Int,
        descRes: Int,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): Switch {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(10), dp(12))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        texts.addView(TextView(this).apply {
            text = getString(titleRes)
            textSize = 14.5f
            setTextColor(TEXT)
            setTypeface(typeface, Typeface.BOLD)
        })
        texts.addView(TextView(this).apply {
            text = getString(descRes)
            textSize = 12f
            setTextColor(HINT)
            setPadding(0, dp(2), 0, 0)
        })
        val sw = Switch(this).apply {
            isChecked = checked
            thumbTintList = ColorStateList.valueOf(ACCENT)
            trackTintList = ColorStateList.valueOf(0xFF3A4A63.toInt())
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        row.addView(texts)
        row.addView(sw)
        parent.addView(row)
        return sw
    }

    // ---------------------------------------------------------------- view helpers

    private fun sectionTitle(value: String): TextView = TextView(this).apply {
        text = value
        textSize = 13f
        setTextColor(ACCENT)
        setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(22)
            bottomMargin = dp(10)
        }
    }

    private fun label(value: String): TextView = TextView(this).apply {
        text = value
        textSize = 14f
        setTextColor(TEXT)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(8), 0, dp(8), 0)
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(CARD, 16f, BORDER)
        setPadding(dp(6), dp(12), dp(6), dp(12))
        layoutParams = LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun divider(top: Int): View = View(this).apply {
        setBackgroundColor(BORDER)
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(1)).apply {
            topMargin = dp(top)
            bottomMargin = dp(2)
            leftMargin = dp(8)
            rightMargin = dp(8)
        }
    }

    private fun actionButton(value: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = value
        gravity = Gravity.CENTER
        textSize = 14.5f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(TEXT)
        background = pillBackground(0xFF232A36.toInt(), 0xFF303A4A.toInt(), 12f, true)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun roundedBg(color: Int, radiusDp: Float, border: Int?): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            if (border != null) setStroke(dp(1), border)
        }

    private fun circle(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun stateBg(normal: Int, pressed: Int, radiusDp: Float): StateListDrawable =
        StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), roundedBg(pressed, radiusDp, null))
            addState(intArrayOf(), roundedBg(normal, radiusDp, null))
        }

    private fun pillBackground(
        normal: Int, pressed: Int, radiusDp: Float, withBorder: Boolean
    ): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), chipShape(pressed, radiusDp, withBorder))
        addState(intArrayOf(), chipShape(normal, radiusDp, withBorder))
    }

    private fun chipShape(color: Int, radiusDp: Float, withBorder: Boolean): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            if (withBorder) setStroke(dp(1), BORDER)
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private val BG = 0xFF0E1015.toInt()
        private val CARD = 0xFF181C25.toInt()
        private val BORDER = 0xFF262C38.toInt()
        private val ACCENT = 0xFF3D8BFD.toInt()
        private val ACCENT_PRESSED = 0xFF2E70D8.toInt()
        private val TEXT = 0xFFF2F4F7.toInt()
        private val HINT = 0xFF9AA1B2.toInt()
    }
}
