using System.Diagnostics;
using System.IO.Compression;
using System.Net.Http.Headers;
using System.Text.Json;

namespace NAIBridge;

internal static class AppUpdater
{
    const string Owner = "Jfdedit3";
    const string Repo = "Nai-bridge";
    static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(5) };

    static string DataDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "NAIBridgeWindows");
    static string TokenPath => Path.Combine(DataDir, "github-token.txt");
    static string CurrentSha
    {
        get
        {
            var info = System.Reflection.Assembly.GetExecutingAssembly().GetCustomAttributes(typeof(System.Reflection.AssemblyInformationalVersionAttribute), false);
            var raw = info.Length > 0 ? ((System.Reflection.AssemblyInformationalVersionAttribute)info[0]).InformationalVersion : "";
            var plus = raw.IndexOf('+');
            return (plus >= 0 ? raw[(plus + 1)..] : raw).Trim();
        }
    }

    public static async Task CheckAndUpdateAsync(Form owner)
    {
        Directory.CreateDirectory(DataDir);
        string token = File.Exists(TokenPath) ? File.ReadAllText(TokenPath).Trim() : "";
        if (string.IsNullOrWhiteSpace(token))
        {
            token = Prompt(owner, "Jeton GitHub (repo privé)", "Colle un jeton avec accès aux releases du repo. Il est enregistré localement.");
            if (string.IsNullOrWhiteSpace(token)) return;
            File.WriteAllText(TokenPath, token);
        }

        using var req = new HttpRequestMessage(HttpMethod.Get, $"https://api.github.com/repos/{Owner}/{Repo}/releases/latest");
        req.Headers.UserAgent.ParseAdd("NAIBridge-Updater");
        req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        req.Headers.Accept.ParseAdd("application/vnd.github+json");
        using var res = await Http.SendAsync(req);
        if (!res.IsSuccessStatusCode)
        {
            if (res.StatusCode == System.Net.HttpStatusCode.Unauthorized)
            {
                try { File.Delete(TokenPath); } catch { }
                MessageBox.Show(owner, "Jeton refusé. Réessaie pour en coller un nouveau.", "Mise à jour", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
            else MessageBox.Show(owner, "Impossible de lire la dernière release : " + (int)res.StatusCode, "Mise à jour", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return;
        }

        using var doc = JsonDocument.Parse(await res.Content.ReadAsStringAsync());
        var root = doc.RootElement;
        string tag = root.GetProperty("tag_name").GetString() ?? "";
        string name = root.GetProperty("name").GetString() ?? tag;
        string? zipUrl = null;
        foreach (var asset in root.GetProperty("assets").EnumerateArray())
        {
            var an = asset.GetProperty("name").GetString() ?? "";
            if (an.EndsWith(".zip", StringComparison.OrdinalIgnoreCase) && an.Contains("Windows", StringComparison.OrdinalIgnoreCase))
            {
                zipUrl = asset.GetProperty("url").GetString();
                break;
            }
        }
        if (string.IsNullOrWhiteSpace(zipUrl))
        {
            MessageBox.Show(owner, "Aucune archive zip dans la dernière release.", "Mise à jour", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }

        string local = string.IsNullOrWhiteSpace(CurrentSha) ? "(inconnue)" : CurrentSha[..Math.Min(7, CurrentSha.Length)];
        string remote = tag.Length > 7 ? tag[..7] : tag;
        if (!string.IsNullOrWhiteSpace(CurrentSha) && (tag.Contains(CurrentSha, StringComparison.OrdinalIgnoreCase)||name.Contains(CurrentSha, StringComparison.OrdinalIgnoreCase)))
        {
            MessageBox.Show(owner, "Déjà à jour (" + local + ").", "Mise à jour", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        if (MessageBox.Show(owner, $"Nouvelle version : {name}\nLocale : {local}\n\nTélécharger et remplacer l'application ?", "Mise à jour", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes)
            return;

        string zip = Path.Combine(Path.GetTempPath(), "nai-bridge-update.zip");
        string extract = Path.Combine(Path.GetTempPath(), "nai-bridge-update");
        if (Directory.Exists(extract)) Directory.Delete(extract, true);
        Directory.CreateDirectory(extract);

        using var progress = new Form { Text = "Mise à jour NAI Bridge", Width = 460, Height = 140, StartPosition = FormStartPosition.CenterParent, FormBorderStyle = FormBorderStyle.FixedDialog, MaximizeBox = false, MinimizeBox = false };
        var status = new Label { Left = 16, Top = 16, Width = 410, Height = 40, Text = "Téléchargement de la mise à jour…" };
        var bar = new ProgressBar { Left = 16, Top = 60, Width = 410, Height = 22, Style = ProgressBarStyle.Marquee };
        progress.Controls.Add(status); progress.Controls.Add(bar);
        progress.Show(owner);

        using var probe = new HttpRequestMessage(HttpMethod.Get, zipUrl);
        probe.Headers.UserAgent.ParseAdd("NAIBridge-Updater");
        probe.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        probe.Headers.Accept.ParseAdd("application/octet-stream");
        using var probeRes = await Http.SendAsync(probe, HttpCompletionOption.ResponseHeadersRead);
        probeRes.EnsureSuccessStatusCode();
        long total = probeRes.Content.Headers.ContentLength ?? 0;
        string finalUrl = probeRes.RequestMessage?.RequestUri?.ToString() ?? zipUrl;
        probeRes.Dispose();

        const int connections = 64;
        await using (var fs = new FileStream(zip, FileMode.Create, FileAccess.Write, FileShare.Read, 65536, true))
        {
            if (total <= 0)
            {
                using var single = new HttpRequestMessage(HttpMethod.Get, finalUrl);
                single.Headers.UserAgent.ParseAdd("NAIBridge-Updater");
                using var singleRes = await Http.SendAsync(single, HttpCompletionOption.ResponseHeadersRead);
                singleRes.EnsureSuccessStatusCode();
                await singleRes.Content.CopyToAsync(fs);
            }
            else
            {
                fs.SetLength(total);
                bar.Style = ProgressBarStyle.Continuous;
                long done = 0;
                long chunk = (total + connections - 1) / connections;
                var tasks = new List<Task>();
                for (int i = 0; i < connections; i++)
                {
                    long startByte = i * chunk;
                    if (startByte >= total) break;
                    long endByte = Math.Min(total - 1, startByte + chunk - 1);
                    int index = i;
                    tasks.Add(Task.Run(async () =>
                    {
                        using var part = new HttpRequestMessage(HttpMethod.Get, finalUrl);
                        part.Headers.UserAgent.ParseAdd("NAIBridge-Updater");
                        part.Headers.Range = new RangeHeaderValue(startByte, endByte);
                        using var partRes = await Http.SendAsync(part, HttpCompletionOption.ResponseHeadersRead);
                        if (partRes.StatusCode != System.Net.HttpStatusCode.PartialContent)
                            throw new InvalidOperationException("Le serveur ne supporte pas le téléchargement en 64 connexions.");
                        partRes.EnsureSuccessStatusCode();
                        await using var input = await partRes.Content.ReadAsStreamAsync();
                        var buffer = new byte[65536];
                        long offset = startByte;
                        int n;
                        while ((n = await input.ReadAsync(buffer)) > 0)
                        {
                            lock (fs)
                            {
                                fs.Position = offset;
                                fs.Write(buffer, 0, n);
                            }
                            offset += n;
                            long now = Interlocked.Add(ref done, n);
                            if (now % (256 * 1024) < 65536)
                            {
                                int pct = (int)Math.Min(100, now * 100 / total);
                                progress.BeginInvoke(() => { bar.Value = pct; status.Text = $"Téléchargement {connections} connexions… {now / 1_000_000.0:F1} / {total / 1_000_000.0:F1} Mo"; });
                            }
                        }
                    }));
                }
                await Task.WhenAll(tasks);
            }
        }
        status.Text = "Extraction des fichiers…";
        progress.Refresh();
        ZipFile.ExtractToDirectory(zip, extract, true);
        status.Text = "Prêt. L'application va se fermer et les fichiers seront remplacés.";
        progress.Refresh();

        string? processPath=Environment.ProcessPath;
        string target=string.IsNullOrWhiteSpace(processPath)
            ? AppContext.BaseDirectory.TrimEnd('\\','/')
            : Path.GetDirectoryName(processPath)!.TrimEnd('\\','/');
        string script=Path.Combine(Path.GetTempPath(),"nai-bridge-apply.ps1");
        string exe=Path.Combine(target,"NAI-Bridge.exe");
        status.Text="Installation détectée :\n"+target+"\nRemplacement des fichiers…";
        progress.Refresh();
        string body=@"
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
$src = '__SRC__'
$dst = '__DST__'
$log = Join-Path $env:LOCALAPPDATA 'NAIBridgeWindows\update.log'
$form = New-Object System.Windows.Forms.Form
$form.Text = 'Installation NAI Bridge'
$form.Width = 520; $form.Height = 160
$form.StartPosition = 'CenterScreen'
$label = New-Object System.Windows.Forms.Label
$label.Left = 16; $label.Top = 16; $label.Width = 470; $label.Height = 70
$label.Text = ('Fermeture de l''application...' + [Environment]::NewLine + $dst)
$form.Controls.Add($label)
$form.Show()
$form.Refresh()
$pidWait = __PID__
$deadline = (Get-Date).AddSeconds(20)
while (Get-Process -Id $pidWait -ErrorAction SilentlyContinue) {
  if ((Get-Date) -gt $deadline) { Stop-Process -Id $pidWait -Force -ErrorAction SilentlyContinue; break }
  Start-Sleep -Milliseconds 300
}
Start-Sleep -Seconds 1
$label.Text = ('Application fermee. Remplacement des fichiers...' + [Environment]::NewLine + $dst)
$form.Refresh()
if (-not (Test-Path $dst)) { New-Item -ItemType Directory -Path $dst | Out-Null }
Copy-Item -Path (Join-Path $src '*') -Destination $dst -Recurse -Force
$label.Text = ('Fichiers remplaces dans :' + [Environment]::NewLine + $dst + [Environment]::NewLine + 'Relance...')
$form.Refresh()
Add-Content -LiteralPath $log -Value ((Get-Date).ToString('s') + ' fichiers remplaces dans ' + $dst)
Start-Sleep -Seconds 1
Start-Process -FilePath '__EXE__'
$form.Close()
";
        body=body.Replace("__SRC__", extract.Replace("'","''"))
            .Replace("__DST__", target.Replace("'","''"))
            .Replace("__EXE__", exe.Replace("'","''"))
            .Replace("__PID__", Environment.ProcessId.ToString());
        File.WriteAllText(script, body);
        Process.Start(new ProcessStartInfo
        {
            FileName="powershell.exe",
            Arguments="-NoProfile -ExecutionPolicy Bypass -File \""+script+"\"",
            UseShellExecute=false,
            CreateNoWindow=false
        });
        Environment.Exit(0);
    }

    static string Prompt(Form owner, string title, string text)
    {
        using var form = new Form { Text = title, Width = 480, Height = 180, StartPosition = FormStartPosition.CenterParent, FormBorderStyle = FormBorderStyle.FixedDialog, MaximizeBox = false, MinimizeBox = false };
        var label = new Label { Left = 12, Top = 12, Width = 440, Height = 36, Text = text };
        var box = new TextBox { Left = 12, Top = 52, Width = 440, UseSystemPasswordChar = true };
        var ok = new Button { Text = "OK", Left = 280, Top = 90, Width = 80, DialogResult = DialogResult.OK };
        var cancel = new Button { Text = "Annuler", Left = 370, Top = 90, Width = 80, DialogResult = DialogResult.Cancel };
        form.Controls.AddRange(new Control[] { label, box, ok, cancel });
        form.AcceptButton = ok; form.CancelButton = cancel;
        return form.ShowDialog(owner) == DialogResult.OK ? box.Text.Trim() : "";
    }
}
