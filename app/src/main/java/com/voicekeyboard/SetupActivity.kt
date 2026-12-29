package com.voicekeyboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/** Setup screen: enable the keyboard, select it, grant microphone access and check for updates. */
class SetupActivity : Activity() {

    private lateinit var keyboardStatus: TextView
    private lateinit var micStatus: TextView
    private lateinit var updateStatus: TextView
    private lateinit var updateButton: Button
    private lateinit var installButton: Button

    private var checking = false
    private var downloading = false
    private var latestRelease: AppUpdater.ReleaseInfo? = null
    private var pendingApk: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = dp(20)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        column.addView(text(getString(R.string.setup_title), 24f, ACCENT, bold = true))
        column.addView(text(getString(R.string.setup_subtitle), 15f, TEXT, topMargin = 10))

        column.addView(
            button(getString(R.string.setup_step1)) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }, topMargin(22)
        )

        column.addView(
            button(getString(R.string.setup_step2)) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }, topMargin(10)
        )

        keyboardStatus = text("", 14f, HINT, topMargin = 8)
        column.addView(keyboardStatus)

        column.addView(
            button(getString(R.string.setup_step3)) {
                if (!hasMic()) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            }, topMargin(20)
        )

        micStatus = text("", 14f, HINT, topMargin = 8)
        column.addView(micStatus)

        column.addView(text(getString(R.string.setup_usage), 14f, HINT, topMargin = 24))
        column.addView(text(getString(R.string.setup_model_note), 13f, HINT, topMargin = 12))

        // In-app update section
        column.addView(text(getString(R.string.update_title), 18f, ACCENT, bold = true, topMargin = 30))
        column.addView(text(getString(R.string.update_current_version, versionName()), 14f, HINT, topMargin = 6))
        column.addView(text(getString(R.string.update_note), 13f, HINT, topMargin = 6))

        updateButton = button(getString(R.string.update_check)) { onUpdateButton() }
        column.addView(updateButton, topMargin(12))

        updateStatus = text("", 14f, HINT, topMargin = 8)
        column.addView(updateStatus)

        installButton = button(getString(R.string.update_install)) { installPending() }
        installButton.visibility = View.GONE
        column.addView(installButton, topMargin(10))

        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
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
        val enabled = isImeEnabled()
        val selected = isImeSelected()
        keyboardStatus.text = buildString {
            append(getString(if (enabled) R.string.setup_status_enabled_yes else R.string.setup_status_enabled_no))
            append('\n')
            append(getString(if (selected) R.string.setup_status_selected_yes else R.string.setup_status_selected_no))
        }
        keyboardStatus.setTextColor(if (enabled && selected) ACCENT else HINT)
        val mic = hasMic()
        micStatus.text = getString(if (mic) R.string.setup_status_mic_yes else R.string.setup_status_mic_no)
        micStatus.setTextColor(if (mic) ACCENT else HINT)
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

    private fun text(value: String, sizeSp: Float, color: Int, bold: Boolean = false, topMargin: Int = 0): TextView =
        TextView(this).apply {
            text = value
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { this.topMargin = topMargin }
        }

    private fun button(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            setTextColor(TEXT)
            background = GradientDrawable().apply {
                setColor(0xFF26262E.toInt())
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            )
        }

    private fun topMargin(value: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(value) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val EXTRA_REQUEST_MIC = "request_mic"
        private const val REQ_MIC = 7
        private val BG = 0xFF101014.toInt()
        private val ACCENT = 0xFF5B8DEF.toInt()
        private val TEXT = 0xFFECECF1.toInt()
        private val HINT = 0xFF9A9AA8.toInt()
        private val WARN = 0xFFE06C6C.toInt()
    }
}
