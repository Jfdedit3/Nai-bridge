package fr.naibridge.app

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Downloads, verifies and stores GGUF models in the app's private external storage. */
class ModelManager(private val context: Context, private val prefs: AppPrefs) {
    val dir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "models").apply { mkdirs() }
    private val downloads = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun file(model: LocalModel) = File(dir, model.file)

    fun installedPath(model: LocalModel): String? {
        val f = file(model)
        return if (f.exists() && f.length() == model.bytes) f.absolutePath else null
    }

    /** Catalog models plus any .gguf imported by the user. */
    fun choices(): List<ModelChoice.Local> {
        val list = Catalog.local.map { ModelChoice.Local(it, installedPath(it)) }.toMutableList()
        val known = Catalog.local.map { it.file }.toSet()
        dir.listFiles { f -> f.isFile && f.name.endsWith(".gguf", true) && f.name !in known }?.sortedBy { it.name }?.forEach { f ->
            list += ModelChoice.Local(
                LocalModel("custom:" + f.name, f.name.removeSuffix(".gguf"), "", f.name, f.length(), "", 4096, "Modèle importé"),
                f.absolutePath, custom = true)
        }
        return list
    }

    fun totalRam(): Long {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return info.totalMem
    }

    fun availableRam(): Long {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return info.availMem
    }

    /** Null when fine, otherwise a French warning about memory or storage. */
    fun warning(model: LocalModel): String? {
        val needed = (model.bytes * 1.25).toLong() + 400_000_000L
        val total = totalRam()
        val free = dir.usableSpace
        return when {
            installedPath(model) == null && free < model.bytes + 200_000_000L ->
                "Espace insuffisant : ${ModelChoice.gb(model.bytes)} nécessaires, ${ModelChoice.gb(free)} libres."
            needed > total * 0.7 ->
                "Ce modèle demande environ ${ModelChoice.gb(needed)} de RAM, votre téléphone en a ${ModelChoice.gb(total)} au total. Il risque d'être très lent ou d'être fermé par Android. Préférez un modèle 1B ou 1.5B."
            needed > total * 0.5 ->
                "Ce modèle demande environ ${ModelChoice.gb(needed)} de RAM sur ${ModelChoice.gb(total)}. Fermez les autres applications pendant l'utilisation."
            else -> null
        }
    }

    fun start(model: LocalModel): Long {
        val part = File(dir, model.file + ".part")
        part.delete()
        val request = DownloadManager.Request(Uri.parse(model.url))
            .setTitle("NAI Bridge — " + model.label)
            .setDescription("Modèle IA (" + ModelChoice.gb(model.bytes) + ")")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationUri(Uri.fromFile(part))
            .setAllowedOverMetered(true)
            .addRequestHeader("User-Agent", Http.USER_AGENT)
        val id = downloads.enqueue(request)
        prefs.downloadId = id
        prefs.downloadModel = model.id
        return id
    }

    fun cancel() {
        val id = prefs.downloadId
        if (id >= 0) downloads.remove(id)
        prefs.downloadId = -1
        prefs.downloadModel = ""
    }

    fun pending(): LocalModel? = if (prefs.downloadId >= 0) Catalog.local.firstOrNull { it.id == prefs.downloadModel } else null

    /** Follows the DownloadManager job, then checks size and SHA-256 before making the model available. */
    suspend fun await(model: LocalModel, progress: (Int, String) -> Unit) {
        val id = prefs.downloadId
        if (id < 0) throw IllegalStateException("Aucun téléchargement en cours.")
        while (true) {
            currentCoroutineContext().ensureActive()
            val state = withContext(Dispatchers.IO) {
                downloads.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                    if (!c.moveToFirst()) null else Triple(
                        c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                        c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)))
                }
            } ?: run { prefs.downloadId = -1; throw IllegalStateException("Téléchargement annulé.") }
            val (status, done, reason) = state
            when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> break
                DownloadManager.STATUS_FAILED -> { cancel(); throw IllegalStateException("Échec du téléchargement (code $reason). Vérifiez la connexion et l'espace libre.") }
                DownloadManager.STATUS_PAUSED -> progress(pct(done, model.bytes), "En pause (réseau ou Wi-Fi requis) — " + ModelChoice.gb(done) + " / " + ModelChoice.gb(model.bytes))
                else -> progress(pct(done, model.bytes), "Téléchargement — " + ModelChoice.gb(done) + " / " + ModelChoice.gb(model.bytes))
            }
            delay(1000)
        }
        prefs.downloadId = -1
        prefs.downloadModel = ""
        val part = File(dir, model.file + ".part")
        if (!part.exists() || part.length() != model.bytes) { part.delete(); throw IllegalStateException("Fichier incomplet, recommencez le téléchargement.") }
        progress(100, "Vérification SHA-256…")
        val hash = sha256(part)
        if (!hash.equals(model.sha256, true)) { part.delete(); throw IllegalStateException("Empreinte SHA-256 incorrecte : fichier supprimé.") }
        if (!part.renameTo(file(model))) throw IllegalStateException("Impossible d'enregistrer le modèle.")
    }

    private fun pct(done: Long, total: Long) = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0

    private suspend fun sha256(file: File): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Copies a user-picked .gguf into the models folder. */
    suspend fun import(uri: Uri, name: String, progress: (String) -> Unit): File = withContext(Dispatchers.IO) {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").let { if (it.endsWith(".gguf", true)) it else "$it.gguf" }
        val target = File(dir, safe)
        val part = File(dir, "$safe.import")
        context.contentResolver.openInputStream(uri)?.use { input ->
            part.outputStream().use { output ->
                val magic = ByteArray(4)
                if (input.read(magic) != 4 || String(magic, Charsets.US_ASCII) != "GGUF") throw IllegalStateException("Ce fichier n'est pas un modèle GGUF.")
                output.write(magic)
                val buffer = ByteArray(1 shl 20)
                var total = 4L
                var last = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    total += read
                    if (total - last > 50_000_000) { last = total; withContext(Dispatchers.Main) { progress("Import — " + ModelChoice.gb(total)) } }
                }
            }
        } ?: throw IllegalStateException("Fichier illisible.")
        if (!part.renameTo(target)) throw IllegalStateException("Impossible d'enregistrer le modèle.")
        target
    }

    fun delete(choice: ModelChoice.Local) {
        choice.path?.let { File(it).delete() }
    }
}
