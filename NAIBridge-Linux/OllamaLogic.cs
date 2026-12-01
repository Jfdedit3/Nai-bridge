using System.Net;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace NAIBridge.Linux;

internal static class OllamaLogic
{
    internal sealed record Editor(int Index, string Label, string Text)
    {
        public override string ToString()
        {
            var sample = Text.Replace('\n', ' ').Trim();
            return $"Champ {Index + 1} — {Label} {(sample.Length > 80 ? sample[..80] + "…" : sample)}";
        }
    }
    internal sealed record Snapshot(string Token, Editor[] Editors);

    internal sealed record Model(string Name,string Download,int Context);
    internal static readonly Model[] Catalog={
        new("dolphin-phi:2.7b","1,6 Go",2048),
        new("wizard-vicuna-uncensored:7b","3,8 Go",2048),
        new("dolphin-mistral:7b","4,1 Go",4096),
        new("dolphin-llama3:8b","4,7 Go",4096),
        new("dolphin3:8b","4,9 Go",4096),
        new("CognitiveComputations/dolphin-mistral-nemo:latest","7 Go",8192),
        new("wizard-vicuna-uncensored:13b","7,4 Go",2048),
        new("dolphin-mixtral:8x7b","26 Go",32768)
    };
    internal sealed record ModelItem(Model Model,long? Bytes)
    {
        public override string ToString()=>Model.Name+" — "+(Bytes.HasValue?$"{Bytes.Value/1e9:F2} Go • installé":Model.Download+" • à télécharger");
    }

    internal static bool IsRepetitive(string value)
        {
            var words=Regex.Matches(value.ToLowerInvariant(),@"[\p{L}\p{N}]+").Select(x=>x.Value).ToArray();
            if(words.Length<24)return false;
            var seen=new Dictionary<string,int>(StringComparer.Ordinal);
            for(int i=0;i+7<=words.Length;i++){
                string key=string.Join(" ",words.Skip(i).Take(7));
                seen.TryGetValue(key,out int count);
                seen[key]=count+1;
                if(count>=4)return true;
            }
            return false;
        }
    internal static string ReadReason(JsonElement root)
            =>root.TryGetProperty("done_reason",out var reason)&&reason.ValueKind==JsonValueKind.String?reason.GetString()??"inconnu":"inconnu";



    internal static async Task<List<string>> SearchDanbooruArtists(string prompt, CancellationToken token)
        {
            var list=new List<string>();
            string subject=SplitTags(prompt).FirstOrDefault(t=>t.Contains('_')||t.Contains('('))??SplitTags(prompt).FirstOrDefault()??"";
            subject=subject.Replace(' ','_').Replace("("," ").Replace(")","").Trim();
            if(subject.Length==0) return list;
            string url="https://danbooru.donmai.us/posts.json?limit=40&tags="+Uri.EscapeDataString(subject);
            using var client=new HttpClient{Timeout=TimeSpan.FromSeconds(12)};
            client.DefaultRequestHeaders.UserAgent.ParseAdd("NAIBridge/1.1 (prompt tags)");
            using var r=await client.GetAsync(url, token);
            if(!r.IsSuccessStatusCode) return list;
            using var d=JsonDocument.Parse(await r.Content.ReadAsStringAsync(token));
            var seen=new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach(var post in d.RootElement.EnumerateArray()){
                if(!post.TryGetProperty("tag_string_artist",out var a)) continue;
                foreach(var name in (a.GetString()??"").Split(' ',StringSplitOptions.RemoveEmptyEntries)){
                    string tag=name.Replace('_',' ').Trim();
                    if(tag.Length>1&&seen.Add(tag)) list.Add(tag);
                }
            }
            return list.OrderBy(_=>Random.Shared.Next()).Take(5).ToList();
        }
    internal static async Task<List<string>> SearchDanbooru(string query, CancellationToken token)
        {
            var list=new List<string>();
            if(string.IsNullOrWhiteSpace(query)) return list;
            string q=query.Replace('_',' ').Trim();
            string url="https://danbooru.donmai.us/autocomplete.json?search[type]=tag&search[query]="+Uri.EscapeDataString(q);
            using var client=new HttpClient{Timeout=TimeSpan.FromSeconds(12)};
            client.DefaultRequestHeaders.UserAgent.ParseAdd("NAIBridge/1.1 (prompt tags)");
            using var r=await client.GetAsync(url, token);
            if(!r.IsSuccessStatusCode) return list;
            using var d=JsonDocument.Parse(await r.Content.ReadAsStringAsync(token));
            foreach(var el in d.RootElement.EnumerateArray()){
                if(!el.TryGetProperty("value",out var v)) continue;
                string tag=(v.GetString()??"").Replace('_',' ').Trim();
                if(tag.Length>0&&!IsGarbageTag(tag)) list.Add(tag);
                if(list.Count>=10) break;
            }
            return list;
        }
    internal static bool IsUnwantedDump(string tag, string request)
        {
            if(tag.Contains('(')||tag.Contains(')')) return true;
            if(Regex.IsMatch(tag,@"(?i)\b(meme|tom holland|sex from|fingering|footjob|object insertion|nipple stimulation|reach-around|hug from|kiss from|grabbing from)\b")) return true;
            bool askedSex=Regex.IsMatch(request,@"(?i)sex|fuck|anal|vaginal|penetration|fingering|footjob");
            if(!askedSex&&Regex.IsMatch(tag,@"(?i)\b(sex|fuck|fingering|footjob|insertion|penetration)\b")) return true;
            return false;
        }






