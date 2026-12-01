package fr.naibridge.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.ProgressBar
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File

/**
 * Android counterpart of AppUpdater.cs: looks for the newest "android-<versionCode>" release
 * of this repository on GitHub, downloads its APK and hands it to the Android installer.
 */
object AppUpdater {
    data class Release(val code: Int, val name: String, val apkUrl: String, val page: String)

    fun pick(json: String): Release? {
        val releases = JSONArray(json)
        var best: Release? = null
        for (i in 0 until releases.length()) {
            val r = releases.getJSONObject(i)
            if (r.optBoolean("draft")) continue
            val code = Regex("^android-(\\d+)$").find(r.optString("tag_name"))?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val assets = r.optJSONArray("assets") ?: continue
            var apk: String? = null
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                if (a.optString("name").endsWith(".apk", true)) { apk = a.optString("browser_download_url"); break }
            }
            if (apk.isNullOrBlank()) continue
            if (best == null || code > best.code) best = Release(code, r.optString("name").ifBlank { r.optString("tag_name") }, apk, r.optString("html_url"))
        }
        return best
    }

    suspend fun checkAndUpdate(activity: Activity) {
        val json = Http.text("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases?per_page=40", headers = mapOf("Accept" to "application/vnd.github+json"))
        val release = pick(json)
        if (release == null) { Ui.info(activity, "Mise à jour", "Aucune version Android publiée pour l'instant."); return }
        if (release.code <= BuildConfig.VERSION_CODE) { Ui.info(activity, "Mise à jour", "Déjà à jour (${BuildConfig.VERSION_NAME})."); return }
        if (!Ui.confirm(activity, "Mise à jour", "Nouvelle version : ${release.name}\nLocale : ${BuildConfig.VERSION_NAME}\n\nTélécharger et installer ?")) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            Ui.info(activity, "Mise à jour", "Autorisez NAI Bridge à installer des applications, puis relancez « Vérifier et installer ».")
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.packageName)))
            return
        }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; setPadding(48, 24, 48, 24) }
        val dialog = AlertDialog.Builder(activity).setTitle("Téléchargement de la mise à jour…").setView(bar).setCancelable(false).show()
        val file = File(activity.getExternalFilesDir(null) ?: activity.filesDir, "updates/NAI-Bridge-Android.apk")
        try {
            Http.download(release.apkUrl, file) { done, total -> if (total > 0) bar.progress = (done * 100 / total).toInt() }
        } finally {
            dialog.dismiss()
        }
        val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", file)
        activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
