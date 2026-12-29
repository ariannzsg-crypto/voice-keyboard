package com.voicekeyboard

import android.Manifest
import android.annotation.SuppressLint
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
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
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/**
 * Setup screen: enable the keyboard, select it, grant microphone access and check for updates.
 * Opens with a staggered entrance animation; the hero icon pulses with a soft ring while visible.
 */
class SetupActivity : Activity() {

    private class StepUi(val badge: TextView, val status: TextView, val action: TextView) {
        var lastDone: Boolean? = null
    }

    private lateinit var column: LinearLayout
    private lateinit var step1: StepUi
    private lateinit var step2: StepUi
    private lateinit var step3: StepUi
    private lateinit var updateStatus: TextView
    private lateinit var updateButton: TextView
    private lateinit var installButton: TextView
    private lateinit var progressText: TextView
    private val segments = arrayOfNulls<View>(3)
    private val segDone = arrayOfNulls<Boolean>(3)

    private var iconWrap: View? = null
    private var iconRing: View? = null
    private var ringAnim: ObjectAnimator? = null
    private var breathAnim: ObjectAnimator? = null
    private var animIndex = 0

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
            setPadding(dp(20), dp(22), dp(20), dp(36))
        }

        // ---- Hero header with glow, pulsing ring and step progress ----
        val hero = FrameLayout(this).apply {
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        hero.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                colors = intArrayOf(alpha(ACCENT, 90), alpha(ACCENT, 0))
                gradientRadius = dp(115).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(dp(240), dp(240), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = -dp(70)
            }
        })

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconBox = FrameLayout(this).apply {
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(dp(74), dp(74))
        }
        val wrap = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF63B3FF.toInt(), 0xFF2E6FE0.toInt())
            ).apply { shape = GradientDrawable.OVAL }
            layoutParams = FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER)
        }
        wrap.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_mic)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
            }
        )
        val ring = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), alpha(ACCENT, 170))
            }
            layoutParams = FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER)
            alpha = 0f
        }
        iconBox.addView(wrap)
        iconBox.addView(ring)
        iconWrap = wrap
        iconRing = ring
        header.addView(iconBox)

        val headText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(14)
            }
        }
        headText.addView(text(getString(R.string.setup_title), 22f, TEXT, bold = true))
        headText.addView(text(getString(R.string.setup_subtitle), 12.5f, HINT, topMargin = 4))
        headText.addView(
            TextView(this).apply {
                text = getString(R.string.setup_version, versionName())
                textSize = 11.5f
                setTextColor(0xFFBBD4FF.toInt())
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(4), dp(12), dp(4))
                background = pillShape(0xFF16233D.toInt(), 50f, withBorder = false).apply {
                    setStroke(dp(1), alpha(ACCENT, 110))
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(9) }
            }
        )
        // Three progress segments, one per setup step.
        val segRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        for (i in 0..2) {
            val seg = View(this).apply {
                background = rounded(0xFF232A36.toInt(), 50f)
            }
            segments[i] = seg
            segRow.addView(
                seg,
                LinearLayout.LayoutParams(0, dp(4), 1f).apply {
                    leftMargin = dp(3)
                    rightMargin = dp(3)
                }
            )
        }
        headText.addView(segRow)
        progressText = TextView(this).apply {
            textSize = 11f
            setTextColor(HINT)
            setPadding(0, dp(6), 0, 0)
        }
        headText.addView(progressText)
        header.addView(headText)
        hero.addView(
            header,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        column.addView(hero)
        animateIn(hero, scale = false)

        // ---- Setup steps ----
        animateIn(addSectionTitle(getString(R.string.setup_section_steps), topMargin = 24))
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
        animateIn(addSectionTitle(getString(R.string.settings_title), topMargin = 20))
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
        animateIn(settingsCard)

        // ---- In-app update ----
        animateIn(addSectionTitle(getString(R.string.update_title), topMargin = 20))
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
        animateIn(updateCard)

        // ---- Usage ----
        animateIn(addSectionTitle(getString(R.string.setup_usage_title), topMargin = 20))
        val usageCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        usageCard.addView(text(getString(R.string.setup_usage), 13f, TEXT))
        usageCard.addView(text(getString(R.string.setup_model_note), 12f, HINT, topMargin = 10))
        column.addView(usageCard)
        animateIn(usageCard)

        val scroll = ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(BG, BG2)
            )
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
        startHeroAnim()
    }

    override fun onPause() {
        ringAnim?.cancel()
        ringAnim = null
        breathAnim?.cancel()
        breathAnim = null
        iconWrap?.scaleX = 1f
        iconWrap?.scaleY = 1f
        iconRing?.alpha = 0f
        iconRing?.scaleX = 1f
        iconRing?.scaleY = 1f
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    /** Soft breathing scale on the mic disc plus an expanding halo ring. */
    private fun startHeroAnim() {
        val ring = iconRing ?: return
        val wrap = iconWrap ?: return
        if (ringAnim != null) return
        ring.alpha = 0.7f
        ring.scaleX = 1f
        ring.scaleY = 1f
        wrap.scaleX = 1f
        wrap.scaleY = 1f
        ringAnim = ObjectAnimator.ofPropertyValuesHolder(
            ring,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.5f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.5f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.7f, 0f)
        ).apply {
            duration = 2000
            repeatCount = ObjectAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            start()
        }
        breathAnim = ObjectAnimator.ofPropertyValuesHolder(
            wrap,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.06f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.06f)
        ).apply {
            duration = 1400
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    /** Staggered entrance: each block fades and slides up after the previous one. */
    private fun animateIn(view: View, scale: Boolean = true) {
        val delay = animIndex * 65L
        animIndex++
        view.alpha = 0f
        view.translationY = dp(24).toFloat()
        if (scale) {
            view.scaleX = 0.97f
            view.scaleY = 0.97f
        }
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(delay)
            .setDuration(420)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    private fun refreshStatus() {
        val enabled = isImeEnabled()
        val selected = isImeSelected()
        val mic = hasMic()
        styleStep(
            step1, enabled, "۱",
            getString(R.string.setup_step_enable_done), getString(R.string.setup_step_enable_todo),
            getString(R.string.setup_step_enable_action)
        )
        styleStep(
            step2, selected, "۲",
            getString(R.string.setup_step_select_done), getString(R.string.setup_step_select_todo),
            getString(R.string.setup_step_select_action)
        )
        styleStep(
            step3, mic, "۳",
            getString(R.string.setup_step_mic_done), getString(R.string.setup_step_mic_todo),
            getString(R.string.setup_step_mic_action)
        )
        updateSegment(0, enabled)
        updateSegment(1, selected)
        updateSegment(2, mic)
        val doneCount = (if (enabled) 1 else 0) + (if (selected) 1 else 0) + (if (mic) 1 else 0)
        progressText.text = if (doneCount == 3) getString(R.string.setup_progress_all)
        else getString(R.string.setup_progress, doneCount)
        progressText.setTextColor(if (doneCount == 3) 0xFF8FBFFF.toInt() else HINT)
    }

    /** Colours one progress segment; a newly completed step pops in with a small scale animation. */
    private fun updateSegment(index: Int, done: Boolean) {
        val seg = segments[index] ?: return
        val before = segDone[index]
        segDone[index] = done
        seg.background = if (done) {
            GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF63B3FF.toInt(), ACCENT)
            ).apply { cornerRadius = dp(2).toFloat() }
        } else {
            rounded(0xFF232A36.toInt(), 50f)
        }
        if (before == false && done) {
            seg.scaleX = 0.1f
            seg.animate().scaleX(1f).setDuration(420)
                .setInterpolator(OvershootInterpolator(2f)).start()
        } else {
            seg.scaleX = 1f
        }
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
                    pulseView(updateButton)
                } else {
                    updateStatus.setTextColor(HINT)
                    updateStatus.text = getString(R.string.update_up_to_date, versionName())
                    updateButton.text = getString(R.string.update_check)
                }
            }
        }.start()
    }

    /** Gentle pulse on the update button to draw the eye to a new release. */
    private fun pulseView(view: View) {
        view.animate().cancel()
        view.alpha = 1f
        view.scaleX = 1f
        view.scaleY = 1f
        view.animate()
            .scaleX(1.04f).scaleY(1.04f)
            .setDuration(700)
            .setStartDelay(500)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                view.animate()
                    .scaleX(1f).scaleY(1f)
                    .setDuration(700)
                    .setInterpolator(AccelerateDecelerateInterpolator())
                    .start()
            }
            .start()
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
                    installButton.alpha = 0f
                    installButton.animate().alpha(1f).setDuration(260).start()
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

    private fun addSectionTitle(value: String, topMargin: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                this.topMargin = dp(topMargin)
                bottomMargin = dp(10)
            }
        }
        row.addView(View(this).apply {
            background = rounded(ACCENT, 50f)
            layoutParams = LinearLayout.LayoutParams(dp(4), dp(15)).apply { marginEnd = dp(8) }
        })
        row.addView(TextView(this).apply {
            text = value
            textSize = 13f
            setTextColor(ACCENT)
            setTypeface(typeface, Typeface.BOLD)
        })
        column.addView(row)
        return row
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
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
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
            background = primaryPill(20f)
            isClickable = true
            setOnClickListener { onClick() }
        }
        pressScale(action)
        card.addView(badge)
        card.addView(texts)
        card.addView(action)
        column.addView(card)
        animateIn(card)
        return StepUi(badge, status, action)
    }

    private fun styleStep(ui: StepUi, done: Boolean, number: String, doneText: String, todoText: String, actionLabel: String) {
        val changed = ui.lastDone != null && ui.lastDone != done
        ui.lastDone = done
        if (done) {
            ui.badge.text = "✓"
            ui.badge.setTextColor(Color.WHITE)
            ui.badge.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF63B3FF.toInt(), 0xFF2E6FE0.toInt())
            ).apply { shape = GradientDrawable.OVAL }
            ui.status.text = doneText
            ui.status.setTextColor(0xFF8FBFFF.toInt())
            ui.action.visibility = View.GONE
            if (changed) {
                ui.badge.scaleX = 0.4f
                ui.badge.scaleY = 0.4f
                ui.badge.animate().scaleX(1f).scaleY(1f)
                    .setDuration(520)
                    .setInterpolator(OvershootInterpolator(2.4f))
                    .start()
            } else {
                ui.badge.scaleX = 1f
                ui.badge.scaleY = 1f
            }
        } else {
            ui.badge.text = number
            ui.badge.setTextColor(HINT)
            ui.badge.background = circle(0xFF252B36.toInt())
            ui.status.text = todoText
            ui.status.setTextColor(HINT)
            ui.action.visibility = View.VISIBLE
            ui.action.text = actionLabel
            ui.badge.scaleX = 1f
            ui.badge.scaleY = 1f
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

    private fun actionButton(label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val button = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (primary) Color.WHITE else TEXT)
            background = if (primary) primaryPill(12f)
            else pillBackground(0xFF232A36.toInt(), 0xFF303A4A.toInt(), 12f, withBorder = true)
            isClickable = true
            setOnClickListener { onClick() }
        }
        pressScale(button)
        return button
    }

    /** Small press-down scale feedback for buttons. */
    @SuppressLint("ClickableViewAccessibility")
    private fun pressScale(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
            }
            false
        }
    }

    private fun cardBackground(): GradientDrawable = GradientDrawable().apply {
        orientation = GradientDrawable.Orientation.TL_BR
        colors = intArrayOf(CARD, CARD2)
        cornerRadius = dp(18).toFloat()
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

    private fun primaryPill(radiusDp: Float): StateListDrawable {
        fun grad(top: Int, bottom: Int): GradientDrawable =
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(top, bottom)).apply {
                cornerRadius = dp(radiusDp.toInt()).toFloat()
            }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), grad(0xFF2E70D8.toInt(), 0xFF2158B0.toInt()))
            addState(intArrayOf(), grad(0xFF66B0FF.toInt(), 0xFF2F73E6.toInt()))
        }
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

    private fun alpha(color: Int, a: Int): Int = (color and 0x00FFFFFF) or ((a and 0xFF) shl 24)

    companion object {
        const val EXTRA_REQUEST_MIC = "request_mic"
        private const val REQ_MIC = 7
        private val BG = 0xFF0A0D13.toInt()
        private val BG2 = 0xFF111B2C.toInt()
        private val CARD = 0xFF171D29.toInt()
        private val CARD2 = 0xFF121722.toInt()
        private val BORDER = 0xFF2A3244.toInt()
        private val ACCENT = 0xFF3D8BFD.toInt()
        private val TEXT = 0xFFF2F4F7.toInt()
        private val HINT = 0xFF9AA1B2.toInt()
        private val WARN = 0xFFE06C6C.toInt()
    }
}
