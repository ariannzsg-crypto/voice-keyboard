package com.voicekeyboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/** Setup screen: enable the keyboard, select it, grant microphone access and check for updates. */
class SetupActivity : Activity() {

    private class StepUi(val badge: TextView, val status: TextView, val action: TextView)

    private lateinit var column: LinearLayout
    private lateinit var step1: StepUi
    private lateinit var step2: StepUi
    private lateinit var step3: StepUi
    private lateinit var updateStatus: TextView
    private lateinit var updateButton: TextView
    private lateinit var installButton: TextView

    private var checking = false
    private var downloading = false
    private var latestRelease: AppUpdater.ReleaseInfo? = null
    private var pendingApk: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(32))
        }

        // ---- Header ----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconWrap = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF5AA7FF.toInt(), 0xFF2E6FE0.toInt())
            ).apply { shape = GradientDrawable.OVAL }
            layoutParams = LinearLayout.LayoutParams(dp(62), dp(62))
        }
        iconWrap.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_mic)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
            }
        )
        header.addView(iconWrap)

        val headText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(14)
            }
        }
        headText.addView(text(getString(R.string.setup_title), 21f, TEXT, bold = true))
        headText.addView(text(getString(R.string.setup_subtitle), 13f, HINT, topMargin = 3))
        headText.addView(
            TextView(this).apply {
                text = getString(R.string.setup_version, versionName())
                textSize = 11.5f
                setTextColor(0xFFBBD4FF.toInt())
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = rounded(0xFF1C2A44.toInt(), 50f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
        )
        header.addView(headText)
        column.addView(header)

        // ---- Setup steps ----
        column.addView(sectionTitle(getString(R.string.setup_section_steps), topMargin = 26))
        step1 = addStepCard("۱", getString(R.string.setup_step_enable_title), getString(R.string.setup_step_enable_action)) {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        step2 = addStepCard("۲", getString(R.string.setup_step_select_title), getString(R.string.setup_step_select_action)) {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }
        step3 = addStepCard("۳", getString(R.string.setup_step_mic_title), getString(R.string.setup_step_mic_action)) {
            if (!hasMic()) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }

        // ---- Keyboard settings ----
        column.addView(sectionTitle(getString(R.string.settings_title), topMargin = 20))
        val settingsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        settingsCard.addView(text(getString(R.string.settings_subtitle), 12.5f, HINT))
        settingsCard.addView(
            actionButton(getString(R.string.setup_settings_button), primary = true) {
                startActivity(Intent(this@SetupActivity, SettingsActivity::class.java))
            },
            widthParams(46, top = 12)
        )
        column.addView(settingsCard)

        // ---- In-app update ----
        column.addView(sectionTitle(getString(R.string.update_title), topMargin = 20))
        val updateCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        updateCard.addView(text(getString(R.string.update_current_version, versionName()), 13f, HINT))
        updateCard.addView(text(getString(R.string.update_note), 12.5f, HINT, topMargin = 6))
        updateStatus = text("", 13f, HINT, topMargin = 10)
        updateCard.addView(updateStatus)
        updateButton = actionButton(getString(R.string.update_check), primary = true) { onUpdateButton() }
        updateCard.addView(updateButton, widthParams(46, top = 12))
        installButton = actionButton(getString(R.string.update_install), primary = false) { installPending() }
        installButton.visibility = View.GONE
        updateCard.addView(installButton, widthParams(46, top = 8))
        column.addView(updateCard)

        // ---- Usage ----
        column.addView(sectionTitle(getString(R.string.setup_usage_title), topMargin = 20))
        val usageCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        usageCard.addView(text(getString(R.string.setup_usage), 13f, TEXT))
        usageCard.addView(text(getString(R.string.setup_model_note), 12f, HINT, topMargin = 10))
        column.addView(usageCard)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
        }
        scroll.addView(
            column,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        setContentView(scroll)

        if (!hasMic() && intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }

        // Silent check on launch: if a newer release exists, the button changes to "Download and install".
        checkForUpdates(silent = true)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    private fun refreshStatus() {
        styleStep(
            step1, isImeEnabled(), "۱",
            getString(R.string.setup_step_enable_done), getString(R.string.setup_step_enable_todo),
            getString(R.string.setup_step_enable_action)
        )
        styleStep(
            step2, isImeSelected(), "۲",
            getString(R.string.setup_step_select_done), getString(R.string.setup_step_select_todo),
            getString(R.string.setup_step_select_action)
        )
        styleStep(
            step3, hasMic(), "۳",
            getString(R.string.setup_step_mic_done), getString(R.string.setup_step_mic_todo),
            getString(R.string.setup_step_mic_action)
        )
    }

    private fun hasMic(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun isImeEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_INPUT_METHODS) ?: ""
        return enabled.split(':').any { it.startsWith("$packageName/") }
    }

    private fun isImeSelected(): Boolean {
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        return current.startsWith("$packageName/")
    }

    // ---------- In-app update ----------

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    private fun hasNewerRelease(): Boolean {
        val rel = latestRelease ?: return false
        return AppUpdater.isNewer(rel.versionName, versionName())
    }

    private fun onUpdateButton() {
        val rel = latestRelease
        if (rel != null && hasNewerRelease()) {
            if (pendingApk?.exists() == true) installPending() else startDownload(rel)
        } else {
            checkForUpdates(silent = false)
        }
    }

    private fun checkForUpdates(silent: Boolean) {
        if (checking || downloading) return
        checking = true
        if (!silent) {
            updateStatus.setTextColor(HINT)
            updateStatus.text = getString(R.string.update_checking)
        }
        Thread {
            val result = runCatching { AppUpdater.fetchLatest() }
            runOnUiThread {
                checking = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                val release = result.getOrNull()
                if (release == null) {
                    if (!silent) {
                        updateStatus.setTextColor(WARN)
                        updateStatus.text = getString(R.string.update_check_failed)
                    }
                    return@runOnUiThread
                }
                latestRelease = release
                if (AppUpdater.isNewer(release.versionName, versionName())) {
                    updateStatus.setTextColor(ACCENT)
                    updateStatus.text = getString(R.string.update_available, release.versionName)
                    updateButton.text = getString(R.string.update_download_install, release.versionName)
                } else {
                    updateStatus.setTextColor(HINT)
                    updateStatus.text = getString(R.string.update_up_to_date, versionName())
                    updateButton.text = getString(R.string.update_check)
                }
            }
        }.start()
    }

    private fun startDownload(release: AppUpdater.ReleaseInfo) {
        if (downloading) return
        downloading = true
        pendingApk = null
        updateButton.isEnabled = false
        updateButton.alpha = 0.5f
        installButton.visibility = View.GONE
        updateStatus.setTextColor(HINT)
        updateStatus.text = getString(R.string.update_downloading, 0)
        val dir = File(cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, release.apkName)
        Thread {
            val result = runCatching {
                AppUpdater.download(release.apkUrl, target) { percent ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            updateStatus.text = getString(R.string.update_downloading, percent)
                        }
                    }
                }
            }
            runOnUiThread {
                downloading = false
                updateButton.isEnabled = true
                updateButton.alpha = 1f
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.isSuccess) {
                    pendingApk = target
                    updateStatus.setTextColor(ACCENT)
                    updateStatus.text = getString(R.string.update_ready)
                    installButton.visibility = View.VISIBLE
                    installPending()
                } else {
                    target.delete()
                    updateStatus.setTextColor(WARN)
                    updateStatus.text = getString(R.string.update_download_failed)
                }
            }
        }.start()
    }

    private fun installPending() {
        val apk = pendingApk ?: return
        if (!apk.exists()) {
            pendingApk = null
            installButton.visibility = View.GONE
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            updateStatus.setTextColor(WARN)
            updateStatus.text = getString(R.string.update_need_permission)
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                updateStatus.text = getString(R.string.update_install_failed)
            }
            return
        }
        if (!AppUpdater.install(this, apk)) {
            updateStatus.setTextColor(WARN)
            updateStatus.text = getString(R.string.update_install_failed)
        }
    }

    // ---------- Views ----------

    private fun sectionTitle(value: String, topMargin: Int): TextView =
        TextView(this).apply {
            text = value
            textSize = 13f
            setTextColor(ACCENT)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                this.topMargin = dp(topMargin)
                bottomMargin = dp(10)
            }
        }

    private fun addStepCard(number: String, title: String, actionLabel: String, onClick: () -> Unit): StepUi {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBackground()
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val badge = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(8)
            }
        }
        texts.addView(text(title, 15f, TEXT, bold = true))
        val status = text("", 12.5f, HINT, topMargin = 2)
        texts.addView(status)
        val action = TextView(this).apply {
            text = actionLabel
            gravity = Gravity.CENTER
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = pillBackground(ACCENT, ACCENT_PRESSED, 20f)
            isClickable = true
            setOnClickListener { onClick() }
        }
        card.addView(badge)
        card.addView(texts)
        card.addView(action)
        column.addView(card)
        return StepUi(badge, status, action)
    }

    private fun styleStep(ui: StepUi, done: Boolean, number: String, doneText: String, todoText: String, actionLabel: String) {
        if (done) {
            ui.badge.text = "✓"
            ui.badge.setTextColor(Color.WHITE)
            ui.badge.background = circle(ACCENT)
            ui.status.text = doneText
            ui.status.setTextColor(0xFF8FBFFF.toInt())
            ui.action.visibility = View.GONE
        } else {
            ui.badge.text = number
            ui.badge.setTextColor(HINT)
            ui.badge.background = circle(0xFF252B36.toInt())
            ui.status.text = todoText
            ui.status.setTextColor(HINT)
            ui.action.visibility = View.VISIBLE
            ui.action.text = actionLabel
        }
    }

    private fun text(value: String, sizeSp: Float, color: Int, bold: Boolean = false, topMargin: Int = 0): TextView =
        TextView(this).apply {
            text = value
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { this.topMargin = dp(topMargin) }
        }

    private fun actionButton(label: String, primary: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (primary) Color.WHITE else TEXT)
            background = if (primary) pillBackground(ACCENT, ACCENT_PRESSED, 12f)
            else pillBackground(0xFF232A36.toInt(), 0xFF303A4A.toInt(), 12f, withBorder = true)
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun cardBackground(): GradientDrawable = GradientDrawable().apply {
        setColor(CARD)
        cornerRadius = dp(16).toFloat()
        setStroke(dp(1), BORDER)
    }

    private fun rounded(color: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp.toInt()).toFloat()
    }

    private fun circle(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun pillBackground(
        normal: Int, pressed: Int, radiusDp: Float, withBorder: Boolean = false
    ): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pillShape(pressed, radiusDp, withBorder))
        addState(intArrayOf(), pillShape(normal, radiusDp, withBorder))
    }

    private fun pillShape(color: Int, radiusDp: Float, withBorder: Boolean): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            if (withBorder) setStroke(dp(1), BORDER)
        }

    private fun widthParams(height: Int, top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(height)
        ).apply { topMargin = dp(top) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val EXTRA_REQUEST_MIC = "request_mic"
        private const val REQ_MIC = 7
        private val BG = 0xFF0E1015.toInt()
        private val CARD = 0xFF181C25.toInt()
        private val BORDER = 0xFF262C38.toInt()
        private val ACCENT = 0xFF3D8BFD.toInt()
        private val ACCENT_PRESSED = 0xFF2E70D8.toInt()
        private val TEXT = 0xFFF2F4F7.toInt()
        private val HINT = 0xFF9AA1B2.toInt()
        private val WARN = 0xFFE06C6C.toInt()
    }
}
