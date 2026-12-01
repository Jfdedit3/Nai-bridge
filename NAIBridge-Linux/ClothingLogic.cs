using System.Text;
using System.Text.RegularExpressions;

namespace NAIBridge.Linux;

/// <summary>
/// Clothing-change logic (same as NAIBridge-Android Clothing.kt: keep both in sync).
/// "mets-lui une robe rouge" REPLACES the outfit: every existing clothing tag, including
/// weighted forms ({nurse outfit}, [..], 1.2::nurse outfit::), is removed before the new tags are added.
/// </summary>
internal static class ClothingLogic
{
    const RegexOptions CI = RegexOptions.IgnoreCase | RegexOptions.CultureInvariant;

    const string EnItems =
        "outfit|uniform|costume|cosplay|attire|clothes|clothing|garment|dress|gown|sundress|skirt|miniskirt|shirt|t-shirt|tshirt|blouse|" +
        "crop top|tube top|tank top|halter top|camisole|sweater|cardigan|hoodie|jacket|coat|blazer|vest|suit|tuxedo|tracksuit|jersey|" +
        "pants|trousers|jeans|shorts|hotpants|leggings|bikini|swimsuit|one-piece swimsuit|school swimsuit|lingerie|bra|panties|underwear|" +
        "thong|g-string|babydoll|negligee|nightgown|nightie|pajamas|pyjamas|corset|bustier|garter|garters|garter belt|garter straps|stockings|" +
        "thighhighs|thigh highs|pantyhose|kneehighs|socks|legwear|leotard|bodysuit|bodystocking|catsuit|fishnets|kimono|yukata|hakama|" +
        "qipao|cheongsam|china dress|hanbok|sari|sarong|apron|maid|maid headdress|nurse|nurse cap|serafuku|sailor collar|buruma|armor|armour|bikini armor|" +
        "cape|cloak|robe|habit|shoes|boots|thigh boots|high heels|heels|sneakers|sandals|loafers|slippers|hat|cap|beret|witch hat|" +
        "gloves|elbow gloves|scarf|necktie|bowtie|bow tie|choker|wedding dress|evening gown|latex|nude|naked|topless|bottomless|fully clothed";

    static readonly Regex EnRx = new(@"\b(?:" + EnItems + @")(?:e?s)?\b|\p{L}+wear\b", CI);

    static readonly (string Fr, string En)[] FrItems =
    {
        ("robe de mariée|robe de mariee", "wedding dress"), ("robe de soirée|robe de soiree", "evening gown"),
        ("maillot de bain une pièce|maillot une pièce", "one-piece swimsuit"), ("maillot de bain|maillot", "swimsuit"),
        ("uniforme scolaire|uniforme d'écolière|uniforme d'ecoliere", "school uniform"), ("tenue de sport|survêtement|survetement", "sportswear"),
        ("tenue d'infirmière|tenue d'infirmiere|infirmière|infirmiere", "nurse"), ("tenue de soubrette|soubrette|tenue de servante|servante", "maid"),
        ("soutien-gorge|soutien gorge", "bra"), ("bas résille|bas resille", "fishnet thighhighs"), ("minijupe|mini-jupe|mini jupe", "miniskirt"),
        ("robe", "dress"), ("jupe", "skirt"), ("chemisier", "blouse"), ("chemise", "shirt"), ("t-shirt|tee-shirt", "t-shirt"),
        ("débardeur|debardeur", "tank top"), ("pull|pull-over", "sweater"), ("sweat à capuche|sweat a capuche|sweat", "hoodie"),
        ("veste", "jacket"), ("manteau", "coat"), ("pantalon", "pants"), ("jean", "jeans"), ("short", "shorts"), ("legging", "leggings"),
        ("bikini", "bikini"), ("lingerie", "lingerie"), ("culotte", "panties"), ("string", "thong"), ("collants|collant", "pantyhose"),
        ("chaussettes", "socks"), ("chaussures", "shoes"), ("bottes|cuissardes", "boots"), ("talons hauts|talons", "high heels"),
        ("gants", "gloves"), ("chapeau", "hat"), ("casquette", "baseball cap"), ("kimono", "kimono"), ("yukata", "yukata"),
        ("uniforme", "uniform"), ("armure", "armor"), ("combinaison", "bodysuit"), ("justaucorps", "leotard"), ("pyjama", "pajamas"),
        ("nuisette", "nightgown"), ("tablier", "apron"), ("corset", "corset"), ("cape", "cape"), ("tailleur", "suit"),
        ("écharpe|echarpe", "scarf"), ("cravate", "necktie"), ("nue|nu|toute nue|déshabillée|deshabillee", "nude"),
    };

