package com.kinogotv.app.update

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.Window
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.kinogotv.app.R
import com.kinogotv.app.data.KinogoRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

object AppUpdater {

    const val GITHUB_OWNER = "SeamoniaTools"
    const val GITHUB_REPO = "kinogo-tv"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

    data class ReleaseInfo(
        val versionName: String,
        val tagName: String,
        val notes: String,
        val apkUrl: String,
        val apkSizeBytes: Long
    )

    // Holds downloaded APK file if Android TV asked user to toggle "Allow unknown apps" first
    private var pendingInstallApk: File? = null

    fun getCurrentVersionName(activity: Activity): String {
        return try {
            val pInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
            pInfo.versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    fun resumePendingInstallIfPermitted(activity: Activity) {
        val apk = pendingInstallApk ?: return
        if (!apk.exists()) {
            pendingInstallApk = null
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallApk = null
            launchPackageInstaller(activity, apk)
        }
    }

    fun checkForUpdates(activity: AppCompatActivity, silentIfUpToDate: Boolean) {
        val currentVersion = getCurrentVersionName(activity)
        if (!silentIfUpToDate) {
            Toast.makeText(activity, "Проверка обновлений на GitHub...", Toast.LENGTH_SHORT).show()
        }

        activity.lifecycleScope.launch {
            try {
                val release = fetchLatestRelease()
                if (release == null) {
                    if (!silentIfUpToDate) {
                        Toast.makeText(
                            activity,
                            "Обновлений пока нет (текущая версия v$currentVersion)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    return@launch
                }

                if (compareVersions(release.versionName, currentVersion) > 0) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        showUpdateDialog(activity, currentVersion, release)
                    }
                } else if (!silentIfUpToDate) {
                    Toast.makeText(
                        activity,
                        "✓ Установлена последняя версия v$currentVersion",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                if (!silentIfUpToDate) {
                    Toast.makeText(
                        activity,
                        "Не удалось проверить обновления: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private suspend fun fetchLatestRelease(): ReleaseInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "KinogoTV-AndroidTV-Updater")
            .build()

        KinogoRepository.httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) return@withContext null
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub HTTP ${resp.code}")
            }
            val bodyStr = resp.body?.string().orEmpty()
            val json = JSONObject(bodyStr)
            val tag = json.optString("tag_name").trim()
            if (tag.isBlank()) return@withContext null
            val cleanVer = tag.removePrefix("v").removePrefix("V").trim()
            val notes = json.optString("body").trim()

            val assets = json.optJSONArray("assets") ?: return@withContext null
            var apkUrl = ""
            var apkSize = 0L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = a.optString("browser_download_url")
                    apkSize = a.optLong("size", 0L)
                    break
                }
            }
            if (apkUrl.isBlank()) return@withContext null

            ReleaseInfo(
                versionName = cleanVer,
                tagName = tag,
                notes = notes,
                apkUrl = apkUrl,
                apkSizeBytes = apkSize
            )
        }
    }

    private fun showUpdateDialog(
        activity: AppCompatActivity,
        currentVersion: String,
        release: ReleaseInfo
    ) {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_update)
        dialog.setCancelable(true)

        val tvVersions = dialog.findViewById<TextView>(R.id.tvUpdateVersions)
        val tvNotes = dialog.findViewById<TextView>(R.id.tvUpdateNotes)
        val progressContainer = dialog.findViewById<View>(R.id.updateProgressContainer)
        val progressBar = dialog.findViewById<ProgressBar>(R.id.updateProgressBar)
        val tvProgress = dialog.findViewById<TextView>(R.id.tvUpdateProgress)
        val btnLater = dialog.findViewById<TextView>(R.id.btnUpdateLater)
        val btnInstall = dialog.findViewById<TextView>(R.id.btnUpdateInstall)

        val sizeMb = if (release.apkSizeBytes > 0) {
            String.format(" (%.2f МБ)", release.apkSizeBytes / (1024.0 * 1024.0))
        } else ""
        tvVersions.text = "Текущая: v$currentVersion   →   Новая: v${release.versionName}$sizeMb"
        tvNotes.text = release.notes.ifBlank { "Доступна новая сборка Kinogo TV в облаке GitHub." }

        var isDownloading = false

        btnLater.setOnClickListener {
            if (!isDownloading) dialog.dismiss()
        }

        btnInstall.setOnClickListener {
            if (isDownloading) return@setOnClickListener
            isDownloading = true
            dialog.setCancelable(false)
            btnLater.visibility = View.GONE
            btnInstall.isEnabled = false
            btnInstall.text = "Загрузка..."
            progressContainer.visibility = View.VISIBLE
            progressBar.progress = 0
            tvProgress.text = "Подключение к GitHub Releases..."

            activity.lifecycleScope.launch {
                try {
                    val apkFile = downloadApk(activity, release) { percent, downloadedMb, totalMb ->
                        progressBar.progress = percent
                        tvProgress.text = if (totalMb > 0.0) {
                            String.format("Скачивание: %d%% (%.2f / %.2f МБ)", percent, downloadedMb, totalMb)
                        } else {
                            String.format("Скачано: %.2f МБ", downloadedMb)
                        }
                    }
                    dialog.dismiss()
                    requestInstallOrPermission(activity, apkFile)
                } catch (e: Exception) {
                    isDownloading = false
                    dialog.setCancelable(true)
                    btnLater.visibility = View.VISIBLE
                    btnInstall.isEnabled = true
                    btnInstall.text = "Повторить"
                    tvProgress.text = "Ошибка загрузки: ${e.message}"
                }
            }
        }

        dialog.show()
        btnInstall.requestFocus()
    }

    private suspend fun downloadApk(
        activity: Activity,
        release: ReleaseInfo,
        onProgress: (percent: Int, downloadedMb: Double, totalMb: Double) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(activity.cacheDir, "updates")
        if (dir.exists()) {
            dir.listFiles()?.forEach { it.delete() }
        } else {
            dir.mkdirs()
        }
        val outFile = File(dir, "KinogoTV-${release.versionName}.apk")

        val req = Request.Builder()
            .url(release.apkUrl)
            .header("User-Agent", "KinogoTV-AndroidTV-Updater")
            .build()

        KinogoRepository.httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IllegalStateException("Пустой файл обновления")
            val total = body.contentLength().takeIf { it > 0 } ?: release.apkSizeBytes
            val totalMb = if (total > 0) total / (1024.0 * 1024.0) else 0.0

            body.byteStream().use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastReportedPct = -1
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                        if (pct != lastReportedPct) {
                            lastReportedPct = pct
                            val dlMb = downloaded / (1024.0 * 1024.0)
                            withContext(Dispatchers.Main) {
                                onProgress(pct, dlMb, totalMb)
                            }
                        }
                    }
                    output.flush()
                }
            }
        }
        outFile
    }

    private fun requestInstallOrPermission(activity: Activity, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallApk = apkFile
            Toast.makeText(
                activity,
                "Разрешите установку обновлений для Kinogo TV и нажмите «Назад»",
                Toast.LENGTH_LONG
            ).show()
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(intent)
                return
            } catch (_: Exception) {
                try {
                    activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
                    return
                } catch (_: Exception) {
                    // Fall through directly to package installer on custom Android TV ROMs
                }
            }
        }
        launchPackageInstaller(activity, apkFile)
    }

    private fun launchPackageInstaller(activity: Activity, apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(
                activity,
                "Не удалось запустить установщик: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /**
     * Compares semantic versions like "1.4.0" vs "1.3.0" -> returns >0 if v1 > v2.
     */
    fun compareVersions(v1: String, v2: String): Int {
        val p1 = v1.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val p2 = v2.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(p1.size, p2.size)
        for (i in 0 until maxLen) {
            val a = p1.getOrElse(i) { 0 }
            val b = p2.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }
}
