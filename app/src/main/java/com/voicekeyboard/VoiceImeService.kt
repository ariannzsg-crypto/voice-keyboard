package com.voicekeyboard

import android.Manifest
import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.animation.LinearInterpolator
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Offline voice keyboard. The tinyasr speech engine runs as WebAssembly inside a hidden WebView that
 * is served from the app's own assets (no network). The blue mic key starts/stops 16 kHz recording
 * and the live transcript is shown in the strip above the keys; stopping it inserts the final text.
 *
 * Two layouts exist: "modern" (transcript strip + blue dictate key) and "classic" (SwiftKey-like
 * toolbar, suggestion strip, number row, flat bottom keys and a collapse bar). The look comes from
 * KbSettings and reloads on each input view.
 */
class VoiceImeService : InputMethodService() {

    private val main = Handler(Looper.getMainLooper())

    private var settings = KbSettings()
    private val classic: Boolean get() = settings.layoutId == LAYOUT_CLASSIC
    private val theme: KeyboardTheme get() = settings.theme
    private val bgColor get() = theme.bg
    private val panelColor get() = theme.panel
    private val keyColor get() = theme.key
    private val keyPressed get() = theme.keyPressed
    private val specialColor get() = theme.special
    private val specialPressed get() = theme.specialPressed
    private val accent get() = theme.accent
    private val accentPressed get() = theme.accentPressed
    private val textColor get() = theme.text
    private val hintColor get() = theme.hint
    private val recColor = 0xFFEF4444.toInt()
    private val recPressed = 0xFFC73737.toInt()

    private var rootView: View? = null
    private var card: LinearLayout? = null
    private var gear: ImageView? = null
    private var keysContainer: LinearLayout? = null
    private var preview: TextView? = null
    private var previewDot: View? = null
    private var micKeyView: View? = null
    private var micIcon: ImageView? = null
    private var micText: TextView? = null
    private var engineView: WebView? = null
    private var pulseAnim: ValueAnimator? = null
    private var auroraAnim: ValueAnimator? = null
    private var auroraPhase = 0f

    private var engineReady = false
    private var engineError: String? = null
    private var pendingStart = false
    private var recordActive = false
    private var sessionActive = false
    private var recorder: VoiceRecorder? = null

    private var letterLang = "fa"
    private var shift = false
    private var symbols = false

    override fun onCreate() {
        super.onCreate()
        settings = KbSettings.load(this)
    }

    // ---------------------------------------------------------------- input view

    override fun onCreateInputView(): View {
        rootView?.let { return it }
        val isClassic = classic

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (isClassic) setPadding(dp(2), dp(4), dp(2), dp(2))
            else setPadding(dp(4), dp(6), dp(4), dp(6))
        }

        if (isClassic) buildClassicHeader(root) else buildModernHeader(root)

        keysContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(
            keysContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(if (isClassic) 3 else 8)
            }
        )
        buildKeys()

        // Hidden WebView that hosts the tinyasr WASM engine. It must be attached and laid out to run.
        val web = engineView ?: createEngine().also { engineView = it }
        root.addView(web, LinearLayout.LayoutParams(dp(1), dp(1)))

        rootView = root
        applyTheme()
        return root
    }

    /** Modern header: transcript strip with status dot, live text and a gear. */
    private fun buildModernHeader(root: LinearLayout) {
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(6), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            )
        }
        previewDot = View(this).apply {
            background = oval(0xFF3A3F4B.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9))
        }
        preview = TextView(this).apply {
            setTextColor(hintColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            text = getString(R.string.hint_idle)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
                rightMargin = dp(6)
            }
        }
        val gearButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_settings)
            setColorFilter(hintColor)
            scaleType = ImageView.ScaleType.CENTER
            isClickable = true
            isFocusable = true
            background = stateBg(0x00000000, blend(panelColor, theme.text, 0.12f), 50f)
            setOnClickListener { openSettings() }
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        }
        strip.addView(previewDot)
        strip.addView(preview)
        strip.addView(gearButton)
        root.addView(strip)
        card = strip
        gear = gearButton
    }

    /** Classic header: SwiftKey-like toolbar (palette, clipboard, translate, mic, info, more) and suggestion strip. */
    private fun buildClassicHeader(root: LinearLayout) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        fun tool(res: Int, onClick: () -> Unit): ImageView {
            val v = ImageView(this@VoiceImeService)
            v.setImageResource(res)
            v.setColorFilter(textColor)
            v.scaleType = ImageView.ScaleType.CENTER
            v.background = stateBg(0x00000000, blend(bgColor, textColor, 0.14f), 50f)
            v.isClickable = true
            v.isFocusable = true
            v.setOnClickListener {
                keyFeedback()
                onClick()
            }
            v.layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            return v
        }
        bar.addView(tool(R.drawable.ic_palette) { openSettings() })
        bar.addView(tool(R.drawable.ic_clipboard) { pasteClipboard() })
        bar.addView(tool(R.drawable.ic_translate) { switchLang() })
        val micBtn = tool(R.drawable.ic_mic) { toggleRecording() }
        bar.addView(micBtn)
        bar.addView(tool(R.drawable.ic_info) { openSetup(requestMic = false) })
        bar.addView(tool(R.drawable.ic_more) { openSettings() })
        root.addView(bar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // Suggestion strip: collapse circle, live transcript centred like SwiftKey suggestions.
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)
            )
        }
        val collapse = ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron_down)
            setColorFilter(hintColor)
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), blend(hintColor, bgColor, 0.35f))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { requestHideSelf(0) }
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        }
        previewDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0)
        }
        preview = TextView(this).apply {
            setTextColor(hintColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            text = getString(R.string.hint_idle)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(8)
                rightMargin = dp(8)
            }
        }
        strip.addView(collapse)
        strip.addView(preview)
        root.addView(strip)
        card = strip
        gear = null
        micKeyView = micBtn
        micIcon = micBtn
        micText = null
    }

    /** Applies colours, background effect and panel style to the existing input view. */
    private fun applyTheme() {
        val r = rootView ?: return
        r.background = if (settings.effect == EFFECT_GRADIENT)
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(theme.bg, theme.bg2))
        else GradientDrawable().apply { setColor(theme.bg) }

        card?.background = panelShape()
        gear?.setColorFilter(theme.hint)
        gear?.background = stateBg(0x00000000, blend(panelColor, theme.text, 0.12f), 50f)
        if (!recordActive && !sessionActive) {
            showPreview(getString(R.string.hint_idle), theme.hint)
        }
        updatePulse()
        updateAurora()
    }

    private fun panelShape(): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        if (settings.effect == EFFECT_GRADIENT) {
            orientation = GradientDrawable.Orientation.TL_BR
            colors = intArrayOf(theme.panel, blend(theme.panel, theme.accent, 0.16f))
        } else if (settings.effect == EFFECT_AURORA) {
            val g = auroraShift(theme.accent, auroraPhase)
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
            colors = intArrayOf(
                blend(theme.panel, g[0], 0.18f),
                blend(theme.panel, g[2], 0.40f),
                blend(theme.panel, g[1], 0.44f),
                blend(theme.panel, g[3], 0.18f)
            )
            setStroke(dp(2), blend(theme.panel, g[1], 0.95f))
        } else {
            setColor(theme.panel)
        }
        if (settings.effect == EFFECT_GLOW) {
            setStroke(dp(1), blend(theme.panel, theme.accent, 0.7f))
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (recordActive || sessionActive) stopRecording(commit = true)
        // Pick up theme/size/layout changes made in the settings screen while the keyboard was closed.
        val fresh = KbSettings.load(this)
        if (fresh.layoutId != settings.layoutId) {
            settings = fresh
            rebuildInputView()
        } else if (fresh != settings) {
            settings = fresh
            applyTheme()
            buildKeys()
        }
    }

    /** Rebuilds the whole input view (used when the layout style switches between modern and classic). */
    private fun rebuildInputView() {
        val web = engineView
        (web?.parent as? ViewGroup)?.removeView(web)
        rootView = null
        card = null
        gear = null
        preview = null
        previewDot = null
        micKeyView = null
        micIcon = null
        micText = null
        keysContainer = null
        setInputView(onCreateInputView())
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        if (recordActive || sessionActive) stopRecording(commit = false)
        super.onFinishInputView(finishingInput)
    }

    override fun onWindowHidden() {
        if (recordActive || sessionActive) stopRecording(commit = false)
        super.onWindowHidden()
    }

    override fun onDestroy() {
        pulseAnim?.cancel()
        pulseAnim = null
        auroraAnim?.cancel()
        auroraAnim = null
        recorder?.stop()
        recorder = null
        engineView?.let { web ->
            try {
                web.removeJavascriptInterface(JS_BRIDGE_NAME)
                web.destroy()
            } catch (_: Exception) {
            }
        }
        engineView = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- keys

    private enum class Kind { CHAR, SPACE, BACKSPACE, ENTER, SHIFT, LANG, MIC, SYMBOLS, GAP }

    private data class KeySpec(
        val label: String,
        val weight: Float,
        val kind: Kind,
        val fontSp: Float = 21f,
    )

    private fun char(label: String, weight: Float = 1f, fontSp: Float = 21f) =
        KeySpec(label, weight, Kind.CHAR, fontSp)

    private fun buildKeys() {
        val container = keysContainer ?: return
        container.removeAllViews()
        if (classic) {
            buildClassicKeys(container)
            paintMicKey()
            return
        }
        micKeyView = null
        micIcon = null
        micText = null
        val fs = settings.fontScale

        when {
            symbols -> {
                addRow(container, "۱ ۲ ۳ ۴ ۵ ۶ ۷ ۸ ۹ ۰".split(" ").map { char(it, fontSp = 19f) })
                addRow(container, "+ - × ÷ = % @ # $ &".split(" ").map { char(it) })
                addRow(
                    container,
                    ". ، ؟ ! : ؛ ( ) « »".split(" ").map { char(it) } +
                        KeySpec("", 1.5f, Kind.BACKSPACE)
                )
            }
            letterLang == "fa" -> {
                if (settings.numberRow) {
                    addRow(container, "۱ ۲ ۳ ۴ ۵ ۶ ۷ ۸ ۹ ۰".split(" ").map { char(it, fontSp = 18f) })
                }
                addRow(container, "ض ص ث ق ف غ ع ه خ ح ج چ".split(" ").map { char(it) })
                addRow(container, "ش س ی ب ل ا ت ن م ک گ".split(" ").map { char(it) })
                addRow(
                    container,
                    "ظ ط ژ ز ر ذ د پ و".split(" ").map { char(it) } +
                        KeySpec("", 1.5f, Kind.BACKSPACE)
                )
            }
            else -> {
                if (settings.numberRow) {
                    addRow(container, "1 2 3 4 5 6 7 8 9 0".split(" ").map { char(it, fontSp = 18f) })
                }
                addRow(container, "qwertyuiop".map { char(letter(it)) })
                addRow(container, "asdfghjkl".map { char(letter(it)) })
                addRow(
                    container,
                    listOf(KeySpec("", 1.5f, Kind.SHIFT)) +
                        "zxcvbnm".map { char(letter(it)) } +
                        KeySpec("", 1.5f, Kind.BACKSPACE)
                )
            }
        }

        addRow(
            container,
            listOf(
                KeySpec(if (symbols) "ABC" else "?123", 1.2f, Kind.SYMBOLS, 13f * fs),
                KeySpec(
                    getString(if (letterLang == "fa") R.string.key_lang_fa else R.string.key_lang_en),
                    1.0f, Kind.LANG, 13f * fs
                ),
                KeySpec(
                    getString(if (letterLang == "fa") R.string.key_space_fa else R.string.key_space_en),
                    3.4f, Kind.SPACE, 13f * fs
                ),
                KeySpec("", 1.5f, Kind.MIC),
                KeySpec("", 1.2f, Kind.ENTER)
            )
        )
        paintMicKey()
    }

    private fun letter(c: Char): String = if (shift) c.uppercaseChar().toString() else c.toString()

    private fun addRow(parent: LinearLayout, specs: List<KeySpec>) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(settings.keyHeightDp)
            ).apply { bottomMargin = dp(7) }
        }
        val fs = settings.fontScale
        for (spec in specs) {
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, spec.weight).apply {
                leftMargin = dp(3)
                rightMargin = dp(3)
            }
            val view: View = when (spec.kind) {
                Kind.CHAR -> keyLabel(spec.label, spec.fontSp * fs, textColor).apply {
                    background = keyBackground(spec.kind)
                    setOnClickListener { onKey(spec) }
                }
                Kind.SPACE -> keyLabel(spec.label, spec.fontSp, hintColor).apply {
                    background = keyBackground(spec.kind)
                    setOnClickListener { onKey(spec) }
                }
                Kind.LANG, Kind.SYMBOLS -> keyLabel(spec.label, spec.fontSp, textColor).apply {
                    background = keyBackground(spec.kind)
                    setOnClickListener { onKey(spec) }
                }
                Kind.BACKSPACE -> keyIcon(R.drawable.ic_backspace, textColor, spec.kind).apply {
                    setOnClickListener { onKey(spec) }
                }
                Kind.ENTER -> keyIcon(R.drawable.ic_enter, textColor, spec.kind).apply {
                    setOnClickListener { onKey(spec) }
                }
                Kind.SHIFT -> keyIcon(R.drawable.ic_shift, if (shift) accent else textColor, spec.kind).apply {
                    setOnClickListener { onKey(spec) }
                }
                Kind.MIC -> micKey(spec)
                Kind.GAP -> View(this)
            }
            row.addView(view, lp)
        }
        parent.addView(row)
    }

    // ---------------- classic (SwiftKey-like) layout keys ----------------

    private fun buildClassicKeys(container: LinearLayout) {
        val fs = settings.fontScale
        when {
            symbols -> {
                addClassicRow(container, "۱ ۲ ۳ ۴ ۵ ۶ ۷ ۸ ۹ ۰".split(" ").map { char(it, fontSp = 19f) })
                addClassicRow(container, "+ - × ÷ = % @ # $ &".split(" ").map { char(it) })
                addClassicRow(
                    container,
                    ". ، ؟ ! : ؛ ( ) « »".split(" ").map { char(it) } +
                        listOf(KeySpec("", 1.3f, Kind.BACKSPACE))
                )
            }
            letterLang == "fa" -> {
                addClassicRow(container, "۱ ۲ ۳ ۴ ۵ ۶ ۷ ۸ ۹ ۰".split(" ").map { char(it, fontSp = 18f) })
                addClassicRow(container, "ض ص ث ق ف غ ع ه خ ح ج چ".split(" ").map { char(it) })
                addClassicRow(container, "ش س ی ب ل ا ت ن م ک گ".split(" ").map { char(it) })
                addClassicRow(
                    container,
                    "ظ ط ژ ز ر ذ د پ و".split(" ").map { char(it) } +
                        listOf(KeySpec("", 1.3f, Kind.BACKSPACE))
                )
            }
            else -> {
                addClassicRow(container, "1 2 3 4 5 6 7 8 9 0".split(" ").map { char(it, fontSp = 18f) })
                addClassicRow(container, "qwertyuiop".map { char(letter(it)) })
                addClassicRow(
                    container,
                    listOf(KeySpec("", 0.35f, Kind.GAP)) +
                        "asdfghjkl".map { char(letter(it)) } +
                        listOf(KeySpec("", 0.35f, Kind.GAP))
                )
                addClassicRow(
                    container,
                    listOf(KeySpec("", 1.3f, Kind.SHIFT)) +
                        "zxcvbnm".map { char(letter(it)) } +
                        listOf(KeySpec("", 1.3f, Kind.BACKSPACE))
                )
            }
        }
        addClassicBottomRow(container)

        // Collapse bar with a centred down chevron, like SwiftKey.
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        bar.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_down)
                setColorFilter(blend(bgColor, textColor, 0.65f))
                scaleType = ImageView.ScaleType.CENTER
                background = stateBg(0x00000000, blend(bgColor, textColor, 0.12f), 50f)
                isClickable = true
                isFocusable = true
                setOnClickListener { requestHideSelf(0) }
            },
            LinearLayout.LayoutParams(dp(76), dp(28))
        )
        container.addView(
            bar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(1) }
        )
        // Silence unused warning for the font scale when only flat keys are rendered.
        if (fs < 0f) return
    }

    private fun addClassicRow(parent: LinearLayout, specs: List<KeySpec>) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(settings.keyHeightDp)
            ).apply { bottomMargin = dp(6) }
        }
        val fs = settings.fontScale
        for (spec in specs) {
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, spec.weight).apply {
                leftMargin = dp(3)
                rightMargin = dp(3)
            }
            val view: View = when (spec.kind) {
                Kind.CHAR -> keyLabel(spec.label, spec.fontSp * fs, textColor).apply {
                    background = keyBackground(spec.kind)
                    setOnClickListener { onKey(spec) }
                }
                Kind.SYMBOLS, Kind.LANG -> keyLabel(spec.label, spec.fontSp, textColor).apply {
                    background = keyBackground(spec.kind)
                    setOnClickListener { onKey(spec) }
                }
                Kind.BACKSPACE -> keyIcon(R.drawable.ic_backspace, textColor, spec.kind).apply {
                    setOnClickListener { onKey(spec) }
                }
                Kind.ENTER -> keyIcon(R.drawable.ic_enter, textColor, spec.kind).apply {
                    setOnClickListener { onKey(spec) }
                }
                Kind.SHIFT -> keyIcon(R.drawable.ic_shift, if (shift) accent else textColor, spec.kind).apply {
                    setOnClickListener { onKey(spec) }
                }
                Kind.SPACE -> keyLabel(spec.label, spec.fontSp, hintColor).apply {
                    background = keyBackground(spec.kind)
                    setOnClickListener { onKey(spec) }
                }
                Kind.MIC -> micKey(spec)
                Kind.GAP -> View(this)
            }
            row.addView(view, lp)
        }
        parent.addView(row)
    }

    /** Classic bottom row: 123, emoji, comma (with a tiny mic), wide en/fa space bar, period, enter. */
    private fun addClassicBottomRow(container: LinearLayout) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val fs = settings.fontScale

        fun add(v: View, weight: Float) {
            row.addView(
                v,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
                    leftMargin = dp(3)
                    rightMargin = dp(3)
                }
            )
        }

        fun flatLabel(label: String, sizeSp: Float, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            includeFontPadding = false
            background = keyBackground(Kind.SYMBOLS)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                keyFeedback()
                onClick()
            }
        }

        add(flatLabel(if (symbols) "ABC" else "123", 14f * fs) {
            onKey(KeySpec("123", 1f, Kind.SYMBOLS))
        }, 1.15f)

        add(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_emoji)
                setColorFilter(textColor)
                scaleType = ImageView.ScaleType.CENTER
                background = keyBackground(Kind.SYMBOLS)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    keyFeedback()
                    commit("😊")
                }
            },
            1.0f
        )

        add(classicCommaKey(), 1.0f)
        add(classicSpaceKey(), 4.2f)
        add(classicPeriodKey(), 1.0f)

        add(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_enter)
                setColorFilter(textColor)
                scaleType = ImageView.ScaleType.CENTER
                background = keyBackground(Kind.ENTER)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    keyFeedback()
                    enterKey()
                }
            },
            1.3f
        )
        container.addView(
            row,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(settings.keyHeightDp + 4)
            ).apply { bottomMargin = dp(5) }
        )
    }

    /** Comma key with a small mic above it; tapping the mic starts/stops dictation. */
    private fun classicCommaKey(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = keyBackground(Kind.SYMBOLS)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                keyFeedback()
                commit(if (letterLang == "fa") "،" else ",")
            }
        }
        box.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_mic)
                setColorFilter(hintColor)
                scaleType = ImageView.ScaleType.CENTER
                isClickable = true
                setOnClickListener {
                    keyFeedback()
                    toggleRecording()
                }
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(16))
            }
        )
        box.addView(
            TextView(this).apply {
                text = if (letterLang == "fa") "،" else ","
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * settings.fontScale)
                gravity = Gravity.CENTER
                includeFontPadding = false
            }
        )
        return box
    }

    /** Wide space bar with "en/fa" and side arrows that switch the letter language. */
    private fun classicSpaceKey(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = keyBackground(Kind.CHAR)
            isClickable = true
            isFocusable = true
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener {
                keyFeedback()
                commit(" ")
            }
        }
        fun arrow(label: String): TextView = TextView(this).apply {
            text = label
            textSize = 20f
            setTextColor(blend(hintColor, textColor, 0.3f))
            gravity = Gravity.CENTER
            isClickable = true
            setOnClickListener {
                keyFeedback()
                switchLang()
            }
            layoutParams = LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        box.addView(arrow("‹"))
        box.addView(
            TextView(this).apply {
                text = getString(R.string.classic_space_label)
                setTextColor(hintColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * settings.fontScale)
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        box.addView(arrow("›"))
        return box
    }

    /** Period key with a small "!?" hint above it, like SwiftKey's punctuation key. */
    private fun classicPeriodKey(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = keyBackground(Kind.SYMBOLS)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                keyFeedback()
                commit(".")
            }
        }
        box.addView(
            TextView(this).apply {
                text = "!؟"
                setTextColor(hintColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                gravity = Gravity.CENTER
                includeFontPadding = false
            }
        )
        box.addView(
            TextView(this).apply {
                text = "."
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f * settings.fontScale)
                gravity = Gravity.CENTER
                includeFontPadding = false
            }
        )
        return box
    }

    private fun keyLabel(label: String, sizeSp: Float, color: Int): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        includeFontPadding = false
        isClickable = true
        isFocusable = true
    }

    private fun keyIcon(iconRes: Int, tint: Int, kind: Kind): ImageView = ImageView(this).apply {
        setImageResource(iconRes)
        setColorFilter(tint)
        scaleType = ImageView.ScaleType.CENTER
        isClickable = true
        isFocusable = true
        background = keyBackground(kind)
    }

    private fun micKey(spec: KeySpec): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { onKey(spec) }
            background = keyBackground(Kind.MIC)
        }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_mic)
            setColorFilter(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        }
        val label = TextView(this).apply {
            text = getString(R.string.key_dictate)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f * settings.fontScale)
            includeFontPadding = false
            gravity = Gravity.CENTER
        }
        box.addView(icon)
        box.addView(
            label,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        )
        micKeyView = box
        micIcon = icon
        micText = label
        return box
    }

    private fun isFlatKind(kind: Kind): Boolean =
        kind == Kind.MIC || kind == Kind.ENTER || kind == Kind.BACKSPACE ||
            kind == Kind.SHIFT || kind == Kind.SYMBOLS

    private fun keyBackground(kind: Kind): Drawable {
        val radius = settings.radiusDp.toFloat()
        if (classic && isFlatKind(kind)) {
            val press = blend(bgColor, textColor, if (theme.light) 0.10f else 0.14f)
            return stateBg(0x00000000, press, minOf(radius, 12f))
        }
        val normal = when (kind) {
            Kind.MIC -> if (recordActive) recColor else accent
            Kind.ENTER, Kind.BACKSPACE, Kind.SHIFT, Kind.SYMBOLS, Kind.LANG -> specialColor
            else -> keyColor
        }
        val pressed = when (kind) {
            Kind.MIC -> if (recordActive) recPressed else accentPressed
            Kind.ENTER, Kind.BACKSPACE, Kind.SHIFT, Kind.SYMBOLS, Kind.LANG -> specialPressed
            else -> keyPressed
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), keyShape(pressed, radius, kind, true))
            addState(intArrayOf(), keyShape(normal, radius, kind, false))
        }
    }

    private fun keyShape(color: Int, radiusDp: Float, kind: Kind, pressed: Boolean): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            if (settings.effect == EFFECT_GRADIENT) {
                val top = when (kind) {
                    Kind.MIC -> blend(color, Color.WHITE, if (pressed) 0.10f else 0.26f)
                    Kind.CHAR -> blend(color, Color.WHITE, 0.08f)
                    else -> blend(color, theme.accent, 0.16f)
                }
                val bottom = if (kind == Kind.CHAR) blend(color, theme.bg2, 0.10f) else color
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(top, bottom)
            } else {
                setColor(color)
            }
            if (settings.effect == EFFECT_GLOW && kind != Kind.MIC) {
                setStroke(dp(1), blend(color, theme.accent, 0.65f))
            }
        }

    private fun paintMicKey() {
        val box = micKeyView ?: return
        val aurora = settings.effect == EFFECT_AURORA
        micIcon?.setImageResource(if (recordActive) R.drawable.ic_stop else R.drawable.ic_mic)
        micIcon?.setColorFilter(
            if (classic) {
                if (aurora) Color.WHITE else if (recordActive) recColor else textColor
            } else {
                Color.WHITE
            }
        )
        micText?.text = getString(if (recordActive) R.string.key_stop else R.string.key_dictate)
        box.background = if (aurora) auroraMicBg(accent) else keyBackground(Kind.MIC)
        updatePulse()
        updateAurora()
    }

    private fun onKey(spec: KeySpec) {
        keyFeedback()
        when (spec.kind) {
            Kind.CHAR -> {
                commit(spec.label)
                if (letterLang == "en" && shift) {
                    shift = false
                    buildKeys()
                }
            }
            Kind.SPACE -> commit(" ")
            Kind.BACKSPACE -> currentInputConnection?.deleteSurroundingText(1, 0)
            Kind.ENTER -> enterKey()
            Kind.SHIFT -> {
                shift = !shift
                buildKeys()
            }
            Kind.LANG -> switchLang()
            Kind.SYMBOLS -> {
                symbols = !symbols
                buildKeys()
            }
            Kind.MIC -> toggleRecording()
            Kind.GAP -> Unit
        }
    }

    private fun switchLang() {
        letterLang = if (letterLang == "fa") "en" else "fa"
        shift = false
        symbols = false
        buildKeys()
    }

    private fun pasteClipboard() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
            if (!text.isNullOrEmpty()) commit(text)
        } catch (_: Exception) {
        }
    }

    /** Haptic tick and optional click sound, controlled by the settings screen. */
    private fun keyFeedback() {
        if (settings.vibration) {
            try {
                rootView?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            } catch (_: Exception) {
            }
        }
        if (settings.sound) {
            try {
                val am = getSystemService(AUDIO_SERVICE) as AudioManager
                am.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, 0.7f)
            } catch (_: Exception) {
            }
        }
    }

    private fun commit(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    private fun enterKey() {
        val ic = currentInputConnection ?: return
        val ei = currentInputEditorInfo
        val action = ei?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        val noAction = ei != null &&
            (ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0 &&
            action != EditorInfo.IME_ACTION_NONE &&
            action != EditorInfo.IME_ACTION_UNSPECIFIED
        if (noAction) {
            ic.performEditorAction(action)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    // ---------------------------------------------------------------- recording + engine

    private fun toggleRecording() {
        if (recordActive) {
            stopRecording(commit = true)
        } else if (!sessionActive) {
            startRecording()
        }
    }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showPreview(getString(R.string.need_mic_permission), recColor)
            openSetup(requestMic = true)
            return
        }
        if (!engineReady) {
            val err = engineError
            if (err != null) {
                showPreview(getString(R.string.engine_failed, err), recColor)
            } else {
                pendingStart = true
                showPreview(getString(R.string.engine_loading), hintColor)
            }
            return
        }
        val web = engineView ?: return
        if (recorder == null) {
            recorder = VoiceRecorder(
                onChunk = { b64 ->
                    main.post {
                        if (sessionActive && recordActive) {
                            web.evaluateJavascript("TinyASR.pushPcm('$b64')", null)
                        }
                    }
                },
                onError = { msg ->
                    main.post {
                        if (recordActive || sessionActive) {
                            recorder?.stop()
                            recordActive = false
                            sessionActive = false
                            paintMicKey()
                            web.evaluateJavascript("TinyASR.cancel()", null)
                            showPreview(getString(R.string.rec_error, msg), recColor)
                        }
                    }
                }
            )
        }

        recordActive = true
        sessionActive = true
        paintMicKey()
        showPreview(getString(R.string.listening), textColor)
        web.evaluateJavascript("TinyASR.start('fa')", null)
        if (recorder?.start() != true) {
            recordActive = false
            sessionActive = false
            paintMicKey()
            web.evaluateJavascript("TinyASR.cancel()", null)
            showPreview(getString(R.string.rec_error, "start failed"), recColor)
        }
    }

    private fun stopRecording(commit: Boolean) {
        if (!recordActive && !sessionActive) return
        recordActive = false
        recorder?.stop()
        paintMicKey()
        if (!sessionActive) return
        val web = engineView
        if (commit) {
            showPreview(getString(R.string.transcribing), hintColor)
            web?.evaluateJavascript("TinyASR.finish()", null)
        } else {
            sessionActive = false
            web?.evaluateJavascript("TinyASR.cancel()", null)
            updatePulse()
            showPreview(getString(R.string.hint_idle), hintColor)
        }
    }

    private fun onEngineReady() {
        engineReady = true
        engineError = null
        paintMicKey()
        if (pendingStart) {
            pendingStart = false
            startRecording()
        } else if (!recordActive && !sessionActive) {
            showPreview(getString(R.string.hint_idle), hintColor)
        }
    }

    private fun onEngineError(message: String) {
        engineError = message
        pendingStart = false
        if (recordActive || sessionActive) {
            recorder?.stop()
            recordActive = false
            sessionActive = false
            engineView?.evaluateJavascript("TinyASR.cancel()", null)
        }
        paintMicKey()
        updatePulse()
        showPreview(getString(R.string.engine_failed, message), recColor)
    }

    private fun onEngineText(committed: String, partial: String) {
        if (!sessionActive) return
        val combined = when {
            committed.isBlank() -> partial
            partial.isBlank() -> committed
            else -> "$committed $partial"
        }
        showPreview(combined.ifBlank { getString(R.string.listening) }, textColor)
    }

    private fun onEngineFinal(text: String) {
        val wasActive = recordActive || sessionActive
        recordActive = false
        sessionActive = false
        paintMicKey()
        updatePulse()
        val clean = text.trim()
        if (wasActive && clean.isNotEmpty() && currentInputConnection != null) {
            currentInputConnection?.commitText("$clean ", 1)
        }
        showPreview(getString(R.string.hint_idle), hintColor)
    }

    private fun showPreview(text: String, color: Int) {
        preview?.let {
            it.text = text
            it.setTextColor(color)
        }
        val dotColor = when {
            color == recColor -> recColor
            color == textColor || color == accent -> accent
            else -> blend(theme.hint, theme.bg, 0.35f)
        }
        previewDot?.background = oval(dotColor)
        updatePulse()
    }

    /** Pulse colour effect: while a dictation session runs, the dot and mic key gently blink. */
    private fun updatePulse() {
        val dot = previewDot
        val mic = micKeyView
        val active = (recordActive || sessionActive) && settings.effect == EFFECT_PULSE && dot != null
        if (active) {
            if (pulseAnim == null) {
                val anim = ValueAnimator.ofFloat(1f, 0.35f, 1f).apply {
                    duration = 900
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener { v ->
                        val a = v.animatedValue as Float
                        dot.alpha = a
                        mic?.alpha = 0.55f + 0.45f * a
                    }
                }
                anim.start()
                pulseAnim = anim
            }
        } else {
            pulseAnim?.cancel()
            pulseAnim = null
            dot?.alpha = 1f
            mic?.alpha = 1f
        }
    }

    /**
     * Round glowing halo for the classic toolbar mic, drawn inside its bounds.
     * It uses a radial gradient (bright core, blue and violet edges) and a bright rim,
     * so it is always a circle and never looks stretched or leaks outside the button.
     */
    private inner class AuroraHalo : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val r = minOf(b.width(), b.height()) / 2f - dp(2)
            if (r <= 0f) return
            val g = auroraShift(accent, auroraPhase)
            fill.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(
                    blend(g[1], Color.WHITE, 0.45f),
                    g[1],
                    g[0],
                    g[2]
                ),
                floatArrayOf(0f, 0.40f, 0.74f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, fill)
            rim.shader = null
            rim.color = withAlpha(blend(g[1], Color.WHITE, 0.6f), 225)
            canvas.drawCircle(cx, cy, r - rim.strokeWidth / 2f, rim)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** Aurora (Telegram-style) glow: four shades around the accent hue, shifted by [phase]. */
    private fun auroraShift(base: Int, phase: Float): IntArray {
        val hsv = FloatArray(3)
        Color.colorToHSV(base, hsv)
        val h0 = hsv[0]
        val s = hsv[1].coerceAtLeast(0.35f)
        val v = hsv[2].coerceAtLeast(0.8f)
        fun col(dHue: Float, dv: Float = 0f): Int {
            val h = ((h0 + dHue) % 360f + 360f) % 360f
            return Color.HSVToColor(floatArrayOf(h, s, (v + dv).coerceIn(0f, 1f)))
        }
        val a = kotlin.math.sin(phase)
        val b = kotlin.math.cos(phase)
        return intArrayOf(
            col(-32f * a),
            col(0f, 0.14f * b),
            col(28f * b),
            col(16f * a)
        )
    }

    /** Glowing mic key: rounded gradient pill in modern layout, round halo in classic toolbar. */
    private fun auroraMicBg(base: Int): Drawable {
        if (classic) return AuroraHalo()
        val g = auroraShift(base, auroraPhase)
        return GradientDrawable().apply {
            orientation = GradientDrawable.Orientation.TL_BR
            colors = intArrayOf(
                blend(g[1], Color.WHITE, 0.25f),
                g[1],
                g[0],
                blend(g[2], Color.WHITE, 0.12f)
            )
            cornerRadius = dp(settings.radiusDp).toFloat()
            setStroke(dp(2), blend(g[1], Color.WHITE, 0.6f))
        }
    }

    /** Runs the aurora animation only while a dictation session is active. */
    private fun updateAurora() {
        val active = settings.effect == EFFECT_AURORA && (recordActive || sessionActive)
        if (active) {
            if (auroraAnim == null) {
                auroraAnim = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
                    duration = 1800
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener { v ->
                        auroraPhase = v.animatedValue as Float
                        repaintAurora()
                    }
                    start()
                }
            }
        } else {
            auroraAnim?.cancel()
            auroraAnim = null
            auroraPhase = 0f
            if (settings.effect == EFFECT_AURORA) repaintAurora()
        }
    }

    private fun repaintAurora() {
        if (settings.effect != EFFECT_AURORA) return
        try {
            micKeyView?.background = auroraMicBg(accent)
            card?.background = panelShape()
        } catch (_: Exception) {
        }
    }

    private fun withAlpha(color: Int, a: Int): Int =
        (color and 0x00FFFFFF) or ((a and 0xFF) shl 24)

    private fun openSettings() {
        try {
            startActivity(
                Intent(this, SettingsActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        } catch (_: Exception) {
        }
    }

    private fun openSetup(requestMic: Boolean) {
        try {
            startActivity(
                Intent(this, SetupActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(SetupActivity.EXTRA_REQUEST_MIC, requestMic)
                }
            )
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- WebView engine

    @SuppressLint("SetJavaScriptEnabled")
    private fun createEngine(): WebView {
        val web = WebView(this)
        web.setBackgroundColor(Color.TRANSPARENT)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = false
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        web.addJavascriptInterface(JsBridge(), JS_BRIDGE_NAME)
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return serve(request)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    main.post { onEngineError(error.description?.toString() ?: "page error") }
                }
            }
        }
        web.loadUrl(ENGINE_URL)
        return web
    }

    /**
     * Opens an asset by its plain name, or its .gz version if the build step kept the file compressed.
     * (AGP stores many .gz assets already decompressed in the APK, so both names are tried.)
     */
    private fun openAsset(name: String): InputStream = try {
        assets.open(name)
    } catch (e: Exception) {
        GZIPInputStream(assets.open("$name.gz"))
    }

    /** Serves the engine page, the WASM binary, the VAD and the speech model from the APK assets. */
    private fun serve(request: WebResourceRequest): WebResourceResponse? {
        val path = request.url?.path ?: return null
        val headers = mapOf("Cache-Control" to "no-store")
        return try {
            when (path) {
                "/engine.html" ->
                    response("text/html", "utf-8", headers, assets.open("tinyasr/engine.html"))
                "/tinyasr.wasm" ->
                    response("application/wasm", null, headers, assets.open("tinyasr/tinyasr.wasm"))
                "/vad.onnx" ->
                    response(
                        "application/octet-stream", null, headers,
                        openAsset("tinyasr/silero_vad.onnx")
                    )
                "/model.tzf" ->
                    response(
                        "application/octet-stream", null, headers,
                        openAsset("tinyasr/fa.tzf")
                    )
                else ->
                    response("text/plain", "utf-8", headers, ByteArrayInputStream(ByteArray(0)), 404, "Not Found")
            }
        } catch (e: Exception) {
            response(
                "text/plain", "utf-8", headers,
                ByteArrayInputStream((e.message ?: "asset error").toByteArray()), 500, "Error"
            )
        }
    }

    private fun response(
        mime: String,
        encoding: String?,
        headers: Map<String, String>,
        stream: InputStream,
        status: Int = 200,
        reason: String = "OK",
    ): WebResourceResponse = WebResourceResponse(mime, encoding, status, reason, headers, stream)

    private inner class JsBridge {
        @JavascriptInterface
        fun onReady() = main.post { onEngineReady() }

        @JavascriptInterface
        fun onError(message: String) = main.post { onEngineError(message) }

        @JavascriptInterface
        fun onText(committed: String, partial: String) = main.post { onEngineText(committed, partial) }

        @JavascriptInterface
        fun onFinal(text: String) = main.post { onEngineFinal(text) }
    }

    // ---------------------------------------------------------------- drawing helpers

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(color: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp.toInt()).toFloat()
    }

    private fun oval(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun stateBg(normal: Int, pressed: Int, radiusDp: Float): StateListDrawable =
        StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), rounded(pressed, radiusDp))
            addState(intArrayOf(), rounded(normal, radiusDp))
        }

    companion object {
        private const val ENGINE_URL = "https://voicekeyboard.local/engine.html"
        private const val JS_BRIDGE_NAME = "Android"
    }
}