    static readonly (string Fr, string En)[] Colors =
    {
        ("rouges?", "red"), ("bleue?s?", "blue"), ("noire?s?", "black"), ("blanche?s?|blancs?", "white"), ("verte?s?", "green"),
        ("jaunes?", "yellow"), ("roses?", "pink"), ("violette?s?", "purple"), ("oranges?", "orange"), ("grise?s?", "grey"),
        ("marrons?|brune?s?", "brown"), ("dorée?s?|doree?s?", "gold"), ("argentée?s?|argentee?s?", "silver"), ("beiges?", "beige"),
        ("red", "red"), ("blue", "blue"), ("black", "black"), ("white", "white"), ("green", "green"), ("yellow", "yellow"),
        ("pink", "pink"), ("purple", "purple"), ("grey|gray", "grey"), ("brown", "brown"), ("gold", "gold"), ("silver", "silver"),
    };
    static readonly string ColorAlt = string.Join("|", Colors.Select(c => c.Fr));

    static readonly Regex ChangeVerb = new(
        @"chang|remplac|modifi|\bmets?\b|\bmet-|\bmets-|mettre|habill|déguis|deguis|\bporte|enfile|\btenue\b|\bautre\b|" +
        @"\bwear|put (?:her|him|them) in|put on|dress (?:her|him|them)|switch|swap|replace|change|give (?:her|him|them)|en tenue de", CI);
    static readonly Regex ClothingTopic = new(@"vêtement|vetement|habit|fringue|tenue|outfit|clothes|clothing|costume|\blook\b", CI);
    static readonly Regex Undress = new(@"déshabill|deshabill|\btoute nue\b|\bnue\b|\bnaked\b|\bnude\b", CI);
    static readonly Regex RemoveOnly = new(@"^\s*(?:enlève|enleve|retire|supprime|vire|remove|delete)\b", CI);
    static readonly Regex ReplaceSplit = new(@"(?:remplac\p{L}*|chang\p{L}*|replace\p{L}*|swap|switch|transform\p{L}*)\b.*?(?<!\p{L})(?:par|pour|into|with|for|contre|to|en)(?!\p{L})(.+)$", CI);
    static readonly Regex WeightPrefix = new(@"^\s*-?\d*\.?\d+::");
    static readonly HashSet<string> Fillers = new(StringComparer.OrdinalIgnoreCase)
        { "her", "his", "a", "an", "the", "in", "into", "une", "un", "la", "le", "des", "de", "en", "wear", "wearing", "put", "on", "give" };
    static readonly HashSet<string> Generic = new(StringComparer.OrdinalIgnoreCase)
        { "clothes", "clothing", "outfit", "costume", "attire", "habit" };

    internal static string Core(string tag)
    {
        var t = WeightPrefix.Replace(tag.Trim(), "");
        if (t.EndsWith("::")) t = t[..^2];
        t = t.Trim('{', '}', '[', ']', '(', ')', ' ', '"');
        t = Regex.Replace(t, @":\s*-?\d*\.?\d+$", "");
        return t.Trim();
    }

    internal static bool IsClothing(string tag)
    {
        var c = Core(tag);
        return c.Length > 0 && EnRx.IsMatch(c);
    }

