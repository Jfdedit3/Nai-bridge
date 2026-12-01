package fr.naibridge.app

import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Rule34 credentials (encrypted), Ollama server, web search key, 18+ reset and updates. */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val secure = SecureStore(this)
        val prefs = AppPrefs(this)
        val pad = Ui.dp(this, 16)
        val root = Ui.vertical(this).apply { setPadding(pad, pad, pad, pad); setBackgroundColor(Ui.BG) }
        fun section(title: String) = root.addView(Ui.text(this, title, 17f, Ui.ACCENT, bold = true), Ui.lp(top = Ui.dp(this, 18)))
        fun note(text: String) = root.addView(Ui.text(this, text, 12f, Ui.MUTED), Ui.lp(top = Ui.dp(this, 4)))

        root.addView(Ui.text(this, "Réglages NAI Bridge", 20f, Ui.TEXT, bold = true))

        section("Rule34 API")
        val user = Ui.edit(this, "User ID (chiffres)").apply { setText(secure.get(SecureStore.RULE34_USER)); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val key = Ui.edit(this, if (secure.get(SecureStore.RULE34_KEY).isNotEmpty()) "Clé API enregistrée (laisser vide pour la garder)" else "Clé API", password = true)
        root.addView(user, Ui.lp(top = Ui.dp(this, 8)))
        root.addView(key, Ui.lp(top = Ui.dp(this, 8)))
        note("Chiffrées sur ce téléphone avec une clé du Keystore Android. Elles ne sont jamais incluses dans l'APK. Vous les trouvez sur rule34.xxx, Mon compte › Options › API Access Credentials.")

        section("Assistant IA")
        val ollama = Ui.edit(this, "Serveur Ollama facultatif, ex. http://192.168.1.20:11434").apply {
            setText(prefs.ollamaUrl); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        root.addView(ollama, Ui.lp(top = Ui.dp(this, 8)))
        note("Les modèles du téléphone (llama.cpp) marchent sans serveur. Pour les gros modèles Dolphin, lancez Ollama sur le PC avec OLLAMA_HOST=0.0.0.0 et indiquez son adresse ici (même Wi-Fi).")
        val web = Ui.edit(this, "Clé Ollama Web Search facultative (sinon Wikipédia)", password = true).apply { setText(secure.get(SecureStore.OLLAMA_WEB_KEY)) }
        root.addView(web, Ui.lp(top = Ui.dp(this, 8)))
        val status = Ui.text(this, "", 13f, Ui.ASSISTANT)

        val save = Ui.button(this, "Enregistrer", Ui.GREEN) {
            val id = user.text.toString().trim()
            if (id.isNotEmpty() && !id.all { it in '0'..'9' }) { status.text = "Le User ID doit être numérique."; return@button }
            val url = ollama.text.toString().trim()
            if (url.isNotEmpty() && !Regex("^https?://[^\\s/]+(:\\d+)?/?$").matches(url)) { status.text = "Adresse Ollama invalide (ex. http://192.168.1.20:11434)."; return@button }
            secure.put(SecureStore.RULE34_USER, id)
            key.text.toString().trim().takeIf { it.isNotEmpty() }?.let { secure.put(SecureStore.RULE34_KEY, it) }
            secure.put(SecureStore.OLLAMA_WEB_KEY, web.text.toString().trim())
            prefs.ollamaUrl = url
            key.setText("")
            setResult(RESULT_OK)
            status.text = "Réglages enregistrés et chiffrés."
        }
        val test = Ui.button(this, "Tester Ollama") {
            val url = ollama.text.toString().trim().trimEnd('/')
            if (url.isEmpty()) { status.text = "Aucune adresse Ollama."; return@button }
            status.text = "Connexion à $url…"
            lifecycleScope.launch {
                status.text = try {
                    val tags = org.json.JSONObject(Http.text("$url/api/tags", timeoutMs = 8_000)).optJSONArray("models")?.length() ?: 0
                    "Ollama connecté : $tags modèle(s) installé(s)."
                } catch (e: Exception) { "Ollama injoignable : " + (e.message ?: e.javaClass.simpleName) }
            }
        }
        val clearKey = Ui.button(this, "Effacer les identifiants Rule34") {
            secure.put(SecureStore.RULE34_USER, null); secure.put(SecureStore.RULE34_KEY, null); user.setText(""); status.text = "Identifiants effacés."
        }
        root.addView(Ui.row(this, save, test, clearKey), Ui.lp(top = Ui.dp(this, 16)))
        root.addView(status, Ui.lp(top = Ui.dp(this, 8)))

        section("Mises à jour")
        note("Version installée : ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        val update = Ui.button(this, "Vérifier et installer") {
            lifecycleScope.launch {
                try { AppUpdater.checkAndUpdate(this@SettingsActivity) }
                catch (e: Exception) { Ui.info(this@SettingsActivity, "Mise à jour", e.message ?: e.toString()) }
            }
        }
        root.addView(Ui.row(this, update), Ui.lp(top = Ui.dp(this, 8)))

        section("Accès 18+")
        val reset = Ui.button(this, "Réinitialiser la confirmation et fermer") {
            lifecycleScope.launch {
                if (Ui.confirm(this@SettingsActivity, "Accès 18+", "Effacer la confirmation locale et fermer NAI Bridge ?")) {
                    AgeConfirmation.reset(this@SettingsActivity)
                    setResult(RESULT_FIRST_USER)
                    finishAffinity()
                }
            }
        }
        root.addView(Ui.row(this, reset), Ui.lp(top = Ui.dp(this, 8)))

        section("Journal des erreurs")
        note("Si l'application plante en chargeant un modèle, copiez ce journal et envoyez-le pour le diagnostic. Il ne contient pas vos identifiants.")
        val copyLog = Ui.button(this, "Copier le journal") {
            status.text = if (CrashLog.copyToClipboard(this)) "Journal copié dans le presse-papiers." else "Aucun journal pour le moment."
        }
        root.addView(Ui.row(this, copyLog), Ui.lp(top = Ui.dp(this, 8)))

        section("À propos")
        note("Inférence sur le téléphone : llama.cpp (licence MIT), modèles GGUF téléchargés depuis Hugging Face. Code source : github.com/${BuildConfig.GITHUB_REPO}")
        val close = Ui.button(this, "Fermer") { finish() }
        root.addView(Ui.row(this, close), Ui.lp(top = Ui.dp(this, 16)))

        setContentView(ScrollView(this).apply { addView(root); isFillViewport = true; setBackgroundColor(Ui.BG) })
    }
}
