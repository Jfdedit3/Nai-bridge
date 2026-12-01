package fr.naibridge.app

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.plus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Android port of Program.cs (Bridge): the shared gallery UI, the NovelAI "studio"
 * WebView with direct import, and the assistant panel next to (or below) NovelAI.
 */
class MainActivity : ComponentActivity(), AssistantPanel.Host {
    /** lifecycleScope plus a handler: a failing coroutine is logged and shown instead of closing the app. */
    private val uiScope by lazy {
        lifecycleScope + CoroutineExceptionHandler { _, e ->
            CrashLog.append("Erreur interceptée (interface)", e)
            try { toast("Erreur : " + (e.message ?: e.javaClass.simpleName)) } catch (_: Throwable) {}
        }
    }
    private lateinit var gallery: WebView
    private var galleryProxy: JavaScriptReplyProxy? = null
    private lateinit var root: FrameLayout
    private var studio: LinearLayout? = null
    private var split: LinearLayout? = null
    private var novel: WebView? = null
    private var assistant: AssistantPanel? = null
    private var assistantVisible = true
    private var desktopMode = false
    private var ready = false
    private var searchJob: Job? = null
    private lateinit var search: Rule34Search
    private lateinit var secure: SecureStore

    private var pendingImport: Pair<Uri, Long>? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var downloadRequest: Pair<Int, String>? = null
    private var ggufPick: CompletableDeferred<Pair<Uri, String>?>? = null

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        fileCallback = null
    }
    private val createPng = registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri -> finishDownload(uri) }
    private val openGguf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        ggufPick?.complete(uri?.let { it to displayName(it) })
        ggufPick = null
    }
    private val settings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) assistant?.reloadSettings()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        secure = SecureStore(this)
        search = Rule34Search(File(filesDir, "images"))
        root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (studio?.visibility == View.VISIBLE) showGallery() else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        AgeConfirmation.confirm(this) { ok -> if (ok) initialize() else finish() }
    }

    // ---------------- gallery (ui/index.html from the Windows build) ----------------
    @SuppressLint("SetJavaScriptEnabled")
    private fun initialize() {
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/ui/") { path -> asset("ui/$path") }
            .build()
        gallery = WebView(this).apply {
            setBackgroundColor(Ui.BG)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = loader.shouldInterceptRequest(request.url)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !request.url.toString().startsWith(GALLERY_ORIGIN + "/")
            }
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            Ui.info(this, "NAI Bridge", "Mettez à jour « Android System WebView » (Play Store) : cette version est trop ancienne.")
            return
        }
        WebViewCompat.addWebMessageListener(gallery, "NAIBridgeNative", setOf(GALLERY_ORIGIN)) { _, message, _, isMainFrame, proxy ->
            if (!isMainFrame) return@addWebMessageListener
            galleryProxy = proxy
            receive(message.data ?: return@addWebMessageListener)
        }
        root.addView(gallery, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        gallery.loadUrl("$GALLERY_ORIGIN/ui/index.html")
    }

    private fun asset(path: String): WebResourceResponse? = try {
        val mime = when {
            path.endsWith(".html") -> "text/html"
            path.endsWith(".js") -> "application/javascript"
            path.endsWith(".css") -> "text/css"
            else -> "application/octet-stream"
        }
        var bytes = assets.open(path).use { it.readBytes() }
        if (path == "ui/index.html") {
            val shim = assets.open("android/shim.js").use { String(it.readBytes(), Charsets.UTF_8) }
            bytes = String(bytes, Charsets.UTF_8).replace("<script src=\"app.js\"></script>", "<script>$shim</script><script src=\"app.js\"></script>").toByteArray()
        }
        WebResourceResponse(mime, "utf-8", ByteArrayInputStream(bytes))
    } catch (_: Exception) { null }

    private fun post(json: JSONObject) {
        galleryProxy?.postMessage(json.toString())
    }

    private fun reply(request: Int, result: Any?, error: String?) {
        post(JSONObject().put("request", request).put("result", result ?: JSONObject.NULL).put("error", error ?: JSONObject.NULL))
    }

    private fun receive(data: String) {
        val message = try { JSONObject(data) } catch (_: Exception) { return }
        val cmd = message.optString("cmd")
        if (cmd == "__settings") { openSettings(); return }
        if (cmd == "__menu") { showMenu(gallery); return }
        val request = message.optInt("request", -1)
        val args = message.optJSONObject("args") ?: JSONObject()
        uiScope.launch {
            try {
                val result: Any? = when (cmd) {
                    "search" -> doSearch(args)
                    "stop" -> { search.stop(); null }
                    "studio" -> { openStudio(); null }
                    "import_image" -> { import(args.getString("id")); null }
                    "download" -> { download(request, args.getString("id")); return@launch }
                    "save_credentials" -> {
                        val user = args.optString("userId").trim()
                        if (user.isEmpty() || !user.all { it in '0'..'9' }) throw IllegalStateException("User ID numérique requis.")
                        secure.put(SecureStore.RULE34_USER, user); secure.put(SecureStore.RULE34_KEY, args.optString("apiKey").trim()); null
                    }
                    else -> throw IllegalStateException("Commande inconnue")
                }
                reply(request, result, null)
            } catch (e: Exception) {
                reply(request, null, e.message ?: e.toString())
            }
        }
    }

    private suspend fun doSearch(args: JSONObject): JSONObject {
        search.stop()
        searchJob?.cancel()
        val result = search.search(
            args.optInt("cursor", 0), args.optString("medium"),
            secure.get(SecureStore.RULE34_USER), secure.get(SecureStore.RULE34_KEY),
        ) { count -> runOnUiThread { post(JSONObject().put("progress", count)) } }
        return JSONObject().put("items", result.items).put("cursor", result.cursor).put("exhausted", result.exhausted)
    }

    private fun download(request: Int, id: String) {
        try { search.cached(id) } catch (e: Exception) { reply(request, null, e.message); return }
        downloadRequest = request to id
        createPng.launch("NovelAI-$id.png")
    }

    private fun finishDownload(uri: Uri?) {
        val (request, id) = downloadRequest ?: return
        downloadRequest = null
        if (uri == null) { reply(request, "Téléchargement annulé", null); return }
        uiScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { out -> search.cached(id).inputStream().use { it.copyTo(out) } } ?: throw IllegalStateException("Destination illisible")
                }
                reply(request, "Enregistré : " + displayName(uri), null)
            } catch (e: Exception) { reply(request, null, e.message) }
        }
    }

    // ---------------- NovelAI studio ----------------
    @SuppressLint("SetJavaScriptEnabled")
    private fun openStudio() {
        if (studio != null) { showStudio(); return }
        val web = WebView(this).apply {
            setBackgroundColor(Ui.BG)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url
                    if (isNovel(url)) return false
                    if (request.isForMainFrame && (url.scheme == "https" || url.scheme == "http")) {
                        try { startActivity(Intent(Intent.ACTION_VIEW, url)) } catch (_: Exception) { }
                    }
                    return true
                }
                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { ready = false }
                override fun onPageFinished(view: WebView, url: String?) { ready = url?.let { isNovel(Uri.parse(it)) } == true }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                    fileCallback?.onReceiveValue(null)
                    // An explicit "Importer" just happened: hand NovelAI the original PNG instead of opening the picker.
                    pendingImport?.let { (uri, time) ->
                        pendingImport = null
                        if (System.currentTimeMillis() - time < 60_000) { callback.onReceiveValue(arrayOf(uri)); return true }
                    }
                    fileCallback = callback
                    return try { fileChooser.launch(params.createIntent()); true } catch (_: Exception) { fileCallback = null; false }
                }
            }
            setDownloadListener { url, _, disposition, mime, _ -> saveDownload(url, disposition, mime) }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "NAIBridgeNovel", setOf("https://novelai.net", "https://*.novelai.net")) { _, message, _, _, _ ->
                val data = try { JSONObject(message.data ?: "") } catch (_: Exception) { return@addWebMessageListener }
                saveDataUrl(data.optString("name", "novelai.png"), data.optString("data"))
            }
        }
        novel = web
        val panel = AssistantPanel(this, uiScope, web, this)
        assistant = panel

        val toolbar = FlowRow(this).apply {
            setBackgroundColor(Ui.PANEL)
            setPadding(Ui.dp(context, 6), Ui.dp(context, 4), Ui.dp(context, 6), Ui.dp(context, 4))
            addView(Ui.button(context, "‹ Galerie") { showGallery() })
            addView(Ui.button(context, "✦ Assistant IA", Ui.GREEN) { b ->
                assistantVisible = !assistantVisible
                panel.visible = assistantVisible
                panel.view.visibility = if (assistantVisible) View.VISIBLE else View.GONE
                b.background = Ui.box(if (assistantVisible) Ui.GREEN else Ui.BUTTON)
            })
            addView(Ui.button(context, "↻") { web.reload() })
            addView(Ui.button(context, "⋮") { showMenu(it) })
        }
        val splitLayout = LinearLayout(this)
        splitLayout.addView(web)
        splitLayout.addView(panel.view)
        split = splitLayout
        layoutSplit()
        val container = Ui.vertical(this).apply {
            setBackgroundColor(Ui.BG)
            addView(toolbar, Ui.lp())
            addView(splitLayout, Ui.lp(h = 0, weight = 1f))
        }
        studio = container
        root.addView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        web.loadUrl("https://novelai.net/image")
        showStudio()
    }

    private fun isNovel(uri: Uri): Boolean {
        val host = uri.host ?: return false
        return uri.scheme == "https" && (host == "novelai.net" || host.endsWith(".novelai.net"))
    }

    /** Side panel on wide screens, bottom panel on phones in portrait. */
    private fun layoutSplit() {
        val layout = split ?: return
        val web = novel ?: return
        val panel = assistant?.view ?: return
        val wide = resources.configuration.screenWidthDp >= 720 || resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        layout.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (wide) {
            web.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            panel.layoutParams = LinearLayout.LayoutParams(Ui.dp(this, if (resources.configuration.screenWidthDp >= 900) 400 else 340), ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            web.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.52f)
            panel.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.48f)
        }
        layout.requestLayout()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        layoutSplit()
    }

    private fun showStudio() {
        studio?.visibility = View.VISIBLE
        assistant?.visible = assistantVisible
        if (::gallery.isInitialized) gallery.visibility = View.GONE
    }

    private fun showGallery() {
        studio?.visibility = View.GONE
        assistant?.visible = false
        gallery.visibility = View.VISIBLE
    }

    private suspend fun import(id: String) {
        val file = search.cached(id)
        openStudio()
        val web = novel ?: return
        var waited = 0
        while (!ready && waited < 30_000) { delay(250); waited += 250 }
        if (!ready) throw IllegalStateException("NovelAI charge encore : attendez l'éditeur puis réessayez.")
        val bytes = withContext(Dispatchers.IO) { file.readBytes() }
        val copy = File(cacheDir, "import/NAI-Bridge-import.png").apply { parentFile?.mkdirs(); writeBytes(bytes) }
        pendingImport = FileProvider.getUriForFile(this, "$packageName.files", copy) to System.currentTimeMillis()
        val script = assets.open("direct-import.js").use { String(it.readBytes(), Charsets.UTF_8) }
        val url = "data:image/png;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        web.evaluateJavascript(script + "\nwindow.naiBridgeImport(" + JSONObject.quote(url) + ",'android');", null)
    }

    // ---------------- NovelAI downloads (generated images) ----------------
    private fun saveDownload(url: String, disposition: String?, mime: String?) {
        val name = Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)").find(disposition ?: "")?.groupValues?.get(1)
            ?: "NovelAI-" + System.currentTimeMillis() + if (mime?.contains("zip") == true) ".zip" else ".png"
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            novel?.evaluateJavascript("""
              (async(u,name)=>{const b=await (await fetch(u)).blob();const r=new FileReader();
                r.onload=()=>NAIBridgeNovel.postMessage(JSON.stringify({name,data:r.result}));r.readAsDataURL(b);})(${JSONObject.quote(url)},${JSONObject.quote(name)})
            """.trimIndent(), null)
        } else if (url.startsWith("https://")) {
            uiScope.launch {
                try {
                    val bytes = Http.request(url, limit = 200_000_000, followRedirects = true, timeoutMs = 60_000)
                    saveBytes(name, mime ?: "application/octet-stream", bytes)
                } catch (e: Exception) { toast("Téléchargement impossible : " + e.message) }
            }
        }
    }

    private fun saveDataUrl(name: String, dataUrl: String) {
        val m = Regex("^data:([^;,]*)(;base64)?,(.*)$", RegexOption.DOT_MATCHES_ALL).find(dataUrl) ?: return
        val bytes = if (m.groupValues[2].isNotEmpty()) Base64.decode(m.groupValues[3], Base64.DEFAULT) else Uri.decode(m.groupValues[3]).toByteArray()
        uiScope.launch { saveBytes(name, m.groupValues[1].ifEmpty { "image/png" }, bytes) }
    }

    private suspend fun saveBytes(name: String, mime: String, bytes: ByteArray) {
        try {
            val where = withContext(Dispatchers.IO) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val image = mime.startsWith("image/")
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, (if (image) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS) + "/NAI Bridge")
                    }
                    val collection = if (image) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    val uri = contentResolver.insert(collection, values) ?: throw IllegalStateException("MediaStore indisponible")
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    (if (image) "Images" else "Téléchargements") + "/NAI Bridge/" + name
                } else {
                    val dir = File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "NAI Bridge").apply { mkdirs() }
                    File(dir, name).writeBytes(bytes)
                    dir.absolutePath + "/" + name
                }
            }
            toast("Enregistré : $where")
        } catch (e: Exception) { toast("Enregistrement impossible : " + e.message) }
    }

    // ---------------- menus, settings, helpers ----------------
    private fun showMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 5, 0, "Modèles IA")
        menu.menu.add(0, 1, 1, "Réglages")
        menu.menu.add(0, 2, 2, "Mises à jour : vérifier et installer")
        if (novel != null) menu.menu.add(0, 4, 3, if (desktopMode) "NovelAI : affichage mobile" else "NovelAI : affichage ordinateur")
        menu.menu.add(0, 3, 4, "Accès 18+ : réinitialiser la confirmation et fermer")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                5 -> {
                    if (assistant == null) openStudio()
                    assistant?.openModelManager()
                }
                1 -> openSettings()
                2 -> uiScope.launch {
                    try { AppUpdater.checkAndUpdate(this@MainActivity) } catch (e: Exception) { Ui.info(this@MainActivity, "Mise à jour", e.message ?: e.toString()) }
                }
                3 -> uiScope.launch {
                    if (Ui.confirm(this@MainActivity, "Accès 18+", "Effacer la confirmation locale et fermer NAI Bridge ?")) {
                        AgeConfirmation.reset(this@MainActivity); search.stop(); finishAffinity()
                    }
                }
                4 -> toggleDesktop()
            }
            true
        }
        menu.show()
    }

    private fun toggleDesktop() {
        val web = novel ?: return
        desktopMode = !desktopMode
        web.settings.userAgentString = if (desktopMode)
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36" else null
        web.reload()
    }

    override fun openSettings() { settings.launch(Intent(this, SettingsActivity::class.java)) }

    override suspend fun pickGguf(): Pair<Uri, String>? {
        val deferred = CompletableDeferred<Pair<Uri, String>?>()
        ggufPick = deferred
        openGguf.launch(arrayOf("*/*"))
        return deferred.await()
    }

    private fun displayName(uri: Uri): String = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "fichier"
    } catch (_: Exception) { uri.lastPathSegment ?: "fichier" }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        search.stop()
        super.onDestroy()
    }

    companion object {
        const val GALLERY_ORIGIN = "https://appassets.androidplatform.net"
    }
}