    static List<(int Start, int End, string En)> FrenchItems(string request)
    {
        var outList = new List<(int, int, string)>();
        var taken = new bool[request.Length + 1];
        foreach (var (fr, en) in FrItems)
            foreach (Match m in Regex.Matches(request, @"(?<!\p{L})(?:" + fr + @")(?!\p{L})", CI))
            {
                bool clash = false;
                for (int i = m.Index; i < m.Index + m.Length; i++) if (taken[i]) { clash = true; break; }
                if (clash) continue;
                for (int i = m.Index; i < m.Index + m.Length; i++) taken[i] = true;
                outList.Add((m.Index, m.Index + m.Length - 1, en));
            }
        return outList.OrderBy(x => x.Item1).ToList();
    }

    static string? ColorEn(string word) => Colors.FirstOrDefault(c => Regex.IsMatch(word, "^(?:" + c.Fr + ")$", CI)).En;

    static string? ColorNear(string request, int start, int end)
    {
        var after = request[Math.Min(request.Length, end + 1)..];
        var a = Regex.Match(after, @"^\s+(?:(?:très|tres|assez|bien|d'un|d’un)\s+)?(" + ColorAlt + @")(?!\p{L})", CI);
        if (a.Success) return ColorEn(a.Groups[1].Value);
        var b = Regex.Match(request[..start], @"(?<!\p{L})(" + ColorAlt + @")\s+$", CI);
        return b.Success ? ColorEn(b.Groups[1].Value) : null;
    }

    internal static List<string> RequestedTags(string request)
    {
        var m = ReplaceSplit.Match(request);
        if (m.Success)
        {
            var after = RawRequestedTags(m.Groups[1].Value);
            if (after.Count > 0) return after;
        }
        return RawRequestedTags(request);
    }

    static List<string> RawRequestedTags(string request)
    {
        var tags = new List<string>();
        void Add(string t) { if (!tags.Contains(t, StringComparer.OrdinalIgnoreCase)) tags.Add(t); }
        var french = FrenchItems(request);
        foreach (var (s, e, en) in french)
        {
            var color = en == "nude" ? null : ColorNear(request, s, e);
            Add(color != null ? color + " " + en : en);
        }
        var enPhrase = new Regex(@"(?<!\p{L})(?:(" + ColorAlt + @")\s+)?((?:[\p{L}-]+\s+)?(?:" + EnItems + @"))(?:e?s)?(?!\p{L})", CI);
        foreach (Match m in enPhrase.Matches(request))
        {
            int ms = m.Index, me = m.Index + m.Length - 1;
            if (french.Any(f => f.Start <= me && ms <= f.End)) continue;
            var item = m.Groups[2].Value.Trim().ToLowerInvariant();
            if (item.Contains(' ') && Fillers.Contains(item[..item.IndexOf(' ')])) item = item[(item.IndexOf(' ') + 1)..];
            if (Generic.Contains(item) || !EnRx.IsMatch(item)) continue;
            var color = m.Groups[1].Success && m.Groups[1].Value.Length > 0 ? ColorEn(m.Groups[1].Value) : null;
            var tag = color != null ? color + " " + item : item;
            if (!tags.Any(t => t.Equals(tag, StringComparison.OrdinalIgnoreCase) || t.EndsWith(" " + item, StringComparison.OrdinalIgnoreCase))) tags.Add(tag);
        }
        return tags;
    }

    internal static bool IsChange(string request)
    {
        if (string.IsNullOrWhiteSpace(request)) return false;
        if (RemoveOnly.IsMatch(request) && RequestedTags(request).All(t => t == "nude") && !Undress.IsMatch(request)) return false;
        if (Undress.IsMatch(request)) return true;
        bool mentions = ClothingTopic.IsMatch(request) || FrenchItems(request).Count > 0 || EnRx.IsMatch(request);
        return mentions && ChangeVerb.IsMatch(request);
    }

    static readonly Regex GroupOpen = new(@"^\s*-?\d*\.?\d+::");

