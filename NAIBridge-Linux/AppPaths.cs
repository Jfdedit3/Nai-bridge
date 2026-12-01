using System.Reflection;
using System.Runtime.InteropServices;

namespace NAIBridge.Linux;

internal static class AppPaths
{
    internal static string ConfigDir
    {
        get
        {
            var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
            return Path.Combine(home, ".config", "nai-bridge");
        }
    }
    internal static string CacheDir
    {
        get
        {
            var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
            return Path.Combine(home, ".cache", "nai-bridge");
        }
    }
    internal static string ImagesDir => Path.Combine(CacheDir, "images");
    internal static string UiDir => Path.Combine(CacheDir, "ui");
    internal static string SettingsPath => Path.Combine(ConfigDir, "settings.json");
    internal static string CredentialsPath => Path.Combine(ConfigDir, "credentials.json");
    internal static string AgePath => Path.Combine(ConfigDir, "age-confirmation.json");

    internal static void EnsureLayout()
    {
        Directory.CreateDirectory(ConfigDir);
        Directory.CreateDirectory(CacheDir);
        Directory.CreateDirectory(ImagesDir);
        Directory.CreateDirectory(UiDir);
    }

    internal static void ProtectFile(string path)
    {
        if (!OperatingSystem.IsLinux() && !OperatingSystem.IsMacOS()) return;
        try { File.SetUnixFileMode(path, UnixFileMode.UserRead | UnixFileMode.UserWrite); }
        catch { /* best effort */ }
    }

    internal static byte[] Resource(string suffix)
    {
        var asm = Assembly.GetExecutingAssembly();
        var name = asm.GetManifestResourceNames().Single(n => n.EndsWith("." + suffix, StringComparison.Ordinal));
        using var input = asm.GetManifestResourceStream(name)!;
        using var output = new MemoryStream();
        input.CopyTo(output);
        return output.ToArray();
    }

    internal static void ExtractUi()
    {
        EnsureLayout();
        foreach (var name in new[] { "index.html", "app.js", "style.css", "direct-import.js", "assistant.js" })
            File.WriteAllBytes(Path.Combine(UiDir, name), Resource(name));
    }

    internal static string CurrentVersion
    {
        get
        {
            var asm = Assembly.GetExecutingAssembly();
            return asm.GetName().Version?.ToString(3) ?? "1.0.0";
        }
    }
}
