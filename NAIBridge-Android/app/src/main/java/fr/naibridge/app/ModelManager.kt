package fr.naibridge.app

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Downloads, verifies and stores GGUF models in the app's private external storage. */
class ModelManager(private val context: Context, private val prefs: AppPrefs) {
    val dir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "models").apply { mkdirs() }

    init {
        // android-1002 used DownloadManager with a file:// URI in the app's private folder.
        // On Android 10+ that job often stays at 0 octet; drop any leftover system download.
        val legacy = prefs.downloadId
        if (legacy >= 0) {
            try { (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(legacy) } catch (_: Exception) { }
            prefs.downloadId = -1
        }
    }

    fun file(model: LocalModel) = File(dir, model.file)

    fun part(model: LocalModel) = File(dir, model.file + ".part")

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

    /** Remembers which model should be fetched (or resumed from its .part file). */
    fun start(model: LocalModel) {
        val current = prefs.downloadModel
        if (current.isNotEmpty() && current != model.id) {
            Catalog.local.firstOrNull { it.id == current }?.let { part(it).delete() }
        }
        prefs.downloadModel = model.id
    }

    fun cancel() {
        val model = pending()
        prefs.downloadModel = ""
        model?.let { part(it).delete() }
    }

    fun pending(): LocalModel? {
        val id = prefs.downloadModel
        if (id.isNotEmpty()) return Catalog.local.firstOrNull { it.id == id }
        return Catalog.local.firstOrNull { part(it).exists() }
    }

    /** Fetches the model (resuming a .part file when present), then checks size and SHA-256. */
    suspend fun await(model: LocalModel, progress: (Int, String) -> Unit) {
        start(model)
        val part = part(model)
        Http.downloadResumable(model.sources, part, model.bytes) { p ->
            withContext(Dispatchers.Main) { progress(p.percent(), p.label()) }
        }
        if (!part.exists() || part.length() != model.bytes) {
            part.delete()
            throw IllegalStateException("Fichier incomplet, recommencez le téléchargement.")
        }
        withContext(Dispatchers.Main) { progress(100, "Vérification SHA-256…") }
        val hash = sha256(part)
        if (!hash.equals(model.sha256, true)) {
            part.delete()
            throw IllegalStateException("Empreinte SHA-256 incorrecte : fichier supprimé.")
        }
        Http.rename(part, file(model))
        prefs.downloadModel = ""
    }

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
        Http.rename(part, target)
        target
    }

    fun delete(choice: ModelChoice.Local) {
        choice.path?.let { File(it).delete() }
        if (!choice.custom) {
            Catalog.local.firstOrNull { it.id == choice.model.id }?.let { part(it).delete() }
        }
    }
}
