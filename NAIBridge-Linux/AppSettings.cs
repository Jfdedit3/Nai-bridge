using System.Text.Json;

namespace NAIBridge.Linux;

internal sealed class AppSettings
{
    public string OllamaUrl { get; set; } = "http://127.0.0.1:11434";
    public string OllamaWebSearchKey { get; set; } = "";
    public string? PreferredModel { get; set; }

    static readonly JsonSerializerOptions Json = new() { WriteIndented = true, PropertyNamingPolicy = JsonNamingPolicy.CamelCase };

    internal static AppSettings Load()
    {
        try
        {
            if (File.Exists(AppPaths.SettingsPath))
                return JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(AppPaths.SettingsPath), Json) ?? new AppSettings();
        }
        catch { }
        return new AppSettings();
    }

    internal void Save()
    {
        AppPaths.EnsureLayout();
        File.WriteAllText(AppPaths.SettingsPath, JsonSerializer.Serialize(this, Json));
        AppPaths.ProtectFile(AppPaths.SettingsPath);
    }

    internal Uri OllamaBaseUri
    {
        get
        {
            var raw = string.IsNullOrWhiteSpace(OllamaUrl) ? "http://127.0.0.1:11434" : OllamaUrl.Trim();
            if (!raw.EndsWith('/')) raw += "/";
            if (!Uri.TryCreate(raw, UriKind.Absolute, out var uri) || (uri.Scheme != "http" && uri.Scheme != "https"))
                throw new InvalidOperationException("Adresse Ollama invalide.");
            return uri;
        }
    }
}

internal sealed class Rule34Credentials
{
    public string UserId { get; set; } = "";
    public string ApiKey { get; set; } = "";
    static readonly JsonSerializerOptions Json = new() { PropertyNamingPolicy = JsonNamingPolicy.CamelCase };

    internal static Rule34Credentials Load()
    {
        try
        {
            if (File.Exists(AppPaths.CredentialsPath))
                return JsonSerializer.Deserialize<Rule34Credentials>(File.ReadAllText(AppPaths.CredentialsPath), Json) ?? new Rule34Credentials();
        }
        catch { }
        return new Rule34Credentials();
    }

    internal void Save()
    {
        AppPaths.EnsureLayout();
        File.WriteAllText(AppPaths.CredentialsPath, JsonSerializer.Serialize(this, Json));
        AppPaths.ProtectFile(AppPaths.CredentialsPath);
    }

    internal bool IsConfigured =>
        !string.IsNullOrWhiteSpace(UserId) && UserId.All(char.IsAsciiDigit) && !string.IsNullOrWhiteSpace(ApiKey);
}
