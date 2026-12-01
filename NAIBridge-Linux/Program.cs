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
    PhotinoWindow? studio;
    CancellationTokenSource? search;
    CancellationTokenSource? assistantWork;
    AppSettings settings = AppSettings.Load();
    Rule34Credentials credentials = Rule34Credentials.Load();
    bool importScriptReady;

    public void Run()
    {
        ollama.ApplySettings(settings);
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
            .RegisterWebMessageReceivedHandler(OnGalleryMessage)
            .Load(Path.Combine(AppPaths.UiDir, "index.html"));
        window.WaitForClose();
        search?.Cancel();
        assistantWork?.Cancel();
        client.Dispose();
    }

    void OnGalleryMessage(object? sender, string message) => _ = HandleGallery(message);

    async Task HandleGallery(string message)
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
                "studio" => OpenStudio(),
                "import_image" => await Import(args["id"]!.GetValue<string>()),
                "download" => Download(args["id"]!.GetValue<string>()),
                "get_settings" => SnapshotState(),
                "save_credentials" => SaveCredentials(args),
                "save_settings" => SaveSettings(args),
                "check_update" => await CheckUpdate(),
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
        if (id.Length == 0 || !id.All(char.IsAsciiDigit)) throw new Exception("Identifiant invalide");
        if (files.TryGetValue(id, out var known) && File.Exists(known)) return known;
        string path = Path.Combine(AppPaths.ImagesDir, id + ".png");
        if (!File.Exists(path)) throw new Exception("Image absente du cache");
        return path;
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

    object? OpenStudio()
    {
        if (studio is not null)
        {
            try { studio.SetTopMost(true); studio.SetTopMost(false); } catch { }
            return null;
        }
        importScriptReady = false;
        var created = false;
        studio = new PhotinoWindow(window)
            .SetTitle("NAI Bridge — NovelAI")
            .SetUseOsDefaultSize(false)
            .SetSize(1360, 900)
            .SetMinWidth(850)
            .SetMinHeight(700)
            .SetGrantBrowserPermissions(true)
            .SetDevToolsEnabled(false)
            .RegisterWindowCreatedHandler((_, _) =>
            {
                if (created || studio is null) return;
                created = true;
                try
                {
                    var js = Encoding.UTF8.GetString(AppPaths.Resource("assistant.js"));
                    PhotinoJs.InjectUserScript(studio, js);
                }
                catch { /* Eval fallback after load. */ }
            })
            .RegisterWebMessageReceivedHandler(OnStudioMessage)
            .RegisterWindowClosingHandler((_, _) =>
            {
                studio = null;
                importScriptReady = false;
                assistantWork?.Cancel();
                return false;
            })
            .Load("https://novelai.net/image");
        return null;
    }

    void OnStudioMessage(object? sender, string message) => _ = HandleStudio(message);

    async Task HandleStudio(string message)
    {
        JsonObject? payload = null;
        try
        {
            payload = JsonNode.Parse(message)?.AsObject();
            if (payload is null) return;
            var args = payload["args"]?.AsObject() ?? new JsonObject();
            object? result = payload["cmd"]!.GetValue<string>() switch
            {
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
            if (payload["request"] is JsonNode request && studio is not null)
                Reply(studio, request.GetValue<int>(), result, null);
        }
        catch (Exception ex)
        {
            if (payload?["request"] is JsonNode request && studio is not null)
                Reply(studio, request.GetValue<int>(), null, ex.Message);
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
                if (studio is not null) Push(studio, new { pullProgress = true, pct, text });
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
                if (!string.IsNullOrWhiteSpace(query) && studio is not null)
                {
                    var confirm = studio.ShowMessage(
                        "Recherche Internet",
                        "Rechercher sur Internet :\n" + query + " ?",
                        PhotinoDialogButtons.YesNo,
                        PhotinoDialogIcon.Question);
                    if (confirm == PhotinoDialogResult.Yes)
                    {
                        var refs = new StringBuilder();
                        evidence = await ollama.ResearchAsync(query, context, settings.OllamaWebSearchKey, cts.Token, refs);
                        if (studio is not null) Push(studio, new { sources = refs.Length == 0 ? "Aucun résultat trouvé." : refs.ToString() });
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
        if (studio is null) throw new Exception("Fenêtre NovelAI fermée.");
        for (int i = 0; i < 40; i++)
        {
            try
            {
                var href = await PhotinoJs.Evaluate(studio, "location.href");
                if (href is not null && Uri.TryCreate(href.Trim('"'), UriKind.Absolute, out var uri)
                    && uri.Scheme == "https" && (uri.Host == "novelai.net" || uri.Host.EndsWith(".novelai.net"))
                    && (uri.AbsolutePath == "/image" || uri.AbsolutePath.StartsWith("/image/")))
                    return;
            }
            catch { }
            await Task.Delay(500);
        }
        throw new Exception("NovelAI charge encore : attendez l'éditeur puis réessayez.");
    }

    async Task EnsureImportScript()
    {
        if (studio is null) throw new Exception("Fenêtre NovelAI fermée.");
        if (importScriptReady)
        {
            var exists = await PhotinoJs.Evaluate(studio, "typeof window.naiBridgeImport");
            if (exists?.Trim('"') == "function") return;
        }
        var script = Encoding.UTF8.GetString(AppPaths.Resource("direct-import.js"));
        await PhotinoJs.Evaluate(studio, script + "\ntrue");
        var assistant = Encoding.UTF8.GetString(AppPaths.Resource("assistant.js"));
        try { await PhotinoJs.Evaluate(studio, assistant + "\ntrue"); } catch { }
        importScriptReady = true;
    }

    async Task<object?> Import(string id)
    {
        var bytes = await File.ReadAllBytesAsync(Cached(id));
        OpenStudio();
        await WaitStudioReady();
        await EnsureImportScript();
        string b64 = Convert.ToBase64String(bytes);
        await PhotinoJs.Evaluate(studio!, "window.__naiImportBuf=''; true");
        const int chunk = 24000;
        for (int i = 0; i < b64.Length; i += chunk)
        {
            var part = b64.Substring(i, Math.Min(chunk, b64.Length - i));
            await PhotinoJs.Evaluate(studio!, "window.__naiImportBuf+= " + JsonSerializer.Serialize(part) + "; true");
        }
        await PhotinoJs.Evaluate(studio!, "window.naiBridgeImport('data:image/png;base64,'+window.__naiImportBuf,'linux'); true", 30000);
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