    internal static List<string> Units(string prompt)
    {
        var outList = new List<string>();
        var sb = new StringBuilder();
        int depth = 0; bool inWeight = false;
        for (int i = 0; i < prompt.Length; i++)
        {
            char c = prompt[i];
            if (c == ':' && i + 1 < prompt.Length && prompt[i + 1] == ':')
            {
                if (inWeight) inWeight = false;
                else if (GroupOpen.IsMatch(sb + "::")) inWeight = true;
                sb.Append("::"); i++; continue;
            }
            if (c is '{' or '[' or '(') depth++;
            else if (c is '}' or ']' or ')' && depth > 0) depth--;
            if (c == ',' && depth == 0 && !inWeight) { outList.Add(sb.ToString()); sb.Clear(); }
            else sb.Append(c);
        }
        outList.Add(sb.ToString());
        return outList.Select(x => x.Trim()).Where(x => x.Length > 0).ToList();
    }

    static string? StripUnit(string unit)
    {
        var w = Regex.Match(unit, @"^(\s*-?\d*\.?\d+::)([\s\S]*?)(::)?\s*$");
        if (w.Success && w.Groups[2].Value.Contains(','))
        {
            var inner = Units(w.Groups[2].Value).Select(StripUnit).Where(x => x != null).ToList();
            return inner.Count == 0 ? null : w.Groups[1].Value + string.Join(", ", inner) + "::";
        }
        var b = Regex.Match(unit.Trim(), @"^([{\[(]+)([\s\S]*?)([}\])]+)$");
        if (b.Success && b.Groups[2].Value.Contains(','))
        {
            var inner = Units(b.Groups[2].Value).Select(StripUnit).Where(x => x != null).ToList();
            return inner.Count == 0 ? null : b.Groups[1].Value + string.Join(", ", inner) + b.Groups[3].Value;
        }
        return IsClothing(unit) ? null : unit;
    }

    internal static List<string> RemoveClothing(string prompt) => Units(prompt).Select(StripUnit).Where(x => x != null).Select(x => x!).ToList();

    internal static List<string> LeafTags(string prompt) => Units(prompt).SelectMany(u =>
    {
        var w = Regex.Match(u, @"^\s*-?\d*\.?\d+::([\s\S]*?)(?:::)?\s*$");
        var b = Regex.Match(u.Trim(), @"^[{\[(]+([\s\S]*?)[}\])]+$");
        var inner = w.Success ? w.Groups[1].Value : b.Success ? b.Groups[1].Value : null;
        return inner != null && inner.Contains(',') ? LeafTags(inner) : new List<string> { u };
    }).ToList();

    static string Join(List<string> kept, IEnumerable<string> add)
    {
        var seen = new HashSet<string>(kept.Select(k => Core(k).ToLowerInvariant()));
        var result = new List<string>(kept);
        foreach (var t in add) if (!string.IsNullOrWhiteSpace(t) && seen.Add(Core(t).ToLowerInvariant())) result.Add(t.Trim());
        return string.Join(", ", result);
    }

    internal static string? Change(string original, string request, IEnumerable<string>? candidates = null)
    {
        if (!IsChange(request)) return null;
        var add = RequestedTags(request);
        var oldCores = LeafTags(original).Where(IsClothing).Select(t => Core(t).ToLowerInvariant()).ToHashSet();
        if (add.Count == 0)
            add = (candidates ?? Array.Empty<string>()).Where(t => IsClothing(t) && t.Length <= 40 && !oldCores.Contains(Core(t).ToLowerInvariant()))
                .DistinctBy(t => Core(t).ToLowerInvariant()).Take(3).ToList();
        if (add.Count == 0) return null;
        var result = Join(RemoveClothing(original), add);
        return string.IsNullOrWhiteSpace(result) ? null : result;
    }

    internal static string Enforce(string original, string proposed, string request)
    {
        if (!IsChange(request) || string.IsNullOrWhiteSpace(proposed)) return proposed;
        var oldCores = LeafTags(original).Where(IsClothing).Select(t => Core(t).ToLowerInvariant()).ToHashSet();
        var newClothing = LeafTags(proposed).Where(t => IsClothing(t) && !oldCores.Contains(Core(t).ToLowerInvariant()));
        var add = RequestedTags(request).Concat(newClothing).DistinctBy(t => Core(t).ToLowerInvariant()).ToList();
        if (add.Count == 0) return proposed;
        return Join(RemoveClothing(proposed), add);
    }
}
