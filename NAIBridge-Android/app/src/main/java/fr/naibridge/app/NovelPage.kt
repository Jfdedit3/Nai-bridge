package fr.naibridge.app

import android.net.Uri
import android.webkit.WebView
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID
import kotlin.coroutines.resume

/** Reads and edits NovelAI editor fields through the DOM, same scripts as OllamaAssistant.cs. */
class NovelPage(private val view: WebView) {
    data class Editor(val index: Int, val label: String, val text: String) {
        override fun toString(): String {
            val sample = text.replace('\n', ' ').trim()
            return "Champ ${index + 1} — $label " + if (sample.length > 80) sample.take(80) + "…" else sample
        }
    }
    data class Snapshot(val token: String, val editors: List<Editor>)

    val isImagePage: Boolean
        get() {
            val u = view.url?.let(Uri::parse) ?: return false
            val host = u.host ?: return false
            val path = u.path ?: ""
            return u.scheme == "https" && (host == "novelai.net" || host.endsWith(".novelai.net")) && (path == "/image" || path.startsWith("/image/"))
        }

    suspend fun eval(script: String): String = suspendCancellableCoroutine { c ->
        view.evaluateJavascript(script) { c.resume(it ?: "null") }
    }

    private fun decode(raw: String): Any? = try { JSONTokener(raw).nextValue() } catch (_: Exception) { null }

    suspend fun read(): Snapshot {
        if (!isImagePage) throw IllegalStateException("Ouvrez l'éditeur d'images NovelAI.")
        val token = UUID.randomUUID().toString().replace("-", "")
        val script = """
        ((token)=>{
          const visible=e=>e.isConnected&&e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';
          const editors=[...document.querySelectorAll('textarea,[contenteditable="true"],[contenteditable="plaintext-only"]')]
            .filter(e=>visible(e)&&!e.disabled&&!e.readOnly&&!e.closest('[role="dialog"],[aria-modal="true"]')&&!e.parentElement?.closest('[contenteditable="true"],[contenteditable="plaintext-only"]'));
          const read=e=>e.tagName==='TEXTAREA'?e.value:e.innerText;
          window.__naiAssistantSnapshot={token,editors,read,href:location.href};
          return {token,editors:editors.map((e,index)=>({index,label:(e.getAttribute('aria-label')||e.getAttribute('placeholder')||e.getAttribute('data-placeholder')||e.querySelector('[data-placeholder]')?.getAttribute('data-placeholder')||'').slice(0,100),text:read(e)||''}))};
        })
        """.trimIndent() + "(" + JSONObject.quote(token) + ")"
        val result = decode(eval(script)) as? JSONObject
        val editors = mutableListOf<Editor>()
        val array = result?.optJSONArray("editors") ?: JSONArray()
        for (i in 0 until array.length()) {
            val e = array.getJSONObject(i)
            editors += Editor(e.getInt("index"), e.optString("label"), e.optString("text"))
        }
        if (result == null || result.optString("token") != token || editors.isEmpty())
            throw IllegalStateException("Aucun champ visible. Connectez-vous et ouvrez l'éditeur.")
        return Snapshot(token, editors)
    }

    /** Inserts text in one field, then re-reads it. Throws when the insertion cannot be confirmed. */
    suspend fun apply(snapshot: Snapshot, target: Editor, text: String) {
        if (!isImagePage) throw IllegalStateException("La page a changé. Rouvrez l'assistant.")
        val payload = JSONObject().put("token", snapshot.token).put("index", target.index).put("original", target.text).put("text", text).toString()
        val result = eval("""
        ((p)=>{
          const s=window.__naiAssistantSnapshot;
          if(!s||s.token!==p.token||s.href!==location.href)return false;
          const e=s.editors[p.index];
          if(!e||!e.isConnected||!e.getClientRects().length||e.disabled||e.readOnly||(s.read(e)||'')!==p.original)return false;
          e.focus();
          if(e.tagName==='TEXTAREA'){
            Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(e,p.text);
            e.dispatchEvent(new Event('input',{bubbles:true}));
            e.dispatchEvent(new Event('change',{bubbles:true}));
          }else{
            const r=document.createRange();r.selectNodeContents(e);
            const selection=window.getSelection();selection.removeAllRanges();selection.addRange(r);
            if(!document.execCommand('insertText',false,p.text))return false;
          }
          return true;
        })
        """.trimIndent() + "(" + payload + ")")
        delay(250)
        val verified = isImagePage && result == "true" && eval("""
        ((p)=>{const s=window.__naiAssistantSnapshot;const e=s?.editors[p.index];return !!(s&&s.token===p.token&&s.href===location.href&&e?.isConnected&&(s.read(e)||'').trim()===p.text.trim());})
        """.trimIndent() + "(" + payload + ")") == "true"
        if (!verified) throw InsertionException()
    }

    class InsertionException : IllegalStateException("Insertion non confirmée (champ ou page modifié). Le prompt a été copié : collez-le manuellement.")

    /** Adds Character Prompt slots (Female/Male/Other). The async script stores its result for polling. */
    suspend fun addCharacterSlots(cast: List<String>): String {
        val key = "__naiCast" + System.nanoTime()
        val script = "((genders)=>{" + """
          const sleep=ms=>new Promise(r=>setTimeout(r,ms));
          const text=e=>(e.innerText||e.textContent||'').trim();
          const visible=e=>e.getClientRects().length>0;
          return (async()=>{
            let added=0;
            for(const gender of genders){
              const header=[...document.querySelectorAll('div,span,p,h2,h3,label')].find(e=>/^character prompts$/i.test(text(e))&&visible(e));
              if(!header) return 'section Character Prompts introuvable';
              const row=header.parentElement;
              const plus=[...(row?row.querySelectorAll('button'):[])].find(b=>/\+|add/i.test((b.getAttribute('aria-label')||'')+text(b)))
                ||[...document.querySelectorAll('button')].find(b=>visible(b)&&text(b)==='+');
              if(!plus) return 'bouton + introuvable';
              plus.click();
              await sleep(300);
              const opt=[...document.querySelectorAll('button,[role="menuitem"],div,span')].find(e=>visible(e)&&text(e)===gender);
              if(!opt) return 'option '+gender+' introuvable';
              (opt.closest('button,[role="menuitem"]')||opt).click();
              await sleep(250);
              added++;
            }
            return added+' champ(s) Character ajouté(s)';
          })();
        """ + "})(" + JSONArray(cast).toString() + ").then(r=>{window['" + key + "']=String(r)},e=>{window['" + key + "']='erreur : '+e});true"
        eval(script)
        repeat(60) {
            delay(250)
            val value = decode(eval("window['$key']===undefined?null:window['$key']"))
            if (value is String) { eval("delete window['$key']"); return value }
        }
        return "délai dépassé"
    }
}
