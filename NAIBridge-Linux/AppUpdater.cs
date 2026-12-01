using System.Diagnostics;
using System.Net.Http.Headers;
using System.Runtime.InteropServices;
using System.Text.Json;
using Photino.NET;

namespace NAIBridge.Linux;

internal static class AppUpdater
{
    const string Owner = "Jfdedit3";
    const string Repo = "Nai-bridge";
    static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(5) };

    static string DebArch => RuntimeInformation.ProcessArchitecture == Architecture.Arm64 ? "arm64" : "amd64";

    static Version Current()
    {
        var v = System.Reflection.Assembly.GetExecutingAssembly().GetName().Version;
        return v ?? new Version(1, 0, 0);
    }

    public static async Task<string> CheckAndUpdateAsync(PhotinoWindow owner)
    {
        using var req = new HttpRequestMessage(HttpMethod.Get, $"https://api.github.com/repos/{Owner}/{Repo}/releases?per_page=40");
        req.Headers.UserAgent.ParseAdd("NAIBridge-Linux-Updater");
        req.Headers.Accept.ParseAdd("application/vnd.github+json");
        using var res = await Http.SendAsync(req);
        if (!res.IsSuccessStatusCode)
            throw new InvalidOperationException("Impossible de lire les versions Linux : " + (int)res.StatusCode);

        using var doc = JsonDocument.Parse(await res.Content.ReadAsStringAsync());
        int bestRun = -1;
        string? tag = null, name = null, debUrl = null, assetName = null;
        foreach (var release in doc.RootElement.EnumerateArray())
        {
            var t = release.GetProperty("tag_name").GetString() ?? "";
            if (!t.StartsWith("linux-build-", StringComparison.OrdinalIgnoreCase)) continue;
            if (!int.TryParse(t["linux-build-".Length..], out int run) || run < bestRun) continue;
            string? url = null, an = null;
            foreach (var asset in release.GetProperty("assets").EnumerateArray())
            {
                var n = asset.GetProperty("name").GetString() ?? "";
                if (n.EndsWith($"_{DebArch}.deb", StringComparison.OrdinalIgnoreCase))
                {
                    url = asset.GetProperty("browser_download_url").GetString();
                    an = n;
                    break;
                }
            }
            if (url is null) continue;
            bestRun = run;
            tag = t;
            name = release.GetProperty("name").GetString() ?? t;
            debUrl = url;
            assetName = an;
        }
        if (debUrl is null || tag is null)
            return "Aucune version Linux (.deb " + DebArch + ") n'a été trouvée.";

        var current = Current();
        var remote = new Version(1, 0, Math.Max(0, bestRun));
        if (current >= remote)
            return $"Déjà à jour ({current}, {tag}).";

        var confirm = owner.ShowMessage(
            "Mise à jour",
            $"Nouvelle version : {name}\nLocale : {current}\nPaquet : {assetName}\n\nTélécharger et installer le .deb maintenant ?",
            PhotinoDialogButtons.YesNo,
            PhotinoDialogIcon.Question);
        if (confirm != PhotinoDialogResult.Yes)
            return "Mise à jour annulée.";

        string dest = Path.Combine(Path.GetTempPath(), assetName ?? $"nai-bridge_{remote}_{DebArch}.deb");
        using (var download = await Http.GetAsync(debUrl, HttpCompletionOption.ResponseHeadersRead))
        {
            download.EnsureSuccessStatusCode();
            await using var fs = File.Create(dest);
            await download.Content.CopyToAsync(fs);
        }

        var start = new ProcessStartInfo
        {
            FileName = "apt-get",
            ArgumentList = { "install", "-y", dest },
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };
        using var proc = Process.Start(start) ?? throw new InvalidOperationException("Impossible de lancer apt-get.");
        string stdout = await proc.StandardOutput.ReadToEndAsync();
        string stderr = await proc.StandardError.ReadToEndAsync();
        await proc.WaitForExitAsync();
        if (proc.ExitCode != 0)
            throw new InvalidOperationException("Installation du paquet refusée (code " + proc.ExitCode + "). Installez manuellement : apt-get install -y " + dest + "\n" + (stderr.Length > 0 ? stderr : stdout));

        var exe = Environment.ProcessPath;
        if (!string.IsNullOrWhiteSpace(exe))
        {
            try
            {
                Process.Start(new ProcessStartInfo
                {
                    FileName = "sh",
                    Arguments = $"-c \"sleep 1; exec '{exe.Replace("'", "'\\''")}'\"",
                    UseShellExecute = false
                });
            }
            catch { }
        }
        Environment.Exit(0);
        return "Mise à jour installée.";
    }
}
