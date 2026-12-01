using System.Text.Json;
using NAIBridge.Linux;

// Runs tests/clothing-cases.json (shared with NAIBridge-Android ClothingTest) against ClothingLogic. Exit code 1 on any failure.
string? path = new[] { "../tests/clothing-cases.json", "tests/clothing-cases.json", "../../tests/clothing-cases.json" }
    .Select(Path.GetFullPath).FirstOrDefault(File.Exists);
if (args.Length > 0) path = args[0];
if (path == null || !File.Exists(path)) { Console.Error.WriteLine("clothing-cases.json not found"); return 2; }

using var doc = JsonDocument.Parse(File.ReadAllText(path));
var root = doc.RootElement;
var errors = new List<string>();

static List<string> List(JsonElement o, string k) =>
    o.TryGetProperty(k, out var a) ? a.EnumerateArray().Select(x => x.GetString() ?? "").ToList() : new List<string>();

static bool Has(string output, string tag)
{
    string t = tag.Trim().ToLowerInvariant();
    return ClothingLogic.Units(output).Any(u => u.Trim().ToLowerInvariant() == t)
        || ClothingLogic.LeafTags(output).Any(l => ClothingLogic.Core(l).Trim().ToLowerInvariant() == t);
}

int count = 0;
foreach (var c in root.GetProperty("cases").EnumerateArray())
{
    count++;
    string name = c.GetProperty("name").GetString()!, req = c.GetProperty("request").GetString()!, orig = c.GetProperty("original").GetString()!;
    void Err(string m) => errors.Add($"[{name}] {m}");
    var plan = ClothingLogic.GetPlan(req);
    if (c.TryGetProperty("mode", out var mode) && !string.Equals(plan.Mode.ToString(), mode.GetString(), StringComparison.OrdinalIgnoreCase))
        Err($"mode {plan.Mode} != {mode.GetString()}");
    if (c.TryGetProperty("requested", out _) && !plan.Add.SequenceEqual(List(c, "requested"))) Err($"requested [{string.Join(", ", plan.Add)}]");
    bool unchanged = c.TryGetProperty("unchanged", out var u) && u.GetBoolean();
    bool noDet = c.TryGetProperty("noDeterministic", out var nd) && nd.GetBoolean();
    if (unchanged || noDet)
    {
        var o = ClothingLogic.Change(orig, req);
        if (o != null) Err($"expected no deterministic change, got: {o}");
    }
    if (c.TryGetProperty("contains", out _))
    {
        var o = ClothingLogic.Change(orig, req, List(c, "modelAdds"));
        if (o == null) Err("no result");
        else
        {
            foreach (var t in List(c, "contains").Where(t => !Has(o, t))) Err($"missing '{t}' in: {o}");
            foreach (var t in List(c, "absent").Where(t => Has(o, t))) Err($"unexpected '{t}' in: {o}");
        }
    }
    if (c.TryGetProperty("proposal", out var propEl))
    {
        string prop = propEl.GetString()!;
        string o = ClothingLogic.Enforce(orig, prop, req);
        if (c.TryGetProperty("enforceUnchanged", out var eu) && eu.GetBoolean()) { if (o != prop) Err($"enforce changed proposal: {o}"); }
        else
        {
            foreach (var t in List(c, "enforceContains").Where(t => !Has(o, t))) Err($"enforce missing '{t}' in: {o}");
            foreach (var t in List(c, "enforceAbsent").Where(t => Has(o, t))) Err($"enforce kept '{t}' in: {o}");
        }
    }
}
foreach (var t in List(root, "clothing").Where(t => !ClothingLogic.IsClothing(t))) errors.Add($"[vocabulary] '{t}' should be clothing");
foreach (var t in List(root, "notClothing").Where(ClothingLogic.IsClothing)) errors.Add($"[vocabulary] '{t}' should not be clothing");
// No Danbooru/default fill: a generic change with nothing named does nothing deterministic.
if (ClothingLogic.Change("1girl, nurse outfit, smile", "change de vêtement") != null) errors.Add("[no default fill] change de vêtement produced tags");
if (ClothingLogic.Change("1girl, nurse outfit", "Que penses-tu de sa tenue ?", new[] { "bikini" }) != null) errors.Add("[question] produced an edit");

foreach (var e in errors) Console.WriteLine("FAIL " + e);
Console.WriteLine($"{count} cases, {errors.Count} failure(s)");
return errors.Count == 0 ? 0 : 1;
