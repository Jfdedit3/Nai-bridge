package fr.naibridge.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persistent error log so a crash can be copied from Réglages and sent for diagnosis. */
object CrashLog {
    private val lock = Any()
    private var file: File? = null
    private val early = StringBuilder()

    fun install(context: Context) {
        synchronized(lock) {
            file = File(context.filesDir, "crash.log")
            if (early.isNotEmpty()) {
                try { file!!.appendText(early.toString()) } catch (_: Exception) {}
                early.clear()
            }
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            append("Crash non intercepté dans le fil ${thread.name}", error)
            previous?.uncaughtException(thread, error)
        }
        val mem = Runtime.getRuntime()
        append(
            "Démarrage NAI Bridge ${BuildConfig.VERSION_NAME} " +
                "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) " +
                "${Build.MANUFACTURER} ${Build.MODEL} " +
                "ABI=${Build.SUPPORTED_ABIS.joinToString()} " +
                "RAM JVM max=${mem.maxMemory() / 1024 / 1024} Mo",
        )
    }

    fun append(message: String, error: Throwable? = null) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.FRANCE).format(Date())
        val block = StringBuilder()
        block.append(stamp).append(' ').append(message).append('\n')
        if (error != null) {
            block.append(error.javaClass.name).append(": ").append(error.message ?: "").append('\n')
            block.append(error.stackTraceToString()).append('\n')
        }
        synchronized(lock) {
            val f = file
            if (f != null) {
                try {
                    f.appendText(block.toString())
                    if (f.length() > 200_000) {
                        val kept = f.readText().takeLast(100_000)
                        f.writeText("… (journal tronqué)\n$kept")
                    }
                } catch (_: Exception) {}
            } else {
                early.append(block)
                if (early.length > 20_000) early.delete(0, early.length - 10_000)
            }
        }
        Log.e("NAIBridge", message, error)
    }

    fun text(): String = synchronized(lock) {
        val fromFile = try { file?.takeIf { it.isFile }?.readText().orEmpty() } catch (_: Exception) { "" }
        (fromFile + early.toString()).ifBlank { "Aucun journal pour le moment." }
    }

    fun lastNativeCrashMessage(): String? {
        val line = text().lineSequence().lastOrNull { "NATIVE_CRASH" in it } ?: return null
        val named = Regex("SIG[A-Z]+").find(line)?.value
        val numbered = Regex("""signal=(\d+)""").find(line)?.groupValues?.getOrNull(1)
        val label = named ?: numbered?.let { "signal $it" } ?: "signal natif"
        return "Le moteur IA a planté ($label). Le journal a été enregistré : utilisez « Copier le journal » dans Réglages."
    }

    fun copyToClipboard(context: Context): Boolean {
        val body = text()
        if (body == "Aucun journal pour le moment.") return false
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("NAI Bridge journal", body))
        return true
    }
}
