using System.Text.Json;

namespace NAIBridge.Linux;

internal static class AgeConfirmation
{
    private sealed record State(int Version, bool ConfirmedAdult, DateTimeOffset ConfirmedUtc);
    static readonly JsonSerializerOptions Json = new();

    internal static bool IsAdult(DateTime birth, DateTime today) =>
        birth.Date <= today.Date.AddYears(-18) && birth.Date >= today.Date.AddYears(-130);

    internal static bool HasCurrentConfirmation()
    {
        try
        {
            if (!File.Exists(AppPaths.AgePath)) return false;
            var state = JsonSerializer.Deserialize<State>(File.ReadAllText(AppPaths.AgePath), Json);
            if (state is null || state.Version != 1 || !state.ConfirmedAdult) return false;
            var now = DateTimeOffset.UtcNow;
            return state.ConfirmedUtc <= now && now - state.ConfirmedUtc <= TimeSpan.FromDays(30);
        }
        catch { return false; }
    }

    internal static void Reset()
    {
        if (File.Exists(AppPaths.AgePath)) File.Delete(AppPaths.AgePath);
    }

    internal static bool Confirm(DateTime birth, bool attest)
    {
        if (!attest || !IsAdult(birth, DateTime.Today)) return false;
        AppPaths.EnsureLayout();
        File.WriteAllText(AppPaths.AgePath, JsonSerializer.Serialize(new State(1, true, DateTimeOffset.UtcNow), Json));
        AppPaths.ProtectFile(AppPaths.AgePath);
        return true;
    }
}
