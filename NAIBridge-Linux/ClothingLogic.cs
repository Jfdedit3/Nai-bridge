using System.Text.RegularExpressions;

namespace NAIBridge.Linux;

/// <summary>
/// Clothing edits for the assistant. Port of NAIBridge-Android Clothing.kt (v2); both run the shared
/// cases in tests/clothing-cases.json: keep all three in sync.
///  - Questions and "garde sa tenue…" never edit clothing.
///  - Whole-outfit replacement only for clear requests (change de tenue, habille-la en X, mets-lui une robe, wear X, déshabille-la).
///  - One garment ("change le chapeau en casquette", "mets-lui des bas noirs") replaces only that slot; a colour change keeps the garment.
///  - Never fills in Danbooru/default tags; never removes negative weights or action tags (shirt lift…).
/// </summary>
internal static class ClothingLogic
{
    internal enum Mode { None, Outfit, Item, Recolor }

    internal sealed record Plan(Mode Mode, IReadOnlyList<string> Add, IReadOnlySet<string> Slots, string? Color = null, string? Noun = null)
    {
        internal static Plan Nothing => new(Mode.None, Array.Empty<string>(), new HashSet<string>());
    }

    internal sealed record Item(string Tag, string Slot, int Start, int End);

    private static Regex Ci(string p) => new(p, RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private static bool Full(string pattern, string s) => Ci("^(?:" + pattern + ")$").IsMatch(s);
    private static string Low(string s) => s.ToLowerInvariant();

    private const string EnColors = "red|blue|black|white|green|yellow|pink|purple|orange|grey|gray|brown|gold|silver|beige|navy|cyan|aqua";

    private static readonly (string Slot, Regex Rx)[] Slots = new (string, string)[]
    {
        ("nudity", "nude|naked|topless|bottomless|completely nude"),
        ("headwear", "hat|hats|cap|caps|beret|headdress|helmet|hood|bonnet|headwear|hairband|veil"),
        ("hands", "gloves|glove|mittens"),
        ("neck", "scarf|necktie|bowtie|bow tie|choker|ascot|neckerchief"),
        ("footwear", "shoes|shoe|boots|boot|high heels|heels|sneakers|sandals|loafers|slippers|footwear|pumps"),
        ("legwear", "stockings|thighhighs|thigh highs|pantyhose|kneehighs|kneehigh|socks|legwear|fishnets|leg warmers|garter straps|garters|garter"),
        ("underwear", "bra|bras|panties|lingerie|underwear|thong|g-string|babydoll|negligee|garter belt|corset|bustier|bikini briefs"),
        ("swim", "bikini|bikinis|swimsuit|swimsuits|swimwear|one-piece swimsuit|school swimsuit"),
        ("dress", "dress|dresses|gown|sundress|qipao|cheongsam|china dress|robe|wedding dress|evening gown"),
        ("outer", "jacket|coat|labcoat|lab coat|blazer|vest|cape|cloak|capelet|poncho|parka|raincoat"),
        ("bottom", "skirt|skirts|miniskirt|pants|trousers|jeans|shorts|hotpants|leggings|bloomers"),
        ("top", "shirt|shirts|t-shirt|tshirt|blouse|crop top|tube top|tank top|halter top|camisole|sweater|cardigan|hoodie|jersey|turtleneck"),
        ("fullbody", "outfit|outfits|uniform|uniforms|costume|cosplay|attire|clothes|clothing|garment|kimono|yukata|hakama|hanbok|sari|sarong|apron|maid|nurse|serafuku|sailor collar|armor|armour|bikini armor|bodysuit|bodystocking|catsuit|leotard|suit|tuxedo|tracksuit|pajamas|pyjamas|nightgown|nightie|latex|sportswear|fully clothed|habit"),
    }.Select(p => (p.Item1, Ci(@"(?<![\p{L}-])(?:" + p.Item2 + @")(?![\p{L}])"))).ToArray();

    private static readonly Regex PlainTop = Ci("^(?:(?:" + EnColors + "|lace|silk|leather|white|black) )?tops?$");
    private static readonly Regex WearSuffix = Ci(@"^\p{L}+wear$");
    private static readonly HashSet<string> Main = new() { "nudity", "underwear", "swim", "dress", "bottom", "top", "fullbody" };

    private static readonly Regex Action = Ci(@"(?<![\p{L}])(?:lift|lifted|lifting|pull|pulled|pulling|removed|removing|aside|tug|tugging|adjusting|grab|grabbing|holding|biting|together|over mouth|over face|peek|peeking|taking off|undressing|in mouth|on head|around neck|down|partially)(?![\p{L}])");

    private static readonly Regex WeightPrefix = new(@"^\s*-?\d*\.?\d+::");
    private static readonly Regex NegativeWeight = new(@"^\s*-\d*\.?\d+::");

    internal static string Core(string tag)
    {
        string t = WeightPrefix.Replace(tag.Trim(), "");
        if (t.EndsWith("::")) t = t[..^2];
        t = t.Trim('{', '}', '[', ']', ' ', '"');
        if (t.StartsWith('(') && t.EndsWith(')') && t.Length >= 2) t = t[1..^1];
        t = Regex.Replace(t, @":\s*-?\d*\.?\d+$", "");
        return t.Trim();
    }

    internal static string? SlotOf(string tag)
    {
        string c = Core(tag);
        if (c.Length == 0 || Action.IsMatch(c)) return null;
        if (c.Contains('(')) return null;
        if (c.Contains(':') && !c.Contains("::")) return null;
        foreach (var (slot, rx) in Slots) if (rx.IsMatch(c)) return slot;
        if (PlainTop.IsMatch(c)) return "top";
        if (WearSuffix.IsMatch(c)) return "fullbody";
        return null;
    }

    internal static bool IsClothing(string tag) => SlotOf(tag) != null;

    // ---------- French → Danbooru ----------
    private static readonly (string Fr, string En)[] FrItems =
    {
        ("robe de mariée|robe de mariee", "wedding dress"), ("robe de soirée|robe de soiree", "evening gown"),
        ("maillot de bain une pièce|maillot une pièce|maillot une piece", "one-piece swimsuit"), ("maillot de bain|maillot", "swimsuit"),
        ("uniforme scolaire|uniforme d'écolière|uniforme d'ecoliere|uniforme d’écolière", "school uniform"),
        ("tenue de sport|survêtement|survetement", "sportswear"),
        ("tenue d'infirmière|tenue d'infirmiere|tenue d’infirmière|infirmière|infirmiere", "nurse"),
        ("tenue de soubrette|tenue de servante|soubrette|servante|tenue de maid", "maid"),
        ("soutien-gorge|soutien gorge", "bra"), ("bas résille|bas resille", "fishnet thighhighs"),
        ("minijupe|mini-jupe|mini jupe", "miniskirt"),
        ("robe", "dress"), ("jupe", "skirt"), ("chemisier", "blouse"), ("chemise", "shirt"), ("t-shirt|tee-shirt|tshirt", "t-shirt"),
        ("débardeur|debardeur", "tank top"), ("pull-over|pull", "sweater"), ("sweat à capuche|sweat a capuche|sweat", "hoodie"),
        ("(?<=(?:un|le|son|ce|mon|ton|des|ses|les|petit) )haut", "top"), ("veste", "jacket"), ("blouson", "jacket"), ("manteau", "coat"), ("pantalon", "pants"), ("jean", "jeans"),
        ("short", "shorts"), ("legging", "leggings"), ("bikini", "bikini"), ("lingerie", "lingerie"), ("culotte", "panties"),
        ("string", "thong"), ("collants|collant", "pantyhose"), ("chaussettes", "socks"), ("chaussures", "shoes"),
        ("cuissardes", "thigh boots"), ("bottes", "boots"), ("talons hauts|talons", "high heels"), ("gants", "gloves"),
        ("chapeau", "hat"), ("casquette", "baseball cap"), ("béret|beret", "beret"), ("kimono", "kimono"), ("yukata", "yukata"),
        ("uniforme", "uniform"), ("armure", "armor"), ("combinaison", "bodysuit"), ("justaucorps", "leotard"), ("pyjama", "pajamas"),
        ("nuisette", "nightgown"), ("tablier", "apron"), ("corset", "corset"), ("cape", "cape"), ("tailleur", "suit"),
        ("écharpe|echarpe", "scarf"), ("cravate", "necktie"),
        ("(?<=(?:des|les|ses|mes|tes|de|en|aux) )bas", "thighhighs"),
    };
    private static readonly (string Fr, string En)[] FrColors =
    {
        ("rouges?", "red"), ("bleue?s?", "blue"), ("noire?s?", "black"), ("blanche?s?|blancs?", "white"), ("verte?s?", "green"),
        ("jaunes?", "yellow"), ("roses?", "pink"), ("violette?s?|violets?", "purple"), ("oranges?", "orange"), ("grise?s?", "grey"),
        ("marrons?|brune?s?", "brown"), ("dorée?s?|doree?s?", "gold"), ("argentée?s?|argentee?s?", "silver"), ("beiges?", "beige"),
        ("red", "red"), ("blue", "blue"), ("black", "black"), ("white", "white"), ("green", "green"), ("yellow", "yellow"),
        ("pink", "pink"), ("purple", "purple"), ("grey|gray", "grey"), ("brown", "brown"), ("gold", "gold"), ("silver", "silver"),
    };
    private static readonly string ColorAlt = string.Join("|", FrColors.Select(c => c.Fr));
    private static readonly (string Fr, string En)[] Materials = { ("cuir|leather", "leather"), ("dentelle|lace", "lace"), ("soie|silk", "silk"), ("latex", "latex"), ("satin", "satin") };
    private static readonly HashSet<string> Fillers = new() { "her", "his", "their", "a", "an", "the", "some", "new", "une", "un", "des", "de", "du", "la", "le", "les", "en", "son", "sa", "ses",
        "leur", "leurs", "in", "into", "to", "with", "wear", "wearing", "put", "on", "give", "cute", "sexy", "nouvelle", "nouveau", "make", "change", "replace" };
    private static readonly HashSet<string> GenericEn = new() { "clothes", "clothing", "outfit", "outfits", "costume", "attire", "habit", "garment", "uniform" };
    private static readonly HashSet<string> SingularSet = new() { "bikini", "skirt", "shirt", "swimsuit", "uniform", "outfit", "hat", "cap", "bra", "kimono", "apron", "jacket", "coat",
        "corset", "top", "hoodie", "sweater", "blouse", "gown", "cape", "choker", "scarf", "yukata", "leotard", "bodysuit", "costume", "suit" };

    private static string? ColorEn(string word) { foreach (var (fr, en) in FrColors) if (Full(fr, word)) return en; return null; }

    private static string Singular(string phrase)
    {
        if (phrase.EndsWith("dresses")) return phrase[..^2];
        string last = phrase[(phrase.LastIndexOf(' ') + 1)..];
        if (last.EndsWith('s') && SingularSet.Contains(last[..^1])) return phrase[..^1];
        return phrase;
    }

    private static string Decorate(string text, int start, int end, string baseTag)
    {
        string? color = null, material = null, length = null;
        string after = text[Math.Min(text.Length, end + 1)..];
        var m = Regex.Match(after, @"^(?:\s+(?:très|tres|assez|bien|en|de|d'|d’)?\s*([\p{L}’'-]+)){1,3}");
        string words = m.Success ? m.Value : "";
        foreach (Match wm in Regex.Matches(words, @"[\p{L}’'-]+"))
        {
            string w = wm.Value;
            if (color == null) { var c = ColorEn(w); if (c != null) { color = c; continue; } }
            if (material == null) { var mat = Materials.FirstOrDefault(x => Full(x.Fr, w)); if (mat.En != null) { material = mat.En; continue; } }
            if (length == null && Full("courte?s?", w)) { length = "short"; continue; }
            if (length == null && Full("longue?s?", w)) { length = "long"; continue; }
            if (Full("et|and|avec|with|pour|for|ou|or|sur|on", w)) break;
        }
        if (color == null)
        {
            var pre = Ci(@"(?<![\p{L}])(" + ColorAlt + @")\s+$").Match(text[..start]);
            if (pre.Success) color = ColorEn(pre.Groups[1].Value);
        }
        string noun = baseTag;
        if (length == "short" && noun == "skirt") { noun = "miniskirt"; length = null; }
        bool lengthOk = length != null && (noun is "dress" or "skirt" or "coat" or "hair" || noun.EndsWith("dress"));
        return string.Join(" ", new[] { color, material, lengthOk ? length : null, noun }.Where(x => x != null));
    }

    /// <summary>Garments named in the text (French and English), with colour/material, in order.</summary>
    internal static List<Item> Items(string text)
    {
        var output = new List<Item>();
        var taken = new bool[text.Length + 1];
        foreach (var (fr, en) in FrItems)
        {
            foreach (Match m in Ci(@"(?<![\p{L}-])(?:" + fr + @")(?![\p{L}-])").Matches(text))
            {
                int first = m.Index, last = m.Index + m.Length - 1;
                bool busy = false;
                for (int k = first; k <= last; k++) if (taken[k]) { busy = true; break; }
                if (busy) continue;
                for (int k = first; k <= last; k++) taken[k] = true;
                string tag = Decorate(text, first, last, en);
                output.Add(new Item(tag, SlotOf(tag) ?? SlotOf(en) ?? "fullbody", first, last));
            }
        }
        var words = Regex.Matches(text, @"[\p{L}-]+").Where(m =>
        {
            for (int k = m.Index; k < m.Index + m.Length; k++) if (taken[k]) return false;
            return true;
        }).ToList();
        string? pendingColor = null;
        int pendingStart = -1;
        int i = 0;
        while (i < words.Count)
        {
            string w = Low(words[i].Value);
            bool adjacent = i + 1 < words.Count && string.IsNullOrWhiteSpace(text[(words[i].Index + words[i].Length)..words[i + 1].Index]);
            if (Full(EnColors, w)) { pendingColor = ColorEn(w); pendingStart = words[i].Index; i++; continue; }
            if (Fillers.Contains(w)) { i++; continue; }
            string? phrase = null;
            int lastIdx = i;
            if (adjacent)
            {
                string next = Low(words[i + 1].Value);
                string two = w + " " + next;
                if (!Fillers.Contains(next) && SlotOf(two) != null && (SlotOf(next) != null || SlotOf(w) == null)) { phrase = two; lastIdx = i + 1; }
            }
            if (phrase == null && SlotOf(w) != null) phrase = w;
            if (phrase != null) phrase = Singular(phrase);
            if (phrase != null && !GenericEn.Contains(phrase))
            {
                string? color = pendingColor;
                string tag = color != null && !phrase.StartsWith(color + " ") ? color + " " + phrase : phrase;
                int start = color != null ? pendingStart : words[i].Index;
                output.Add(new Item(tag, SlotOf(tag) ?? SlotOf(phrase)!, start, words[lastIdx].Index + words[lastIdx].Length - 1));
            }
            pendingColor = null;
            i = lastIdx + 1;
        }
        var seen = new HashSet<string>();
        return output.OrderBy(x => x.Start).Where(x => seen.Add(Low(Core(x.Tag)))).ToList();
    }

    // ---------- understanding the request ----------
    private static readonly Regex Polite = Ci(@"^\s*(?:est-ce que |est ce que )?(?:tu peux|tu pourrais|peux-tu|pourrais-tu|can you|could you|please|stp|svp|s'il te pla[iî]t|s’il te pla[iî]t)\s*,?\s*");
    private static readonly Regex Question = Ci(@"^\s*(?:que|qu['’]|quoi|quel|quelle|quels|quelles|est-ce|est ce|décri|decri|explique|analyse|pourquoi|comment|combien|what|which|why|how|describe|explain|is she|is he|does she|does he|do you)(?![\p{L}])|(?<![\p{L}])\p{L}+-t-(?:elle|il|on)(?![\p{L}])|(?<![\p{L}])porte-(?:elle|il)(?![\p{L}])");
    private static readonly Regex Keep = Ci(@"(?<![\p{L}])(?:garde|gardes|garder|conserve|keep)(?![\p{L}])|ne change pas|sans changer");
    private static readonly Regex Undress = Ci(@"déshabill|deshabill|undress|(?:mets|met|rends|laisse|fais)[- ]+(?:la|le|les)[- ]+(?:toute?s?[- ]+)?(?:nue?s?|naked|nude)(?![\p{L}])|(?:make|leave) (?:her|him|them) (?:naked|nude)|(?<![\p{L}])toute nue(?![\p{L}])|enl[eè]ve (?:tous )?(?:ses|les) v[eê]tements|remove (?:all )?(?:her|his|their) clothes");
    private static readonly Regex Dress = Ci(
        @"(?<![\p{L}])(?:mets|met|mettez)[- ]+(?:lui|leur|la|le|les)(?![\p{L}])|(?:lui|leur) (?:mettre|mets|met|donner|enfiler|faire porter)(?![\p{L}])|" +
        @"habill|déguis|deguis|(?<![\p{L}])enfile|donne[- ]+(?:lui|leur)(?![\p{L}])|fais[- ]+(?:la|le|les)[- ]+porter|qu['’](?:elle|il) porte|" +
        @"(?<![\p{L}])wear(?![\p{L}])|put (?:her|him|them) in|dress (?:her|him|them)|give (?:her|him|them)|en tenue de");
    private static readonly Regex Change_ = Ci(@"(?<![\p{L}])(?:chang\p{L}*|remplac\p{L}*|modifi\p{L}*|replace\p{L}*|switch|swap|autre|nouvelle|nouveau|différent\p{L}*|different)(?![\p{L}])");
    private static readonly Regex Generic = Ci(@"v[eê]tements?|(?<![\p{L}])habits?(?![\p{L}])|fringues?|(?<![\p{L}])tenues?(?![\p{L}])|outfits?|clothes|clothing|(?<![\p{L}])look(?![\p{L}])");
    private static readonly Regex RecolorWord = Ci("couleur|colou?r|recolor|teins|teindre|dye");
    private static readonly Regex RemoveVerb = Ci(@"^\s*(?:enl[eè]ve|retire|supprime|vire|[ôo]te|remove|take off|delete|sans|without)(?![\p{L}])");
    private static readonly Regex ReplaceSplit = Ci(@"(?<![\p{L}])(?:remplac\p{L}*|chang\p{L}*|replace\p{L}*|swap|switch|transform\p{L}*|modifi\p{L}*)(?![\p{L}])(.*?)(?<![\p{L}])(?:par|pour|into|with|for|contre|to|en)(?![\p{L}])(.+)$");
    private static readonly Regex Clause = new(@"\s*(?:[,;]|(?<![\p{L}])(?:et|and|puis|then|mais|but)(?![\p{L}]))\s*", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private static readonly Regex Add = Ci("ajout|add");

    private static string LastWord(string tag) => tag.Split(' ').Last();

    internal static Plan GetPlan(string request)
    {
        string r = (request ?? "").Trim();
        if (r.Length == 0) return Plan.Nothing;
        r = Polite.Replace(r, "");
        if (Question.IsMatch(r) || Keep.IsMatch(r)) return Plan.Nothing;
        if (Undress.IsMatch(r)) return new Plan(Mode.Outfit, new[] { "nude" }, new HashSet<string>());

        var removed = new List<Item>();
        var wanted = new List<Item>();
        bool removing = false;
        foreach (var clause in Clause.Split(r).Where(c => !string.IsNullOrWhiteSpace(c)))
        {
            if (RemoveVerb.IsMatch(clause)) removing = true;
            else if (Dress.IsMatch(clause) || Change_.IsMatch(clause) || Add.IsMatch(clause)) removing = false;
            (removing ? removed : wanted).AddRange(Items(clause));
        }
        var removedCores = removed.Select(x => Low(Core(x.Tag))).ToHashSet();
        List<Item> Adds(IEnumerable<Item> list) => list.Where(x => !removedCores.Contains(Low(Core(x.Tag)))).ToList();

        if (RecolorWord.IsMatch(r) && wanted.Count > 0)
        {
            var last = Ci(@"(?<![\p{L}])(" + ColorAlt + @")(?![\p{L}])").Matches(r).LastOrDefault();
            string? color = last != null ? ColorEn(last.Groups[1].Value) : null;
            if (color != null)
                return new Plan(Mode.Recolor, Array.Empty<string>(), new HashSet<string> { wanted[0].Slot }, color, LastWord(wanted[0].Tag));
        }

        var split = ReplaceSplit.Match(r);
        if (split.Success)
        {
            string source = split.Groups[1].Value, target = split.Groups[2].Value;
            var targetItems = Adds(Items(target));
            var sourceItems = Items(source);
            if (targetItems.Count == 0)
            {
                var cm = Ci(@"^\s*(?:du |de |en )?(" + ColorAlt + @")(?![\p{L}])").Match(target);
                string? color = cm.Success ? ColorEn(cm.Groups[1].Value) : null;
                if (color != null && sourceItems.Count > 0)
                    return new Plan(Mode.Recolor, Array.Empty<string>(), new HashSet<string> { sourceItems[0].Slot }, color, LastWord(sourceItems[0].Tag));
            }
            else if (Generic.IsMatch(source) || sourceItems.Count == 0)
                return new Plan(Mode.Outfit, targetItems.Select(x => x.Tag).ToList(), new HashSet<string>());
            else
                return new Plan(Mode.Item, targetItems.Select(x => x.Tag).ToList(), sourceItems.Concat(targetItems).Select(x => x.Slot).ToHashSet());
        }

        var wantedAdds = Adds(wanted);
        if (Dress.IsMatch(r) && wantedAdds.Count > 0)
        {
            return wantedAdds.Any(x => Main.Contains(x.Slot))
                ? new Plan(Mode.Outfit, wantedAdds.Select(x => x.Tag).ToList(), new HashSet<string>())
                : new Plan(Mode.Item, wantedAdds.Select(x => x.Tag).ToList(), wantedAdds.Select(x => x.Slot).Concat(removed.Select(x => x.Slot)).ToHashSet());
        }
        if (Generic.IsMatch(r) && Change_.IsMatch(r)) return new Plan(Mode.Outfit, wantedAdds.Select(x => x.Tag).ToList(), new HashSet<string>());
        return Plan.Nothing;
    }

    internal static bool IsChange(string request) => GetPlan(request).Mode != Mode.None;

    internal static IReadOnlyList<string> RequestedTags(string request) => GetPlan(request).Add;

    // ---------- prompt splitting that keeps weighted groups intact ----------
    private static readonly Regex GroupOpen = new(@"^\s*-?\d*\.?\d+::");

    internal static List<string> Units(string prompt)
    {
        var output = new List<string>();
        var sb = new System.Text.StringBuilder();
        int depth = 0;
        bool inWeight = false;
        int i = 0;
        while (i < prompt.Length)
        {
            char c = prompt[i];
            if (c == ':' && i + 1 < prompt.Length && prompt[i + 1] == ':')
            {
                if (inWeight) inWeight = false;
                else if (GroupOpen.IsMatch(sb + "::")) inWeight = true;
                sb.Append("::"); i += 2; continue;
            }
            if (c is '{' or '[' or '(') depth++;
            else if (c is '}' or ']' or ')') { if (depth > 0) depth--; }
            if (c == ',' && depth == 0 && !inWeight) { output.Add(sb.ToString()); sb.Clear(); } else sb.Append(c);
            i++;
        }
        output.Add(sb.ToString());
        return output.Select(x => x.Trim()).Where(x => x.Length > 0).ToList();
    }

    private static readonly Regex WeightedGroup = new(@"^(\s*-?\d*\.?\d+::)([\s\S]*?)(::)?\s*$");
    private static readonly Regex BracketGroup = new(@"^([{\[(]+)([\s\S]*?)([}\])]+)$");

    private static string? MapUnit(string unit, Func<string, string?> f)
    {
        if (NegativeWeight.IsMatch(unit)) return unit;
        var w = WeightedGroup.Match(unit);
        if (w.Success && w.Groups[2].Value.Contains(','))
        {
            var inner = Units(w.Groups[2].Value).Select(u => MapUnit(u, f)).Where(x => x != null).ToList();
            return inner.Count == 0 ? null : w.Groups[1].Value + string.Join(", ", inner) + "::";
        }
        var b = BracketGroup.Match(unit.Trim());
        if (b.Success && b.Groups[2].Value.Contains(','))
        {
            var inner = Units(b.Groups[2].Value).Select(u => MapUnit(u, f)).Where(x => x != null).ToList();
            return inner.Count == 0 ? null : b.Groups[1].Value + string.Join(", ", inner) + b.Groups[3].Value;
        }
        return f(unit);
    }

    private static List<string> MapAll(string prompt, Func<string, string?> f) => Units(prompt).Select(u => MapUnit(u, f)).Where(x => x != null).Select(x => x!).ToList();

    internal static List<string> LeafTags(string prompt)
    {
        var output = new List<string>();
        MapAll(prompt, t => { output.Add(t); return t; });
        return output;
    }

    internal static List<string> RemoveClothing(string prompt) => MapAll(prompt, t => IsClothing(t) ? null : t);

    private static string Join(IEnumerable<string> baseUnits, IEnumerable<string> add)
    {
        var output = baseUnits.ToList();
        var seen = output.SelectMany(LeafTags).Select(t => Low(Core(t))).ToHashSet();
        foreach (var t in add) if (!string.IsNullOrWhiteSpace(t) && seen.Add(Low(Core(t)))) output.Add(t.Trim());
        return string.Join(", ", output);
    }

    private static string Recolor(string prompt, Plan plan)
    {
        if (plan.Color == null || plan.Noun == null) return prompt;
        string color = plan.Color, noun = plan.Noun;
        bool changed = false;
        var nounRx = Ci(@"(?<![\p{L}])" + Regex.Escape(noun));
        var colorRx = Ci(@"(?<![\p{L}])(?:" + EnColors + @")\s+(?=(?:[\p{L}-]+\s+)?" + Regex.Escape(noun) + ")");
        var output = MapAll(prompt, leaf =>
        {
            if (SlotOf(leaf) != null && nounRx.IsMatch(Core(leaf)) && !Action.IsMatch(Core(leaf)))
            {
                changed = true;
                string stripped = colorRx.Replace(leaf, "");
                string replaced = nounRx.Replace(stripped, color + " " + noun, 1);
                return Regex.Replace(replaced, @"(?i)\b" + Regex.Escape(color) + " " + Regex.Escape(color) + @"\b", color);
            }
            return leaf;
        });
        return changed ? string.Join(", ", output) : Join(output, new[] { color + " " + noun });
    }

    /// <summary>
    /// Deterministic edit for clothing requests. modelAdds (tags from the model's ADD line) are used only when a
    /// whole-outfit change names no garment. Null when this is not a clothing edit or nothing is certain.
    /// </summary>
    internal static string? Change(string original, string request, IEnumerable<string>? modelAdds = null)
    {
        var p = GetPlan(request);
        switch (p.Mode)
        {
            case Mode.None: return null;
            case Mode.Recolor:
                {
                    var r = Recolor(original, p);
                    return r != original ? r : null;
                }
            case Mode.Item:
                return Join(MapAll(original, t => p.Slots.Contains(SlotOf(t) ?? "") ? null : t), p.Add);
            default:
                {
                    var old = LeafTags(original).Where(IsClothing).Select(t => Low(Core(t))).ToHashSet();
                    var add = p.Add.Count > 0 ? p.Add.ToList()
                        : (modelAdds ?? Array.Empty<string>()).Where(t => IsClothing(t) && t.Length <= 40 && !old.Contains(Low(Core(t))))
                            .GroupBy(t => Low(Core(t))).Select(g => g.First()).Take(4).ToList();
                    if (add.Count == 0) return null;
                    var keep = add.Select(t => Low(Core(t))).ToHashSet();
                    return Join(MapAll(original, t => IsClothing(t) && !keep.Contains(Low(Core(t))) ? null : t), add);
                }
        }
    }

    /// <summary>Safety net on a model proposal: replaced garments must not survive; never removes a requested garment.</summary>
    internal static string Enforce(string original, string proposed, string request)
    {
        if (string.IsNullOrWhiteSpace(proposed)) return proposed;
        var p = GetPlan(request);
        var requested = p.Add.Select(t => Low(Core(t))).ToHashSet();
        switch (p.Mode)
        {
            case Mode.None: return proposed;
            case Mode.Recolor: return Recolor(proposed, p);
            case Mode.Item:
                {
                    var old = LeafTags(original).Where(t => p.Slots.Contains(SlotOf(t) ?? "")).Select(t => Low(Core(t))).ToHashSet();
                    old.ExceptWith(requested);
                    return Join(MapAll(proposed, t => old.Contains(Low(Core(t))) ? null : t), p.Add);
                }
            default:
                {
                    var old = LeafTags(original).Where(IsClothing).Select(t => Low(Core(t))).ToHashSet();
                    old.ExceptWith(requested);
                    var newClothing = LeafTags(proposed).Where(t => IsClothing(t) && !old.Contains(Low(Core(t)))).ToList();
                    if (p.Add.Count == 0 && newClothing.Count == 0) return proposed;
                    return Join(MapAll(proposed, t => old.Contains(Low(Core(t))) ? null : t), p.Add);
                }
        }
    }
}