    internal static List<string> ParseCast(string request)
        {
            var list=new List<string>();
            int girls=0,boys=0,others=0;
            var gm=Regex.Matches(request,@"(?i)(\d+)\s*(?:girl|girls|fille|femmes?|female)");
            var bm=Regex.Matches(request,@"(?i)(\d+)\s*(?:boy|boys|garçon|garcon|homme|male)");
            foreach(System.Text.RegularExpressions.Match m in gm) girls+=int.Parse(m.Groups[1].Value);
            foreach(System.Text.RegularExpressions.Match m in bm) boys+=int.Parse(m.Groups[1].Value);
            if(girls==0&&Regex.IsMatch(request,@"(?i)\b(girl|fille|female|femme)\b")) girls=1;
            if(boys==0&&Regex.IsMatch(request,@"(?i)\b(boy|garçon|garcon|male|homme)\b")) boys=1;
            var cm=Regex.Match(request,@"(?i)(\d+)\s*personnages?");
            if(cm.Success){
                int n=int.Parse(cm.Groups[1].Value);
                others=Math.Max(0,n-girls-boys);
            }
            for(int i=0;i<girls;i++) list.Add("Female");
            for(int i=0;i<boys;i++) list.Add("Male");
            for(int i=0;i<others;i++) list.Add("Other");
            return list;
        }

