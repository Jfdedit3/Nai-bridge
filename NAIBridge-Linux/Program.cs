using System.Net.Http;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using Photino.NET;

namespace NAIBridge.Linux;

static class Program
{
    [STAThread]
    static void Main()
    {
        AppPaths.EnsureLayout();
        AppPaths.ExtractUi();
        new Bridge().Run();
    }
}

sealed class Bridge
{
    static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web);
    readonly HttpClient client = new(new HttpClientHandler { AllowAutoRedirect = false }) { Timeout = TimeSpan.FromSeconds(45) };
    readonly Dictionary<string, string> files = new();
    readonly OllamaEngine ollama = new();
    readonly object gate = new();
    PhotinoWindow window = null!;
    bool userScriptInstalled;
    CancellationTokenSource? search;
    CancellationTokenSource? assistantWork;
    AppSettings settings = AppSettings.Load();
    Rule34Credentials credentials = Rule34Credentials.Load();
    bool importScriptReady;

    public void Run()
    {
        ollama.ApplySettings(settings);
        PhotinoJs.BackToGallery = () => ShowGallery();
        PhotinoJs.ShowAssistant = () => _ = EnsureImportScript();
        window = new PhotinoWindow()
            .SetTitle("NAI Bridge")
            .SetUseOsDefaultSize(false)
            .SetSize(1180, 820)
            .SetMinWidth(640)
            .SetMinHeight(480)
            .Center()
            .SetUseOsDefaultLocation(false)
            .SetGrantBrowserPermissions(true)
            .SetDevToolsEnabled(false)
            .RegisterWindowCreatedHandler((_, _) => EnsureStudioUserScript())
            .RegisterWebMessageReceivedHandler(OnMessage)
            .Load(Path.Combine(AppPaths.UiDir, "index.html"));
        PhotinoJs.Configure(
            window,
            Encoding.UTF8.GetString(AppPaths.Resource("assistant.js")),
            Encoding.UTF8.GetString(AppPaths.Resource("direct-import.js")));
        window.WaitForClose();
        search?.Cancel();
        assistantWork?.Cancel();
        client.Dispose();
    }

    void OnMessage(object? sender, string message) => _ = HandleMessage(message);

    async Task HandleMessage(string message)
    {
        JsonObject? payload = null;
        try
        {
            payload = JsonNode.Parse(message)?.AsObject();
            if (payload is null) return;
            var args = payload["args"]?.AsObject() ?? new JsonObject();
            object? result = payload["cmd"]!.GetValue<string>() switch
            {
                "ready" => SnapshotState(),
                "age_status" => SnapshotState(),
                "age_confirm" => ConfirmAge(args),
                "age_reset" => ResetAge(),
                "quit" => Quit(),
                "search" => await Search(args),
                "stop" => Stop(),
                "studio" => await OpenStudio(),
                "gallery" => ShowGallery(),
                "import_image" => await Import(args["id"]!.GetValue<string>()),
                "import_file" => await ImportFile(),
                "download" => Download(args["id"]!.GetValue<string>()),
                "get_settings" => SnapshotState(),
                "save_credentials" => SaveCredentials(args),
                "save_settings" => SaveSettings(args),
                "check_update" => await CheckUpdate(),
                "ollama_refresh" => await RefreshOllama(),
                "ollama_install" => await InstallOllama(args["model"]?.ToString() ?? ""),
                "ollama_preferred" => RememberModel(args["model"]?.ToString()),
                "ollama_chat" => await Chat(args, false),
                "ollama_analyze" => await Chat(args, true),
                "ollama_edit" => await Edit(args),
                "ollama_stop" => StopAssistant(),
                "ollama_settings" => SnapshotState(),
                "ollama_save_settings" => SaveSettings(args),
                _ => throw new Exception("Commande inconnue")
            };
            if (payload["request"] is JsonNode request)
                Reply(window, request.GetValue<int>(), result, null);
        }
        catch (Exception ex)
        {
            if (payload?["request"] is JsonNode request)
                Reply(window, request.GetValue<int>(), null, ex.Message);
        }
    }

    void Reply(PhotinoWindow target, int request, object? result, string? error)
        => target.SendWebMessage(JsonSerializer.Serialize(new { request, result, error }, Json));

    void Push(PhotinoWindow? target, object payload)
    {
        if (target is null) return;
        target.SendWebMessage(JsonSerializer.Serialize(payload, Json));
    }

    object SnapshotState() => new
    {
        ageConfirmed = AgeConfirmation.HasCurrentConfirmation(),
        credentialsConfigured = credentials.IsConfigured,
        userId = credentials.UserId,
        ollamaUrl = settings.OllamaUrl,
        ollamaWebSearchKey = string.IsNullOrEmpty(settings.OllamaWebSearchKey) ? "" : "********",
        hasWebSearchKey = !string.IsNullOrWhiteSpace(settings.OllamaWebSearchKey),
        version = AppPaths.CurrentVersion
    };

    object ConfirmAge(JsonObject args)
    {
        var raw = args["birth"]?.ToString() ?? "";
        if (!DateTime.TryParse(raw, out var birth)) throw new Exception("Indiquez une date de naissance valide.");
        bool attest = args["attest"]?.GetValue<bool>() ?? false;
        if (!AgeConfirmation.Confirm(birth, attest))
            throw new Exception("Accès refusé : âge inférieur à 18 ans, ou attestation manquante.");
        return SnapshotState();
    }

    object ResetAge()
    {
        var confirm = window.ShowMessage(
            "Accès 18+",
            "Effacer la confirmation locale et fermer NAI Bridge ?",
            PhotinoDialogButtons.YesNo,
            PhotinoDialogIcon.Question);
        if (confirm != PhotinoDialogResult.Yes) return "annulé";
        AgeConfirmation.Reset();
        Environment.Exit(0);
        return "fermé";
    }

    object Quit()
    {
        Environment.Exit(0);
        return null!;
    }

    object SaveCredentials(JsonObject args)
    {
        var next = new Rule34Credentials
        {
            UserId = args["userId"]?.ToString()?.Trim() ?? "",
            ApiKey = args["apiKey"]?.ToString()?.Trim() ?? ""
        };
        if (!next.IsConfigured) throw new Exception("Indiquez un User ID numérique et une clé API Rule34.");
        next.Save();
        credentials = next;
        return SnapshotState();
    }

    object SaveSettings(JsonObject args)
    {
        var url = args["ollamaUrl"]?.ToString()?.Trim();
        if (!string.IsNullOrWhiteSpace(url)) settings.OllamaUrl = url;
        var key = args["ollamaWebSearchKey"]?.ToString();
        if (key is not null && key != "********") settings.OllamaWebSearchKey = key.Trim();
        settings.Save();
        ollama.ApplySettings(settings);
        return SnapshotState();
    }

    async Task<string> CheckUpdate()
    {
        try { return await AppUpdater.CheckAndUpdateAsync(window); }
        catch (Exception ex) { return "Mise à jour impossible : " + ex.Message; }
    }

    object? Stop() { search?.Cancel(); return null; }

    string Cached(string id)
    {
        if (files.TryGetValue(id, out var known) && File.Exists(known)) return known;
        if (id.Length == 0 || !id.All(char.IsAsciiDigit)) throw new Exception("Identifiant invalide");
        string path = Path.Combine(AppPaths.ImagesDir, id + ".png");
        if (!File.Exists(path)) throw new Exception("Image absente du cache");
        return path;
    }

    async Task<object?> ImportFile()
    {
        string[]? paths;
        try
        {
            paths = window.ShowOpenFile(
                "Importer une image",
                Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
                false,
                new (string Name, string[] Extensions)[] { ("Images", new[] { "png", "jpg", "jpeg", "webp" }) });
        }
        catch (Exception ex)
        {
            throw new Exception("Sélecteur de fichier indisponible : " + ex.Message);
        }
        if (paths is null || paths.Length == 0 || string.IsNullOrWhiteSpace(paths[0])) return "Import annulé";
        var source = paths[0];
        if (!File.Exists(source)) throw new Exception("Fichier introuvable.");
        var id = "local-" + Guid.NewGuid().ToString("N")[..12];
        var ext = Path.GetExtension(source);
        if (string.IsNullOrEmpty(ext)) ext = ".png";
        var dest = Path.Combine(AppPaths.ImagesDir, id + ext);
        File.Copy(source, dest, true);
        files[id] = dest;
        await Import(id);
        return "Image envoyée vers l'éditeur NovelAI.";
    }

    async Task<byte[]> Fetch(string url, int limit, CancellationToken token)
    {
        var uri = new Uri(url);
        var host = uri.Host;
        if (uri.Scheme != "https" || !(host == "rule34.xxx" || host.EndsWith(".rule34.xxx"))) throw new Exception("Hôte refusé");
        using var response = await client.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, token);
        response.EnsureSuccessStatusCode();
        using var input = await response.Content.ReadAsStreamAsync(token);
        using var output = new MemoryStream();
        var buffer = new byte[65536];
        int read;
        while ((read = await input.ReadAsync(buffer, token)) > 0)
        {
            if (output.Length + read > limit) throw new Exception("Fichier trop volumineux");
            await output.WriteAsync(buffer.AsMemory(0, read), token);
        }
        return output.ToArray();
    }

    async Task<object> Search(JsonObject args)
    {
        if (!AgeConfirmation.HasCurrentConfirmation()) throw new Exception("Confirmez d'abord que vous avez au moins 18 ans.");
        if (!credentials.IsConfigured) throw new Exception("Ajoutez votre User ID et votre clé API Rule34 dans Réglages.");
        search?.Cancel();
        var cancellation = new CancellationTokenSource();
        search = cancellation;
        var token = cancellation.Token;
        int cursor = args["cursor"]?.GetValue<int>() ?? 0;
        var medium = args["medium"]?.ToString();
        string tags = "novelai" + (medium == "3d" ? " 3d" : medium == "2d" ? " -3d -3d_(artwork)" : "") + " -loli -shota -young -child";
        var items = new List<object>();
        bool exhausted = false;
        try
        {
            while (items.Count < 50)
            {
                token.ThrowIfCancellationRequested();
                string url = "https://api.rule34.xxx/index.php?page=dapi&s=post&q=index&json=1&limit=50&pid=" + cursor / 50 +
                    "&tags=" + Uri.EscapeDataString(tags) + "&user_id=" + Uri.EscapeDataString(credentials.UserId) +
                    "&api_key=" + Uri.EscapeDataString(credentials.ApiKey);
                var posts = JsonNode.Parse(await Fetch(url, 4_000_000, token))!.AsArray();
                int offset = cursor % 50;
                if (offset >= posts.Count) { exhausted = true; break; }
                foreach (var post in posts.Skip(offset))
                {
                    token.ThrowIfCancellationRequested();
                    cursor++;
                    try
                    {
                        var id = post!["id"]!.ToString();
                        if (id.Length == 0 || !id.All(char.IsAsciiDigit)) continue;
                        var bytes = await Fetch(post["file_url"]!.ToString(), 40_000_000, token);
                        bool allowModified = PostPolicy.AllowModified(post);
                        var meta = await Task.Run(() => PngMetadata.Metadata(bytes, allowModified), token);
                        if (meta == null) continue;
                        string path = Path.Combine(AppPaths.ImagesDir, id + ".png");
                        await File.WriteAllBytesAsync(path, bytes, token);
                        files[id] = path;
                        items.Add(new { id, preview = post["preview_url"]?.ToString() ?? post["file_url"]!.ToString(), meta, modifiedException = allowModified && PngMetadata.Edited(meta) });
                        Push(window, new { progress = items.Count });
                    }
                    catch (OperationCanceledException) { throw; }
                    catch { /* Ignore incompatible originals and transient candidate failures. */ }
                    if (items.Count == 50) break;
                }
                if (posts.Count < 50) { exhausted = true; break; }
            }
        }
        catch (OperationCanceledException) { }
        return new { items, cursor, exhausted };
    }

    void EnsureStudioUserScript()
    {
        try
        {
            PhotinoJs.Configure(
                window,
                Encoding.UTF8.GetString(AppPaths.Resource("assistant.js")),
                Encoding.UTF8.GetString(AppPaths.Resource("direct-import.js")));
            userScriptInstalled = PhotinoJs.Attach(window);
        }
        catch
        {
            /* Retry on the next OpenStudio / load-changed. */
        }
    }

    static bool IsNovelAiImage(string? href)
    {
        if (string.IsNullOrWhiteSpace(href)) return false;
        href = href.Trim().Trim('"');
        if (PhotinoJs.IsNovelAiUri(href))
        {
            if (!Uri.TryCreate(href, UriKind.Absolute, out var uri)) return false;
            return uri.AbsolutePath == "/image" || uri.AbsolutePath.StartsWith("/image/") || uri.AbsolutePath == "/" || uri.AbsolutePath.Length == 0;
        }
        return false;
    }

    async Task<object?> OpenStudio()
    {
        window.SetTitle("NAI Bridge — NovelAI");
        EnsureStudioUserScript();
        bool already = false;
        try { already = PhotinoJs.IsNovelAiUri(await PhotinoJs.Evaluate(window, "location.href")); }
        catch { }
        if (!already)
        {
            importScriptReady = false;
            window.Load("https://novelai.net/image");
        }
        PhotinoJs.ShowNativeBar(true);
        _ = EnsureStudioChrome();
        return null;
    }

    object? ShowGallery()
    {
        importScriptReady = false;
        assistantWork?.Cancel();
        PhotinoJs.ShowNativeBar(false);
        window.SetTitle("NAI Bridge");
        window.Load(Path.Combine(AppPaths.UiDir, "index.html"));
        return null;
    }

    async Task EnsureStudioChrome()
    {
        try
        {
            await WaitStudioReady();
            await EnsureImportScript();
            PhotinoJs.ShowNativeBar(true);
        }
        catch
        {
            PhotinoJs.ShowNativeBar(true);
        }
    }

    object RememberModel(string? name)
    {
        ollama.RememberPreferred(name);
        return true;
    }

    object? StopAssistant() { assistantWork?.Cancel(); return null; }

    async Task<object> RefreshOllama()
    {
        ollama.ApplySettings(settings);
        try { return await ollama.RefreshAsync(CancellationToken.None); }
        catch (HttpRequestException)
        {
            return new
            {
                connected = false,
                status = "Ollama indisponible : installez-le (ollama.com/download) puis lancez ollama serve, ou indiquez l'adresse de votre PC dans Réglages (OLLAMA_HOST=0.0.0.0).",
                preferred = settings.PreferredModel,
                models = Array.Empty<object>()
            };
        }
    }

    async Task<object> InstallOllama(string model)
    {
        assistantWork?.Cancel();
        var cts = new CancellationTokenSource();
        assistantWork = cts;
        try
        {
            await ollama.InstallAsync(model, (pct, text) =>
            {
                Push(window, new { pullProgress = true, pct, text });
            }, cts.Token);
            return await RefreshOllama();
        }
        finally
        {
            if (ReferenceEquals(assistantWork, cts)) assistantWork = null;
        }
    }

    static OllamaLogic.Snapshot ReadSnapshot(JsonObject args)
    {
        var snap = args["snapshot"] ?? throw new Exception("Aucun champ visible. Connectez-vous et ouvrez l'éditeur.");
        var parsed = JsonSerializer.Deserialize<OllamaLogic.Snapshot>(snap.ToJsonString(), Json)
            ?? throw new Exception("Aucun champ visible. Connectez-vous et ouvrez l'éditeur.");
        if (parsed.Editors.Length == 0) throw new Exception("Aucun champ visible. Connectez-vous et ouvrez l'éditeur.");
        return parsed;
    }

    async Task<object> Chat(JsonObject args, bool initial)
    {
        var snapshot = ReadSnapshot(args);
        var user = args["user"]?.ToString() ?? "";
        var model = args["model"]?.ToString() ?? settings.PreferredModel ?? "";
        bool online = args["online"]?.GetValue<bool>() ?? false;
        assistantWork?.Cancel();
        var cts = new CancellationTokenSource();
        assistantWork = cts;
        try
        {
            ollama.RememberPreferred(model);
            string evidence = "";
            if (online && !initial && !string.IsNullOrWhiteSpace(user))
            {
                var modelInfo = OllamaLogic.Catalog.FirstOrDefault(m => m.Name == model);
                int context = modelInfo?.Context ?? 4096;
                var query = await ollama.PrepareWebQuery(model, context, user, cts.Token);
                if (!string.IsNullOrWhiteSpace(query))
                {
                    var confirm = window.ShowMessage(
                        "Recherche Internet",
                        "Rechercher sur Internet :\n" + query + " ?",
                        PhotinoDialogButtons.YesNo,
                        PhotinoDialogIcon.Question);
                    if (confirm == PhotinoDialogResult.Yes)
                    {
                        var refs = new StringBuilder();
                        evidence = await ollama.ResearchAsync(query, context, settings.OllamaWebSearchKey, cts.Token, refs);
                        Push(window, new { sources = refs.Length == 0 ? "Aucun résultat trouvé." : refs.ToString() });
                    }
                }
            }
            return await ollama.ChatAsync(user, initial, online, evidence, model, snapshot, cts.Token);
        }
        finally
        {
            if (ReferenceEquals(assistantWork, cts)) assistantWork = null;
        }
    }

    async Task<object> Edit(JsonObject args)
    {
        var snapshot = ReadSnapshot(args);
        var user = args["user"]?.ToString() ?? "";
        var model = args["model"]?.ToString() ?? settings.PreferredModel ?? "";
        int index = args["index"]?.GetValue<int>() ?? -1;
        if (index < 0) throw new Exception("Choisis un champ à modifier.");
        assistantWork?.Cancel();
        var cts = new CancellationTokenSource();
        assistantWork = cts;
        try
        {
            ollama.RememberPreferred(model);
            return await ollama.EditAsync(user, model, snapshot, index, cts.Token);
        }
        finally
        {
            if (ReferenceEquals(assistantWork, cts)) assistantWork = null;
        }
    }

    async Task WaitStudioReady()
    {
        for (int i = 0; i < 60; i++)
        {
            try
            {
                if (IsNovelAiImage(await PhotinoJs.Evaluate(window, "location.href")))
                    return;
            }
            catch { }
            await Task.Delay(500);
        }
        throw new Exception("NovelAI charge encore : attendez l'éditeur puis réessayez.");
    }

    async Task EnsureImportScript()
    {
        if (importScriptReady)
        {
            var exists = await PhotinoJs.Evaluate(window, "typeof window.naiBridgeImport");
            if (exists?.Trim('"') == "function") return;
        }
        var script = Encoding.UTF8.GetString(AppPaths.Resource("direct-import.js"));
        await PhotinoJs.Evaluate(window, script + "\ntrue");
        var assistant = Encoding.UTF8.GetString(AppPaths.Resource("assistant.js"));
        try { await PhotinoJs.Evaluate(window, assistant + "\ntrue"); } catch { }
        importScriptReady = true;
    }

    async Task<object?> Import(string id)
    {
        var bytes = await File.ReadAllBytesAsync(Cached(id));
        await OpenStudio();
        await WaitStudioReady();
        await EnsureImportScript();
        string b64 = Convert.ToBase64String(bytes);
        await PhotinoJs.Evaluate(window, "window.__naiImportBuf=''; true");
        const int chunk = 24000;
        for (int i = 0; i < b64.Length; i += chunk)
        {
            var part = b64.Substring(i, Math.Min(chunk, b64.Length - i));
            await PhotinoJs.Evaluate(window, "window.__naiImportBuf+= " + JsonSerializer.Serialize(part) + "; true");
        }
        await PhotinoJs.Evaluate(window, "window.naiBridgeImport('data:image/png;base64,'+window.__naiImportBuf,'linux'); true", 30000);
        return null;
    }

    object Download(string id)
    {
        var source = Cached(id);
        var suggested = "NovelAI-" + id + ".png";
        string? saved;
        try
        {
            saved = window.ShowSaveFile(
                "Enregistrer le PNG original",
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), suggested),
                new (string Name, string[] Extensions)[] { ("PNG original", new[] { "png" }) });
        }
        catch
        {
            saved = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), suggested);
        }
        if (string.IsNullOrWhiteSpace(saved)) return "Téléchargement annulé";
        if (Directory.Exists(saved)) saved = Path.Combine(saved, suggested);
        if (!saved.EndsWith(".png", StringComparison.OrdinalIgnoreCase)) saved += ".png";
        File.Copy(source, saved, true);
        return saved;
    }
}
