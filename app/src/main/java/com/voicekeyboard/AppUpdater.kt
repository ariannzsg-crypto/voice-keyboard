package com.voicekeyboard

import android.app.Activity
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** In-app updates: checks the latest GitHub release of the app and downloads its APK. */
object AppUpdater {

    private const val REPO = "ariannzsg-crypto/voice-keyboard"
    private const val API_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private const val AUTHORITY = "com.voicekeyboard.updates"
    private const val TIMEOUT_MS = 20_000

    data class ReleaseInfo(
        val versionName: String,
        val apkUrl: String,
        val apkName: String,
        val notes: String = ""
    )

    /** Reads the latest release from GitHub. Throws on network or format errors. */
    fun fetchLatest(): ReleaseInfo {
        val conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "VoiceKeyboard-Updater")
        }
        try {
            val code = conn.responseCode
            if (code != 200) error("HTTP $code")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name")
            if (tag.isEmpty()) error("No tag_name")
            val assets = json.optJSONArray("assets")
            var apkUrl = ""
            var apkName = ""
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val name = assets.getJSONObject(i).optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkName = name
                        apkUrl = assets.getJSONObject(i).optString("browser_download_url")
                        break
                    }
                }
            }
            if (apkUrl.isEmpty()) error("No APK asset")
            return ReleaseInfo(tag.removePrefix("v").trim(), apkUrl, apkName, json.optString("body"))
        } finally {
            conn.disconnect()
        }
    }

    /** True if dotted version [latest] is greater than [current], e.g. 1.2 vs 1.1. */
    fun isNewer(latest: String, current: String): Boolean {
        val a = latest.split('.').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Downloads [url] to [target] and reports progress 0..100. Throws on failure. */
    fun download(url: String, target: File, onProgress: (Int) -> Unit) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/octet-stream")
            setRequestProperty("User-Agent", "VoiceKeyboard-Updater")
        }
        try {
            val code = conn.responseCode
            if (code != 200) error("HTTP $code")
            val total = conn.contentLengthLong
            var last = -1
            var read = 0L
            conn.inputStream.use { input ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val p = ((read * 100) / total).toInt().coerceIn(0, 100)
                            if (p != last) {
                                last = p
                                onProgress(p)
                            }
                        }
                    }
                }
            }
            if (total > 0 && read != total) error("Size mismatch")
        } finally {
            conn.disconnect()
        }
    }

    /** Opens the system installer for [apk]. Returns false if the installer could not be opened. */
    fun install(activity: Activity, apk: File): Boolean {
        return try {
            val uri = Uri.parse("content://$AUTHORITY/${apk.name}")
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, UpdateProvider.APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }
}
