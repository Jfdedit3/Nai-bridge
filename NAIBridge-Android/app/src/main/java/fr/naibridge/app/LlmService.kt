package fr.naibridge.app

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import java.io.File

/**
 * Runs llama.cpp in a separate process (`:llm`) so a native SIGILL/SIGSEGV
 * only kills the worker. The UI process sees binder death and shows an error.
 */
class LlmService : Service() {
    companion object {
        const val MSG_INIT = 1
        const val MSG_LOAD = 2
        const val MSG_UNLOAD = 3
        const val MSG_CANCEL = 4
        const val MSG_GENERATE = 5
        const val MSG_PROGRESS = 6
        const val MSG_RESULT = 7
        const val MSG_ERROR = 8
        const val MSG_INFO = 9
    }

    private val worker = HandlerThread("llm-native").apply { start() }
    private val messenger = Messenger(Incoming(worker.looper))

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        CrashLog.append("Processus moteur IA (:llm) démarré, pid=${Process.myPid()}")
    }

    override fun onBind(intent: Intent): IBinder = messenger.binder

    override fun onDestroy() {
        try { LlamaNative.nativeUnload() } catch (_: Throwable) {}
        worker.quitSafely()
        super.onDestroy()
    }

    private fun reply(to: Messenger?, what: Int, data: Bundle) {
        if (to == null) return
        try {
            val out = Message.obtain(null, what)
            out.data = data
            to.send(out)
        } catch (t: Throwable) {
            CrashLog.append("Impossible de répondre au processus principal", t)
        }
    }

    private inner class Incoming(looper: Looper) : Handler(looper) {
        override fun handleMessage(msg: Message) {
            val replyTo = msg.replyTo
            val id = msg.data.getInt("id", msg.arg1)
            fun bundle(): Bundle = Bundle().apply { putInt("id", id) }
            try {
                when (msg.what) {
                    MSG_INIT -> {
                        val log = File(filesDir, "crash.log").absolutePath
                        LlamaNative.ensureInit(applicationInfo.nativeLibraryDir, log)
                        val info = try { LlamaNative.nativeSystemInfo() } catch (_: Throwable) { "" }
                        reply(replyTo, MSG_INFO, bundle().apply { putString("info", info) })
                    }
                    MSG_LOAD -> {
                        val path = msg.data.getString("path").orEmpty()
                        val ok = LlamaNative.nativeLoad(path)
                        if (ok) reply(replyTo, MSG_RESULT, bundle().apply { putBoolean("ok", true) })
                        else reply(replyTo, MSG_ERROR, bundle().apply {
                            putString("error", "Impossible de charger le modèle (fichier abîmé ou mémoire insuffisante).")
                        })
                    }
                    MSG_UNLOAD -> {
                        LlamaNative.nativeUnload()
                        reply(replyTo, MSG_RESULT, bundle().apply { putBoolean("ok", true) })
                    }
                    MSG_CANCEL -> LlamaNative.nativeCancel()
                    MSG_GENERATE -> {
                        val roles = msg.data.getStringArray("roles") ?: emptyArray()
                        val contents = msg.data.getStringArray("contents") ?: emptyArray()
                        val result = LlamaNative.nativeGenerate(
                            roles, contents,
                            msg.data.getInt("nCtx"), msg.data.getInt("nPredict"),
                            msg.data.getFloat("temperature"), msg.data.getFloat("topP"),
                            msg.data.getFloat("repeatPenalty"), msg.data.getInt("repeatLastN"),
                        ) { generated, prompt ->
                            reply(replyTo, MSG_PROGRESS, bundle().apply {
                                putInt("generated", generated)
                                putInt("prompt", prompt)
                            })
                        }
                        reply(replyTo, MSG_RESULT, bundle().apply { putStringArray("result", result) })
                    }
                    else -> reply(replyTo, MSG_ERROR, bundle().apply { putString("error", "Requête inconnue") })
                }
            } catch (t: Throwable) {
                CrashLog.append("Erreur dans le processus moteur IA", t)
                reply(replyTo, MSG_ERROR, bundle().apply {
                    putString("error", t.message ?: t.javaClass.simpleName)
                })
            }
        }
    }
}
