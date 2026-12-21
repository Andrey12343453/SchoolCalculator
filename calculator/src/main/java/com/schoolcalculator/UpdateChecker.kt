package com.schoolcalculator

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

object UpdateChecker {
    private const val API = "https://api.github.com/repos/Andrey12343453/SchoolCalculator"
    private const val TAG_PREFIX = "schoolcalculator-v"
    private const val APK_NAME = "SchoolCalculator.apk"
    private const val PREFS = "school_calculator_updates"
    private const val CHECK_INTERVAL = 4L * 60L * 60L * 1000L

    private val checking = AtomicBoolean(false)
    @Volatile private var lastPromptedVersion = ""

    fun check(
        activity: Activity,
        manual: Boolean,
        onStatus: ((String) -> Unit)? = null
    ) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.getLong("last_check", 0L) < CHECK_INTERVAL) return
        if (!checking.compareAndSet(false, true)) {
            if (manual) postStatus(activity, onStatus, "Проверка уже выполняется…")
            return
        }
        prefs.edit().putLong("last_check", now).apply()
        if (manual) postStatus(activity, onStatus, "Проверяем обновления на GitHub…")

        Thread {
            try {
                val release = loadLatestRelease()
                if (release == null) {
                    if (manual) {
                        postStatus(activity, onStatus, "Пока нет опубликованных релизов.")
                        showInfo(activity, "Обновления", "Пока нет опубликованных релизов School Calculator.")
                    }
                } else {
                    val latestVersion = release.optString("tag_name").removePrefix(TAG_PREFIX)
                    val currentVersion = try {
                        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "1.0.0"
                    } catch (_: Exception) {
                        "1.0.0"
                    }
                    val apkUrl = findApkUrl(release)
                    val comparison = compareVersions(latestVersion, currentVersion)

                    when {
                        comparison > 0 && !apkUrl.isNullOrBlank() -> {
                            postStatus(activity, onStatus, "Доступно обновление $latestVersion")
                            if (manual || lastPromptedVersion != latestVersion) {
                                lastPromptedVersion = latestVersion
                                showUpdate(activity, latestVersion, currentVersion, apkUrl, release.optString("body"))
                            }
                        }
                        comparison > 0 -> {
                            postStatus(activity, onStatus, "Релиз $latestVersion найден, но APK ещё не прикреплён.")
                            if (manual) showInfo(activity, "APK пока недоступен", "Релиз $latestVersion найден, но файл $APK_NAME пока не опубликован.")
                        }
                        else -> {
                            postStatus(activity, onStatus, "Установлена последняя версия ($currentVersion).")
                            if (manual) {
                                showInfo(
                                    activity,
                                    "Проверка обновлений",
                                    "Установлена версия $currentVersion.\nПоследняя версия: $latestVersion.\n\nУ тебя установлена последняя версия."
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (manual) {
                    val message = "Не удалось связаться с GitHub: ${e.message ?: "неизвестная ошибка"}\n\nПроверь интернет и попробуй ещё раз."
                    postStatus(activity, onStatus, "Не удалось проверить обновления.")
                    showInfo(activity, "Ошибка проверки", message)
                }
            } finally {
                checking.set(false)
            }
        }.start()
    }

    private fun loadLatestRelease(): JSONObject? {
        val releases = JSONArray(requestText("$API/releases?per_page=100"))
        var best: JSONObject? = null
        var bestVersion = "0.0.0"
        for (i in 0 until releases.length()) {
            val item = releases.getJSONObject(i)
            val tag = item.optString("tag_name")
            if (!tag.startsWith(TAG_PREFIX)) continue
            if (item.optBoolean("draft", false) || item.optBoolean("prerelease", false)) continue
            val version = tag.removePrefix(TAG_PREFIX)
            if (!version.matches(Regex("\\d+\\.\\d+\\.\\d+"))) continue
            if (best == null || compareVersions(version, bestVersion) > 0) {
                best = item
                bestVersion = version
            }
        }
        return best
    }

    private fun findApkUrl(release: JSONObject): String? {
        val assets = release.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.optString("name").equals(APK_NAME, ignoreCase = true)) {
                return asset.optString("browser_download_url").takeIf { it.startsWith("https://") }
            }
        }
        return null
    }

    private fun compareVersions(first: String, second: String): Int {
        val a = first.split(".").map { it.toIntOrNull() ?: 0 }
        val b = second.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(i) { 0 }
            val right = b.getOrElse(i) { 0 }
            if (left != right) return left.compareTo(right)
        }
        return 0
    }

    private fun requestText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "SchoolCalculator-Android")
            connection.setRequestProperty("Cache-Control", "no-cache")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("GitHub HTTP $code: ${body.take(160)}")
            return body
        } finally {
            connection.disconnect()
        }
    }

    private fun showUpdate(
        activity: Activity,
        latestVersion: String,
        currentVersion: String,
        apkUrl: String,
        notes: String
    ) {
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            val details = buildString {
                append("Доступна версия $latestVersion (установлена $currentVersion).")
                if (notes.isNotBlank()) append("\n\n").append(notes.take(1400))
                append("\n\nСкачать APK и установить обновление?")
            }
            val dialog = AlertDialog.Builder(activity)
                .setTitle("🚀 Доступно обновление")
                .setMessage(details)
                .setPositiveButton("Скачать", null)
                .setNegativeButton("Позже", null)
                .create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    download(activity, apkUrl, latestVersion)
                    dialog.dismiss()
                }
            }
            dialog.show()
        }
    }

    private fun showInfo(activity: Activity, title: String, message: String) {
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("ОК", null)
                .show()
        }
    }

    private fun postStatus(activity: Activity, callback: ((String) -> Unit)?, message: String) {
        if (callback == null) return
        activity.runOnUiThread {
            if (!activity.isFinishing && !activity.isDestroyed) callback(message)
        }
    }

    private fun download(context: Context, url: String, version: String) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle("School Calculator $version")
                .setDescription("Загрузка обновления. После завершения нажми на уведомление, чтобы установить APK.")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "SchoolCalculator-$version.apk"
                )
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            Toast.makeText(
                context,
                "Загрузка началась. После завершения нажми на уведомление, чтобы установить обновление.",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Toast.makeText(
                context,
                "Не удалось начать загрузку: ${e.message ?: "ошибка"}",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
