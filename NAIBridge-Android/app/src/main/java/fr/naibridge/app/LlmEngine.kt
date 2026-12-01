package fr.naibridge.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Talks to [LlmService] in the `:llm` process. Safe to call from the UI process. */
class LlmEngine(context: Context) {
    private val app = context.applicationContext
    private val lock = Any()
    private var server: Messenger? = null
    private var connection: ServiceConnection? = null
    private var requestId = 1
    private val pending = HashMap<Int, CompletableDeferred<Bundle>>()
    @Volatile private var progress: ((Int, Int) -> Unit)? = null

    private val replyThread = HandlerThread("llm-client").apply { start() }
    private val replies = object : Handler(replyThread.looper) {
        override fun handleMessage(msg: Message) {
            val id = msg.data.getInt("id")
            if (msg.what == LlmService.MSG_PROGRESS) {
                progress?.invoke(msg.data.getInt("generated"), msg.data.getInt("prompt"))
                return
            }
            val waiter = synchronized(lock) { pending.remove(id) }
            waiter?.complete(msg.data.apply { putInt("_what", msg.what) })
        }
    }
    private val replyMessenger = Messenger(replies)

    private val death = IBinder.DeathRecipient { onServiceDied() }

    private fun onServiceDied() {
        synchronized(lock) {
            server = null
            val waiters = ArrayList(pending.values)
            pending.clear()
            waiters
        }.forEach { it.complete(crashBundle()) }
        CrashLog.append("Le processus :llm s'est arrêté (crash natif probable)")
    }

    private fun crashBundle(): Bundle = Bundle().apply {
        putInt("_what", LlmService.MSG_ERROR)
        putBoolean("nativeCrash", true)
        putString("error", CrashLog.lastNativeCrashMessage()
            ?: "Le moteur IA a planté. Utilisez « Copier le journal » dans Réglages.")
    }

    suspend fun ensureReady() {
        if (synchronized(lock) { server != null }) return
        withTimeout(20_000) {
            suspendCancellableCoroutine { cont ->
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        try { service?.linkToDeath(death, 0) } catch (_: Exception) {}
                        synchronized(lock) { server = Messenger(service); connection = this }
                        if (cont.isActive) cont.resume(Unit)
                    }
                    override fun onServiceDisconnected(name: ComponentName?) { onServiceDied() }
                }
                val ok = app.bindService(Intent(app, LlmService::class.java), conn, Context.BIND_AUTO_CREATE)
                if (!ok) {
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("Impossible de démarrer le moteur IA."))
                }
            }
        }
        val info = request(LlmService.MSG_INIT, Bundle())
        if (info.getInt("_what") == LlmService.MSG_ERROR) {
            throw IllegalStateException(info.getString("error") ?: "Initialisation du moteur IA impossible.")
        }
    }

    suspend fun load(path: String): Boolean {
        ensureReady()
        val out = request(LlmService.MSG_LOAD, Bundle().apply { putString("path", path) })
        if (out.getBoolean("nativeCrash")) throw IllegalStateException(out.getString("error"))
        if (out.getInt("_what") == LlmService.MSG_ERROR) return false
        return out.getBoolean("ok", out.getInt("_what") == LlmService.MSG_RESULT)
    }

    fun unload() {
        val s = synchronized(lock) { server } ?: return
        try {
            s.send(Message.obtain(null, LlmService.MSG_UNLOAD))
        } catch (_: Throwable) {}
    }

    fun cancel() {
        val s = synchronized(lock) { server } ?: return
        try {
            s.send(Message.obtain(null, LlmService.MSG_CANCEL))
        } catch (_: Throwable) {}
    }

    suspend fun generate(
        roles: Array<String>, contents: Array<String>, nCtx: Int, nPredict: Int,
        temperature: Float, topP: Float, repeatPenalty: Float, repeatLastN: Int,
        onProgress: (Int, Int) -> Unit,
    ): Array<String> {
        ensureReady()
        progress = onProgress
        try {
            val out = request(
                LlmService.MSG_GENERATE,
                Bundle().apply {
                    putStringArray("roles", roles)
                    putStringArray("contents", contents)
                    putInt("nCtx", nCtx)
                    putInt("nPredict", nPredict)
                    putFloat("temperature", temperature)
                    putFloat("topP", topP)
                    putFloat("repeatPenalty", repeatPenalty)
                    putInt("repeatLastN", repeatLastN)
                },
            )
            if (out.getInt("_what") == LlmService.MSG_ERROR || out.getBoolean("nativeCrash")) {
                throw IllegalStateException(out.getString("error") ?: "Le moteur IA a échoué.")
            }
            return out.getStringArray("result") ?: arrayOf("", "error:réponse vide")
        } finally {
            progress = null
        }
    }

    private suspend fun request(what: Int, data: Bundle): Bundle {
        val id: Int
        val deferred = CompletableDeferred<Bundle>()
        val s = synchronized(lock) {
            id = requestId++
            pending[id] = deferred
            server
        } ?: run {
            synchronized(lock) { pending.remove(id) }
            return crashBundle()
        }
        data.putInt("id", id)
        val msg = Message.obtain(null, what)
        msg.data = data
        msg.replyTo = replyMessenger
        try {
            s.send(msg)
        } catch (t: Throwable) {
            synchronized(lock) { pending.remove(id) }
            onServiceDied()
            return crashBundle()
        }
        return deferred.await()
    }
}
