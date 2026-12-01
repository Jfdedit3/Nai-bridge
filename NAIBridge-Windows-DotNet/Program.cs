using System.Drawing;
using System.IO.Compression;
using System.Reflection;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace NAIBridge;

static class Program
{
    [STAThread]
    static void Main()
    {
        ApplicationConfiguration.Initialize();
        if (!AgeConfirmation.ConfirmAccess()) return;
        Application.Run(new Bridge());
    }
}

sealed class Bridge : Form
{
    readonly WebView2 gallery = new() { Dock = DockStyle.Fill };
    readonly HttpClient client = new(new HttpClientHandler { AllowAutoRedirect = false }) { Timeout = TimeSpan.FromSeconds(45) };
    readonly string data = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "NAIBridgeWindows");
    readonly Dictionary<string, string> files = new();
    CancellationTokenSource? search;
    Form? studio;
    WebView2? novel;
    CoreWebView2Environment? environment;
    JsonObject credentials = null!;
    bool ready;

    public Bridge()
    {
        Text = "NAI Bridge"; Width = 1180; Height = 820; MinimumSize = new Size(640, 480);
        BackColor = Color.FromArgb(23, 21, 26);
        var menu = new MenuStrip { Dock = DockStyle.Top };
        var access = new ToolStripMenuItem("Accès 18+");
        var reset = new ToolStripMenuItem("Réinitialiser la confirmation et fermer");
        reset.Click += (_, _) => {
            if (MessageBox.Show(this, "Effacer la confirmation locale et fermer NAI Bridge ?", "Accès 18+", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
            try { AgeConfirmation.Reset(); }
            catch (Exception ex) { MessageBox.Show(this, ex.Message, "Accès 18+", MessageBoxButtons.OK, MessageBoxIcon.Warning); return; }
            search?.Cancel();
            Close();
        };
        access.DropDownItems.Add(reset); menu.Items.Add(access);
        var updates = new ToolStripMenuItem("Mises à jour");
        var check = new ToolStripMenuItem("Vérifier et installer");
        check.Click += async (_, _) => {
            try { await AppUpdater.CheckAndUpdateAsync(this); }
            catch (Exception ex) { MessageBox.Show(this, ex.Message, "Mise à jour", MessageBoxButtons.OK, MessageBoxIcon.Warning); }
        };
        updates.DropDownItems.Add(check);
        menu.Items.Add(updates);
        var shell = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 2, Margin = Padding.Empty, Padding = Padding.Empty };
        shell.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        shell.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        shell.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        shell.Controls.Add(menu, 0, 0);
        shell.Controls.Add(gallery, 0, 1);
        Controls.Add(shell);
        MainMenuStrip = menu;
        Shown += async (_, _) => {
            try { await Initialize(); }
            catch (Exception e) { MessageBox.Show("Démarrage impossible : " + e.Message + "\nInstallez Microsoft Edge WebView2 Runtime.", "NAI Bridge"); }
        };
        FormClosed += (_, _) => { search?.Cancel(); client.Dispose(); studio?.Dispose(); };
    }

    static byte[] Resource(string suffix)
    {
        var asm = Assembly.GetExecutingAssembly();
        var name = asm.GetManifestResourceNames().Single(n => n.EndsWith("." + suffix, StringComparison.Ordinal));
        using var input = asm.GetManifestResourceStream(name)!;
        using var output = new MemoryStream(); input.CopyTo(output); return output.ToArray();
    }
    async Task Initialize()
    {
        Directory.CreateDirectory(data); Directory.CreateDirectory(Path.Combine(data, "images"));
        var ui = Path.Combine(data, "ui"); Directory.CreateDirectory(ui);
        foreach (var name in new[] { "index.html", "app.js", "style.css" })
            File.WriteAllBytes(Path.Combine(ui, name), Resource(name));
        credentials = JsonNode.Parse(Resource("credentials.local.json"))!.AsObject();
        environment = await CoreWebView2Environment.CreateAsync(null, Path.Combine(data, "webview"));
        await gallery.EnsureCoreWebView2Async(environment);
        gallery.CoreWebView2.SetVirtualHostNameToFolderMapping("nai.local", ui, CoreWebView2HostResourceAccessKind.DenyCors);
        gallery.CoreWebView2.Settings.AreDevToolsEnabled = false;
        gallery.CoreWebView2.NavigationStarting += (_, e) => {
            if (!e.Uri.StartsWith("https://nai.local/", StringComparison.Ordinal)) e.Cancel = true;
        };
        gallery.CoreWebView2.WebMessageReceived += Receive;
        gallery.Source = new Uri("https://nai.local/index.html");
    }
    async void Receive(object? sender, CoreWebView2WebMessageReceivedEventArgs e)
    {
        if (!e.Source.StartsWith("https://nai.local/", StringComparison.Ordinal)) return;
        JsonObject? message = null;
        try {
            message = JsonNode.Parse(e.WebMessageAsJson)!.AsObject();
            var args = message["args"]?.AsObject() ?? new JsonObject();
            object? result = message["cmd"]!.GetValue<string>() switch {
                "search" => await Search(args),
                "stop" => Stop(),
                "studio" => await OpenStudio(),
                "import_image" => await Import(args["id"]!.GetValue<string>()),
                "import_file" => await ImportFile(),
                "download" => Download(args["id"]!.GetValue<string>()),
                "save_credentials" => throw new Exception("La clé API est intégrée et non modifiable dans cette version."),
                _ => throw new Exception("Commande inconnue")
            };
            Reply(message["request"]!.GetValue<int>(), result, null);
        }
        catch (Exception ex) {
            if (message?["request"] is JsonNode request) Reply(request.GetValue<int>(), null, ex.Message);
        }
    }
    void Reply(int request, object? result, string? error)
        => gallery.CoreWebView2.PostWebMessageAsJson(JsonSerializer.Serialize(new { request, result, error }));
    object? Stop() { search?.Cancel(); return null; }
    static bool Active(JsonNode? v) => v switch {
        null => false, JsonArray a => a.Count > 0, JsonObject o => o.Count > 0,
        JsonValue j when j.TryGetValue<bool>(out var b) => b,
        JsonValue j when j.TryGetValue<double>(out var n) => n > 0,
        _ => !string.IsNullOrWhiteSpace(v.ToString())
    };
    static bool Edited(JsonNode? node)
    {
        if (node is not JsonObject o) return false;
        foreach (var (key, value) in o) {
            var k = key.ToLowerInvariant();
            if ((k.StartsWith("reference_") || k.StartsWith("director_reference_")
                || new[] { "img2img", "image2image", "inpaint", "infill", "outpaint", "vibe_transfer", "vibes" }.Contains(k)) && Active(value)) return true;
            if (new[] { "request_type", "model_name" }.Contains(k)
                && new[] { "img2img", "image2image", "inpaint", "infill", "outpaint", "vibe" }.Any(s => (value?.ToString() ?? "").Contains(s, StringComparison.OrdinalIgnoreCase))) return true;
            if (value is JsonObject && Edited(value)) return true;
        }
        return false;
    }
    static byte[] Inflate(byte[] bytes, bool gzip)
    {
        using var source = new MemoryStream(bytes);
        using Stream decoder = gzip ? new GZipStream(source, CompressionMode.Decompress) : new ZLibStream(source, CompressionMode.Decompress);
        using var output = new MemoryStream();
        var buffer = new byte[8192]; int read;
        while ((read = decoder.Read(buffer)) > 0) {
            if (output.Length + read > 2_000_000) throw new Exception("Métadonnées trop volumineuses");
            output.Write(buffer, 0, read);
        }
        return output.ToArray();
    }
    static JsonNode? Accept(JsonNode? node, bool allowModified) =>
        node is JsonObject o && PostPolicy.AcceptMetadata(
            o.ContainsKey("prompt") || o.ContainsKey("v4_prompt"), Edited(o), allowModified) ? node : null;
    static uint Big(byte[] bytes, int offset) => System.Buffers.Binary.BinaryPrimitives.ReadUInt32BigEndian(bytes.AsSpan(offset,4));
    internal static JsonNode? Metadata(byte[] bytes, bool allowModified = false)
    {
        if (bytes.Length < 24 || !bytes.AsSpan(0,8).SequenceEqual(new byte[] {137,80,78,71,13,10,26,10})) return null;
        string software = "", comment = "";
        for (int p = 8; p + 12 <= bytes.Length;) {
            uint size = Big(bytes,p);
            if (size > bytes.Length - p - 12) return null;
            int length = (int)size;
            string kind = Encoding.ASCII.GetString(bytes,p+4,4);
            if (kind is "tEXt" or "zTXt") {
                var body = bytes.AsSpan(p+8,length).ToArray();
                int z = Array.IndexOf(body,(byte)0);
                if (z >= 0) {
                    var key = Encoding.ASCII.GetString(body,0,z);
                    byte[] text = kind == "zTXt" ? Inflate(body[(z+2)..],false) : body[(z+1)..];
                    string value = Encoding.UTF8.GetString(text);
                    if (key == "Software") software = value;
                    if (key == "Comment") comment = value;
                }
            }
            p += length+12; if (kind=="IEND") break;
        }
        if (software=="NovelAI" && comment.Length>0) return Accept(JsonNode.Parse(comment), allowModified);
        if (Big(bytes,16)>12000 || Big(bytes,20)>12000 || (ulong)Big(bytes,16)*Big(bytes,20)>36_000_000) return null;
        using var stream = new MemoryStream(bytes);
        using var image = new Bitmap(stream);
        var hidden = new List<byte>(); int bit = 0; byte current = 0;
        int required = 19;
        for (int x=0;x<image.Width;x++) for(int y=0;y<image.Height;y++) {
            current = (byte)((current<<1)|(image.GetPixel(x,y).A&1));
            if (++bit!=8) continue;
            hidden.Add(current); bit=0;current=0;
            if(hidden.Count==15 && Encoding.ASCII.GetString(hidden.ToArray())!="stealth_pngcomp") return null;
            if(hidden.Count==19) {
                uint bits=Big(hidden.ToArray(),15);
                if(bits%8!=0 || bits/8>2_000_000) return null;
                required=19+(int)(bits/8);
            }
            if(hidden.Count>=required) {
                var outer=JsonNode.Parse(Inflate(hidden.Skip(19).ToArray(),true));
                if(outer?["Software"]?.ToString()!="NovelAI") return null;
                var inner=outer["Comment"];
                return Accept(inner is JsonValue ? JsonNode.Parse(inner.ToString()) : inner?.DeepClone(), allowModified);
            }
        }
        return null;
    }
    async Task<byte[]> Fetch(string url, int limit, CancellationToken token)
    {
        var uri = new Uri(url); var host = uri.Host;
        if(uri.Scheme!="https" || !(host=="rule34.xxx" || host.EndsWith(".rule34.xxx"))) throw new Exception("Hôte refusé");
        using var response=await client.GetAsync(uri,HttpCompletionOption.ResponseHeadersRead,token);
        response.EnsureSuccessStatusCode();
        using var input=await response.Content.ReadAsStreamAsync(token); using var output=new MemoryStream();
        var buffer=new byte[65536];int read;
        while((read=await input.ReadAsync(buffer,token))>0) {
            if(output.Length+read>limit) throw new Exception("Fichier trop volumineux");
            await output.WriteAsync(buffer.AsMemory(0,read),token);
        }
        return output.ToArray();
    }
    async Task<object> Search(JsonObject args)
    {
        search?.Cancel();var cancellation=new CancellationTokenSource(); search=cancellation;
        var token=cancellation.Token;
        int cursor=args["cursor"]?.GetValue<int>()??0;
        var medium=args["medium"]?.ToString();
        string tags="novelai"+(medium=="3d"?" 3d":medium=="2d"?" -3d -3d_(artwork)":"")+" -loli -shota -young -child";
        var items=new List<object>();bool exhausted=false;
        try {
            while(items.Count<50) {
                token.ThrowIfCancellationRequested();
                string url="https://api.rule34.xxx/index.php?page=dapi&s=post&q=index&json=1&limit=50&pid="+cursor/50+
                    "&tags="+Uri.EscapeDataString(tags)+"&user_id="+Uri.EscapeDataString(credentials["user_id"]!.ToString())+
                    "&api_key="+Uri.EscapeDataString(credentials["api_key"]!.ToString());
                var posts=JsonNode.Parse(await Fetch(url,4_000_000,token))!.AsArray();
                int offset=cursor%50;
                if(offset>=posts.Count){exhausted=true;break;}
                foreach(var post in posts.Skip(offset)) {
                    token.ThrowIfCancellationRequested();cursor++;
                    try {
                        var id=post!["id"]!.ToString();
                        if(id.Length==0 || !id.All(char.IsAsciiDigit))continue;
                        var bytes=await Fetch(post["file_url"]!.ToString(),40_000_000,token);
                        bool allowModified = PostPolicy.AllowModified(post);
                        var meta=await Task.Run(()=>Metadata(bytes, allowModified),token);
                        if(meta==null)continue;
                        string path=Path.Combine(data,"images",id+".png");await File.WriteAllBytesAsync(path,bytes,token);
                        files[id]=path;
                        items.Add(new{id,preview=post["preview_url"]?.ToString()??post["file_url"]!.ToString(),meta,
                            modifiedException=allowModified && Edited(meta)});
                        gallery.CoreWebView2.PostWebMessageAsJson(JsonSerializer.Serialize(new{progress=items.Count}));
                    }
                    catch(OperationCanceledException){throw;}
                    catch { /* Ignore incompatible originals and transient candidate failures. */ }
                    if(items.Count==50)break;
                }
                if(posts.Count<50){exhausted=true;break;}
            }
        } catch(OperationCanceledException) { }
        return new{items,cursor,exhausted};
    }
    string Cached(string id)
    {
        if(files.TryGetValue(id,out var known)&&File.Exists(known))return known;
        if(id.Length==0 || !(id.All(char.IsAsciiDigit)||id.StartsWith("local-",StringComparison.Ordinal)))throw new Exception("Identifiant invalide");
        string path=Path.Combine(data,"images",id+".png");
        if(!File.Exists(path))throw new Exception("Image absente du cache");
        return path;
    }
    async Task<object?> ImportFile()
    {
        using var dialog=new OpenFileDialog{Title="Importer une image",Filter="Images|*.png;*.jpg;*.jpeg;*.webp",CheckFileExists=true};
        if(dialog.ShowDialog(this)!=DialogResult.OK)return "Import annulé";
        var source=dialog.FileName;
        var id="local-"+Guid.NewGuid().ToString("N")[..12];
        Directory.CreateDirectory(Path.Combine(data,"images"));
        var dest=Path.Combine(data,"images",id+".png");
        File.Copy(source,dest,true);
        files[id]=dest;
        await Import(id);
        return "Image envoyée vers l'éditeur NovelAI.";
    }
    async Task<object?> OpenStudio()
    {
        if(studio is {IsDisposed:false}) {studio.Show();studio.Activate();return null;}
        studio=new Form{Text="NAI Bridge — NovelAI",Width=1360,Height=900,MinimumSize=new Size(850,700)};
        novel=new WebView2{Dock=DockStyle.Fill};
        var toolbar=new ToolStrip { Dock=DockStyle.Top, GripStyle=ToolStripGripStyle.Hidden };
        var ai=new ToolStripButton("✦ Assistant Ollama") { Checked=true,CheckOnClick=true };
        toolbar.Items.Add(ai);
        var split=new SplitContainer{Dock=DockStyle.Fill,Orientation=Orientation.Vertical,FixedPanel=FixedPanel.Panel2,Size=new Size(1180,800),SplitterDistance=650,Panel2MinSize=320,Panel1MinSize=320};
        split.Panel1.Controls.Add(novel);split.Panel2.Controls.Add(OllamaAssistant.CreatePanel(novel));
        ai.CheckedChanged+=(_,_)=>split.Panel2Collapsed=!ai.Checked;
        var layout=new TableLayoutPanel { Dock=DockStyle.Fill, ColumnCount=1, RowCount=2, Margin=Padding.Empty, Padding=Padding.Empty };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent,100));
        layout.Controls.Add(toolbar,0,0); layout.Controls.Add(split,0,1); studio.Controls.Add(layout);
        studio.Show();
        await novel.EnsureCoreWebView2Async(environment);
        novel.CoreWebView2.NavigationStarting+=(_,e)=>{
            ready=false;
            if(!Uri.TryCreate(e.Uri,UriKind.Absolute,out var uri) || uri.Scheme!="https" || !(uri.Host=="novelai.net"||uri.Host.EndsWith(".novelai.net")))e.Cancel=true;
        };
        novel.CoreWebView2.NavigationCompleted+=(_,e)=>{ready=e.IsSuccess;};
        studio.FormClosing+=(_,e)=>{if(!IsDisposed){e.Cancel=true;studio.Hide();}};
        novel.Source=new Uri("https://novelai.net/image");return null;
    }
    async Task<object?> Import(string id)
    {
        var bytes=await File.ReadAllBytesAsync(Cached(id));
        await OpenStudio();
        if(!ready)throw new Exception("NovelAI charge encore : attendez l'éditeur puis réessayez.");
        var script=Encoding.UTF8.GetString(Resource("direct-import.js"));
        string url="data:image/png;base64,"+Convert.ToBase64String(bytes);
        await novel!.CoreWebView2.ExecuteScriptAsync(script+"\nwindow.naiBridgeImport("+JsonSerializer.Serialize(url)+",'windows');");
        return null;
    }
    object Download(string id)
    {
        using var dialog=new SaveFileDialog{FileName="NovelAI-"+id+".png",Filter="PNG original|*.png",OverwritePrompt=true};
        if(dialog.ShowDialog(this)!=DialogResult.OK)return "Téléchargement annulé";
        File.Copy(Cached(id),dialog.FileName,true);return dialog.FileName;
    }
}
