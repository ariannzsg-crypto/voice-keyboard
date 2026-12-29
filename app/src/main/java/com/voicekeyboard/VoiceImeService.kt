package com.voicekeyboard

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Offline voice keyboard. The tinyasr speech engine runs as WebAssembly inside a hidden WebView that
 * is served from the app's own assets (no network). A button starts/stops 16 kHz recording and the
 * live transcript is shown above the keys; stopping it inserts the final text into the focused field.
 */
class VoiceImeService : InputMethodService() {

    private val main = Handler(Looper.getMainLooper())

    private val bgColor = 0xFF101014.toInt()
    private val keyColor = 0xFF26262E.toInt()
    private val keyPressed = 0xFF3A3A46.toInt()
    private val specialKey = 0xFF32323E.toInt()
    private val panelColor = 0xFF1F1F27.toInt()
    private val accent = 0xFF5B8DEF.toInt()
    private val accentPressed = 0xFF4777D1.toInt()
    private val recColor = 0xFFE5484D.toInt()
    private val recPressed = 0xFFB93A3E.toInt()
    private val textColor = 0xFFECECF1.toInt()
    private val hintColor = 0xFF8A8A98.toInt()

    private var rootView: View? = null
    private var keysContainer: LinearLayout? = null
    private var preview: TextView? = null
    private var micKey: TextView? = null
    private var engineView: WebView? = null

    private var engineReady = false
    private var engineError: String? = null
    private var pendingStart = false
    private var recordActive = false
    private var sessionActive = false
    private var recorder: VoiceRecorder? = null

    private var letterLang = "fa"
    private var shift = false

    // ---------------------------------------------------------------- input view

    override fun onCreateInputView(): View {
        rootView?.let { return it }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }

        preview = TextView(this).apply {
            setTextColor(hintColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(panelColor, 10f)
            minHeight = dp(46)
            text = getString(R.string.hint_idle)
        }
        root.addView(
            preview,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        keysContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(
            keysContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )
        buildKeys()

        // Hidden WebView that hosts the tinyasr WASM engine. It must be attached and laid out to run.
        val web = createEngine()
        engineView = web
        root.addView(web, LinearLayout.LayoutParams(dp(1), dp(1)))

        rootView = root
        return root
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (recordActive || sessionActive) stopRecording(commit = true)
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

    private enum class Kind { CHAR, SPACE, BACKSPACE, ENTER, SHIFT, LANG, MIC }

    private data class KeySpec(val label: String, val weight: Float, val kind: Kind)

    private fun char(label: String, weight: Float = 1f) = KeySpec(label, weight, Kind.CHAR)

    private fun buildKeys() {
        val container = keysContainer ?: return
        container.removeAllViews()
        micKey = null

        if (letterLang == "fa") {
            addRow(container, "ض ص ث ق ف غ ع ه خ ح ج چ".split(" ").map { char(it) })
            addRow(container, "ش س ی ب ل ا ت ن م ک گ".split(" ").map { char(it) })
            addRow(
                container,
                "ظ ط ژ ز ر ذ د پ و".split(" ").map { char(it) } +
                    KeySpec("⌫", 1.5f, Kind.BACKSPACE)
            )
        } else {
            addRow(container, "qwertyuiop".map { char(letter(it)) })
            addRow(container, "asdfghjkl".map { char(letter(it)) })
            addRow(
                container,
                listOf(KeySpec("⇧", 1.4f, Kind.SHIFT)) +
                    "zxcvbnm".map { char(letter(it)) } +
                    KeySpec("⌫", 1.4f, Kind.BACKSPACE)
            )
        }

        addRow(
            container,
            listOf(
                KeySpec(
                    getString(if (letterLang == "fa") R.string.key_lang_fa else R.string.key_lang_en),
                    1.2f, Kind.LANG
                ),
                KeySpec("", 1.8f, Kind.MIC),
                KeySpec(
                    getString(if (letterLang == "fa") R.string.key_space_fa else R.string.key_space_en),
                    3.6f, Kind.SPACE
                ),
                KeySpec("↵", 1.4f, Kind.ENTER)
            )
        )
        paintMicKey()
    }

    private fun letter(c: Char): String = if (shift) c.uppercaseChar().toString() else c.toString()

    private fun addRow(parent: LinearLayout, specs: List<KeySpec>) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)
            ).apply { bottomMargin = dp(4) }
        }
        for (spec in specs) {
            val v = TextView(this).apply {
                text = spec.label
                gravity = Gravity.CENTER
                setTextColor(textColor)
                setTextSize(
                    TypedValue.COMPLEX_UNIT_SP,
                    if (spec.kind == Kind.CHAR) 20f else 15f
                )
                isClickable = true
                isFocusable = true
                background = keyBackground(spec.kind)
                setOnClickListener { onKey(spec) }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, spec.weight).apply {
                    leftMargin = dp(2)
                    rightMargin = dp(2)
                }
            }
            if (spec.kind == Kind.MIC) micKey = v
            row.addView(v)
        }
        parent.addView(row)
    }

    private fun keyBackground(kind: Kind): Drawable {
        val normal = when (kind) {
            Kind.MIC -> if (recordActive) recColor else accent
            Kind.ENTER, Kind.LANG, Kind.BACKSPACE, Kind.SHIFT -> specialKey
            else -> keyColor
        }
        val pressed = when (kind) {
            Kind.MIC -> if (recordActive) recPressed else accentPressed
            else -> keyPressed
        }
        return stateBg(normal, pressed, 8f)
    }

    private fun paintMicKey() {
        val v = micKey ?: return
        v.text = getString(if (recordActive) R.string.key_stop else R.string.key_dictate)
        v.setTextColor(if (recordActive || engineReady || engineError == null) Color.WHITE else textColor)
        v.background = keyBackground(Kind.MIC)
    }

    private fun onKey(spec: KeySpec) {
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
            Kind.LANG -> {
                letterLang = if (letterLang == "fa") "en" else "fa"
                shift = false
                buildKeys()
            }
            Kind.MIC -> toggleRecording()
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
        if (recordActive || sessionActive) stopRecording(commit = true) else startRecording()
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
                        GZIPInputStream(assets.open("tinyasr/silero_vad.onnx.gz"))
                    )
                "/model.tzf" ->
                    response(
                        "application/octet-stream", null, headers,
                        GZIPInputStream(assets.open("tinyasr/fa.tzf.gz"))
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

    private fun stateBg(normal: Int, pressed: Int, radiusDp: Float): StateListDrawable =
        StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), rounded(pressed, radiusDp))
            addState(StateSetWildcard, rounded(normal, radiusDp))
        }

    companion object {
        private const val ENGINE_URL = "https://voicekeyboard.local/engine.html"
        private val StateSetWildcard = intArrayOf()
        private const val JS_BRIDGE_NAME = "Android"
    }
}