    internal sealed record Intent(string Action, string Target, string Kind);
    internal static Intent ExtractIntent(string request)
        {
            string r=request.Trim();
            var m=Regex.Match(r,@"(?i)(?:en|par|to|into|vers|mets?|mettre|ajoute)\s+(.+)$");
            string target=m.Success?m.Groups[1].Value.Trim().Trim('.','!'):r;
            target=Regex.Replace(target,@"(?i)^(des|les|de|du|d'|d’)?\s*tags?\s+","").Trim();
            if(target.Length==0) target=r;
            string kind="add";
            if(Regex.IsMatch(r,@"(?i)vêtement|vetement|habit|tenue|outfit|clothing|bikini|nude|clothed")) kind="clothes";
            else if(Regex.IsMatch(r,@"(?i)personnage|character|vivian|belle|makima")) kind="character";
            else if(Regex.IsMatch(r,@"(?i)pose|scène|scene|position")) kind="scene";
            else if(Regex.IsMatch(r,@"(?i)artist|artiste")) kind="artist";
            string action=Regex.IsMatch(r,@"(?i)chang|remplac|modifi")?"replace":"add";
            return new Intent(action, target, kind);
        }
    internal static string? ApplyIntent(string original, Intent intent, IReadOnlyList<string> found)
        {
            if(intent.Kind!="clothes"&&(found.Count==0||string.IsNullOrWhiteSpace(intent.Target))) return null;
            var tags=SplitTags(original).Where(t=>!IsGarbageTag(t)).ToList();
            var seen=new HashSet<string>(tags, StringComparer.OrdinalIgnoreCase);
            if(intent.Kind=="artist"){
                int n=0;
                foreach(var t in found){
                    if(n>=5) break;
                    if(seen.Add(t)){ tags.Add(t); n++; }
                }
                return n==0?null:string.Join(", ", tags);
            }
            if(intent.Kind=="clothes"){
                tags=tags.Where(t=>!IsClothing(t)).ToList();
                seen=new HashSet<string>(tags, StringComparer.OrdinalIgnoreCase);
                string pick=found.FirstOrDefault(t=>!IsGarbageTag(t)&&!IsClothing(t)==false)
                    ??found.FirstOrDefault(t=>!IsGarbageTag(t))
                    ??(Regex.IsMatch(original,@"(?i)lingerie")?"nude":"lingerie");
                if(seen.Add(pick)) tags.Add(pick);
                return string.Join(", ", tags);
            }
            int added=0;
            foreach(var t in found){
                if(added>=6) break;
                if(IsGarbageTag(t)||t.Contains('(')) continue;
                if(!t.Contains(intent.Target,StringComparison.OrdinalIgnoreCase)&&!intent.Target.Contains(t,StringComparison.OrdinalIgnoreCase)) continue;
                if(seen.Add(t)){ tags.Add(t); added++; }
            }
            if(added==0){
                string pick=found.FirstOrDefault(t=>!IsGarbageTag(t));
                if(!string.IsNullOrWhiteSpace(pick)&&seen.Add(pick)){ tags.Add(pick); added++; }
            }
            return added==0?null:string.Join(", ", tags);
        }
    internal static string? SmartEdit(string original, string request, IReadOnlyList<string> danbooru)
        {
            string? hit=StripFrench(original, request)??ChangeClothes(original, request);
            if(!string.IsNullOrWhiteSpace(hit)) return hit;
            var tags=SplitTags(original).Where(t=>!IsGarbageTag(t)).ToList();
            var seen=new HashSet<string>(tags, StringComparer.OrdinalIgnoreCase);
            int added=0;
            if(Regex.IsMatch(request,@"(?i)qualité|qualite|quality|masterpiece|détail|detail")){
                foreach(var t in new[]{"masterpiece","best quality","ultra detailed","absurdres"})
                    if(seen.Add(t)){ tags.Add(t); added++; }
            }
            if(Regex.IsMatch(request,@"(?i)pose|posture")){
                foreach(var t in new[]{"looking back","from behind","arched back","ass focus"})
                    if(seen.Add(t)){ tags.Add(t); added++; }
            }
            if(Regex.IsMatch(request,@"(?i)expression|visage|blush")){
                foreach(var t in new[]{"embarrassed","heavy blush","shy"})
                    if(seen.Add(t)){ tags.Add(t); added++; }
            }
            foreach(var t in danbooru){
                if(added>=6) break;
                if(IsGarbageTag(t)||t.Contains('(')) continue;
                if(seen.Add(t)){ tags.Add(t); added++; }
            }
            return added==0?null:string.Join(", ", tags);
        }
    internal static string? ChangeClothes(string original, string request)
        {
            if(!Regex.IsMatch(request,@"(?i)vêtement|vetement|habit|clothing|tenue|outfit|bikini|maillot")) return null;
            bool change=Regex.IsMatch(request,@"(?i)chang|remplac|modifi|autre|différent|different");
            if(!change) return null;
            var tags=SplitTags(original).Where(t=>!IsClothing(t)).ToList();
            var seen=new HashSet<string>(tags, StringComparer.OrdinalIgnoreCase);
            var target=Regex.Match(request,@"(?i)(?:en|par|to|into|vers)\s+(.+)$");
            string[] add;
            if(target.Success){
                string asked=target.Groups[1].Value.Trim().Trim('.','!');
                if(Regex.IsMatch(asked,@"(?i)full\s*cloth")) asked="fully clothed";
                add=new[]{asked};
            } else add=new[]{"lingerie","black lingerie","see-through clothes","lace trim"};
            foreach(var t in add) if(seen.Add(t)) tags.Add(t);
            return string.Join(", ", tags);
        }
    internal static bool IsClothing(string tag)
        {
            return Regex.IsMatch(tag,@"(?i)\b(bikini|swimsuit|maillot|dress|shirt|skirt|bra|panties|lingerie|clothes|uniform|outfit|apron|leotard|stockings|thighhighs|garter|nude|naked)\b");
        }
    internal static string? StripFrench(string original, string request)
        {
            if(!Regex.IsMatch(request,@"(?i)fran[cç]ais|french|pas de tag|ne met pas")) return null;
            var tags=SplitTags(original).Where(t=>!LooksFrench(t)).ToList();
            return string.Join(", ", tags);
        }
    internal static bool LooksFrench(string tag)
        {
            if(Regex.IsMatch(tag,@"[àâäéèêëïîôùûüçœÀÂÄÉÈÊËÏÎÔÙÛÜÇŒ]")) return true;
            return Regex.IsMatch(tag,@"(?i)^(gêné|gene|timide|rouge|peau|cheveux|yeux|gros|énorme|enorme|fesses|seins)$");
        }
    internal static string? DeterministicEdit(string original, string request, IReadOnlyList<string> danbooru)
        {
            if(string.IsNullOrWhiteSpace(original)||string.IsNullOrWhiteSpace(request)) return null;
            if(danbooru.Count==0) return null;
            bool removeOnly=Regex.IsMatch(request,@"(?i)supprim|retir|enlev|vire|remove|delete")
                &&!Regex.IsMatch(request,@"(?i)ajout|amélior|amelior|change|modifi|pose|vêtement|vetement|expression|cheveux");
            if(removeOnly) return null;
            var tags=SplitTags(original).ToList();
            var seen=new HashSet<string>(tags, StringComparer.OrdinalIgnoreCase);
            var wanted=QueriesFor(request).Select(x=>x.Trim()).ToHashSet(StringComparer.OrdinalIgnoreCase);
            int added=0;
            foreach(var t in danbooru){
                if(added>=5) break;
                if(IsGarbageTag(t)||IsUnwantedDump(t, request)) continue;
                if(!wanted.Contains(t)) continue;
                if(seen.Add(t)){ tags.Add(t); added++; }
            }
            tags=tags.Where(t=>!IsGarbageTag(t)).ToList();
            return added==0?null:string.Join(", ", tags);
        }
    internal static IEnumerable<string> QueriesFor(string request)
        {
            var q=new List<string>();
            if(Regex.IsMatch(request,@"(?i)pose|posture|position")) q.AddRange(new[]{"looking back","from behind","arched back","ass focus"});
            if(Regex.IsMatch(request,@"(?i)expression|visage|blush|gêné|gene|shy")) q.AddRange(new[]{"embarrassed","heavy blush","shy","ahegao"});
            if(Regex.IsMatch(request,@"(?i)vêtement|vetement|bikini|maillot|habit|clothing")) q.AddRange(new[]{"micro bikini","side-tie bikini","swimsuit"});
            if(Regex.IsMatch(request,@"(?i)cheveux|hair")) q.AddRange(new[]{"long hair","messy hair"});
            if(Regex.IsMatch(request,@"(?i)peau|skin")) q.AddRange(new[]{"shiny skin","wet skin"});
            if(q.Count==0) q.Add(request);
            return q.Distinct(StringComparer.OrdinalIgnoreCase).Take(6);
        }
    internal static string ApplyDelta(string original, string? raw, string request)
        {
            string cleaned=CleanModelAnswer(raw, request);
            var remove=new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            var add=new List<string>();
            foreach(var line in (raw??"").Split(new[]{'\r','\n'},StringSplitOptions.RemoveEmptyEntries|StringSplitOptions.TrimEntries)){
                var m=Regex.Match(line,@"(?i)^(REMOVE|ADD|RETIRER|AJOUTER)\s*:\s*(.*)$");
                if(!m.Success)continue;
                var tags=SplitTags(m.Groups[2].Value);
                bool isRemove=m.Groups[1].Value.StartsWith("RE",StringComparison.OrdinalIgnoreCase)||m.Groups[1].Value.StartsWith("RET",StringComparison.OrdinalIgnoreCase);
                foreach(var item in tags){
                    if(item.Equals("NONE",StringComparison.OrdinalIgnoreCase))continue;
                    if(isRemove) remove.Add(item);
                    else if(!IsGarbageTag(item)&&item.Length<=40&&item.Count(c=>c=='_')<3) add.Add(item);
                }
            }
            bool askedRemove=Regex.IsMatch(request,@"(?i)supprim|retir|enlev|vire|remove|delete");
            bool askedArtist=Regex.IsMatch(request,@"(?i)artist|artiste");
            var result=new List<string>();
            var seen=new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach(var tag in SplitTags(original)){
                if(remove.Contains(tag))continue;
                if(askedRemove&&askedArtist&&LooksLikeArtist(tag))continue;
                if(seen.Add(tag)) result.Add(tag);
            }
            foreach(var tag in add) if(seen.Add(tag)) result.Add(tag);
            if(result.Count==0) return "";
            return string.Join(", ", result);
        }
    internal static IEnumerable<string> SplitTags(string? s){
            if(string.IsNullOrWhiteSpace(s)) yield break;
            foreach(var part in s.Split(',')){
                var t=part.Trim().Trim('"', '“', '”');
                if(t.Length==0||t.Equals("NONE",StringComparison.OrdinalIgnoreCase)) continue;
                yield return t;
            }
        }
    internal static bool IsGarbageTag(string tag){
            if(tag.Length<2||tag.Length>60) return true;
            if(tag.Count(c=>c=='_')>=4) return true;
            if(Regex.IsMatch(tag,@"(?i)danbooru_tags|zenless_zone_zero_futanari")) return true;
            if(Regex.IsMatch(tag,@"(?i)^(je veux|améliore|ameliore|change|ajoute|modifie|supprime)\b")) return true;
            var parts=tag.Split(new[]{' ','_'},StringSplitOptions.RemoveEmptyEntries);
            if(parts.Length>=2&&parts[0].Equals(parts[^1],StringComparison.OrdinalIgnoreCase)) return true;
            if(Regex.IsMatch(tag,@"(?i)(seduction|allure|sensual_sensual|passionate_passion|beautiful_person|stunning_woman|exotic_skin|sensual_look|voluptuous_figure|seductive_pose|elegant_dress|confident_attitude|flirtatious_expression|captivating_eyes|passionate_kiss|intimate_touch|romantic_connection)")) return true;
            return false;
        }
    internal static bool LooksLikeArtist(string tag){
            if(tag.Contains("::")||tag.Contains(' ')) return false;
            if(Regex.IsMatch(tag,@"(?i)(hair|eyes|ass|breast|thigh|bikini|swimsuit|blush|skin|pose|looking|hand|grabbing|curvy)")) return false;
            return tag.Length>=4&&!tag.Contains('_');
        }
    internal static string CleanModelAnswer(string? raw, string? request=null)
        {
            if(string.IsNullOrWhiteSpace(raw))return "";
            string s=raw.Trim();
            s=Regex.Replace(s,"```[a-zA-Z]*","").Replace("```","").Trim();
            if(!string.IsNullOrWhiteSpace(request)){
                string req=request.Trim();
                if(s.StartsWith(req,StringComparison.OrdinalIgnoreCase))s=s[req.Length..].TrimStart(' ',',',':','-');
                s=s.Replace(req,"").Trim();
            }
            s=Regex.Replace(s,@"(?im)\s*Tags\s*:\s*#.*$","");
            s=Regex.Replace(s,@"#\w+","");
            var lines=s.Split(new[]{'\r','\n'},StringSplitOptions.RemoveEmptyEntries|StringSplitOptions.TrimEntries);
            var kept=new List<string>();
            foreach(var line in lines){
                if(Regex.IsMatch(line,@"(?i)^(REQUEST|ORIGINAL FIELD|CHAMPS ACTUELS|EXTRAITS WEB|DEMANDE|CHAMP\s+\d+|EDIT\s+\d+|Here is|Voici)\b"))continue;
                if(Regex.IsMatch(line,@"(?i)^(je veux|améliore|ameliore|change|ajoute|modifie)\b"))continue;
                kept.Add(line);
            }
            s=string.Join(", ",kept).Trim();
            s=Regex.Replace(s,@"\s*,\s*",", ");
            s=Regex.Replace(s,@",\s*,+",",");
            return s.Trim(' ', ',');
        }
    internal static string Limit(string? s, int max) => string.IsNullOrEmpty(s) ? "" : s.Length <= max ? s : s[..max];
}
