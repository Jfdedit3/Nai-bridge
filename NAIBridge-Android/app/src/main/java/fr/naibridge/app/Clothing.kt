package fr.naibridge.app

/**
 * Clothing-change logic shared by the edit flow and the chat proposals.
 * A request such as "mets-lui une robe rouge" must REPLACE the outfit: every existing
 * clothing tag (including weighted forms like {nurse outfit}, [..], 1.2::nurse outfit::)
 * is removed before the new clothing tags are added. Kept free of Android APIs (JVM tests).
 * Same logic as NAIBridge-Linux/OllamaLogic.cs (Clothing* methods): keep both in sync.
 */
object Clothing {
    private fun ci(p: String) = PromptTools.compile(p, true)

    private const val EN_ITEMS =
        "outfit|uniform|costume|cosplay|attire|clothes|clothing|garment|dress|gown|sundress|skirt|miniskirt|shirt|t-shirt|tshirt|blouse|" +
        "crop top|tube top|tank top|halter top|camisole|sweater|cardigan|hoodie|jacket|coat|blazer|vest|suit|tuxedo|tracksuit|jersey|" +
        "pants|trousers|jeans|shorts|hotpants|leggings|bikini|swimsuit|one-piece swimsuit|school swimsuit|lingerie|bra|panties|underwear|" +
        "thong|g-string|babydoll|negligee|nightgown|nightie|pajamas|pyjamas|corset|bustier|garter|garters|garter belt|garter straps|stockings|" +
        "thighhighs|thigh highs|pantyhose|kneehighs|socks|legwear|leotard|bodysuit|bodystocking|catsuit|fishnets|kimono|yukata|hakama|" +
        "qipao|cheongsam|china dress|hanbok|sari|sarong|apron|maid|maid headdress|nurse|nurse cap|serafuku|sailor collar|buruma|armor|armour|bikini armor|" +
        "cape|cloak|robe|habit|shoes|boots|thigh boots|high heels|heels|sneakers|sandals|loafers|slippers|hat|cap|beret|witch hat|" +
        "gloves|elbow gloves|scarf|necktie|bowtie|bow tie|choker|wedding dress|evening gown|latex|nude|naked|topless|bottomless|fully clothed"

    /** Danbooru clothing tag (EN), optionally weighted / coloured ("white thighhighs", "1.2::nurse outfit::"). */
    private val EN_RX = ci("\\b(?:$EN_ITEMS)(?:e?s)?\\b|[\\p{L}]+wear\\b")

    // French words → Danbooru tags. Longest phrases first.
    private val FR_ITEMS: List<Pair<String, String>> = listOf(
        "robe de mariée|robe de mariee" to "wedding dress", "robe de soirée|robe de soiree" to "evening gown",
        "maillot de bain une pièce|maillot une pièce" to "one-piece swimsuit", "maillot de bain|maillot" to "swimsuit",
        "uniforme scolaire|uniforme d'écolière|uniforme d'ecoliere" to "school uniform", "tenue de sport|survêtement|survetement" to "sportswear",
        "tenue d'infirmière|tenue d'infirmiere|infirmière|infirmiere" to "nurse", "tenue de soubrette|soubrette|tenue de servante|servante" to "maid",
        "soutien-gorge|soutien gorge" to "bra", "bas résille|bas resille" to "fishnet thighhighs", "minijupe|mini-jupe|mini jupe" to "miniskirt",
        "robe" to "dress", "jupe" to "skirt", "chemisier" to "blouse", "chemise" to "shirt", "t-shirt|tee-shirt" to "t-shirt",
        "débardeur|debardeur" to "tank top", "pull|pull-over" to "sweater", "sweat à capuche|sweat a capuche|sweat" to "hoodie",
        "veste" to "jacket", "manteau" to "coat", "pantalon" to "pants", "jean" to "jeans", "short" to "shorts", "legging" to "leggings",
        "bikini" to "bikini", "lingerie" to "lingerie", "culotte" to "panties", "string" to "thong", "collants|collant" to "pantyhose",
        "chaussettes" to "socks", "chaussures" to "shoes", "bottes|cuissardes" to "boots", "talons hauts|talons" to "high heels",
        "gants" to "gloves", "chapeau" to "hat", "casquette" to "baseball cap", "kimono" to "kimono", "yukata" to "yukata",
        "uniforme" to "uniform", "armure" to "armor", "combinaison" to "bodysuit", "justaucorps" to "leotard", "pyjama" to "pajamas",
        "nuisette" to "nightgown", "tablier" to "apron", "corset" to "corset", "cape" to "cape", "tailleur" to "suit",
        "écharpe|echarpe" to "scarf", "cravate" to "necktie", "nue|nu|toute nue|déshabillée|deshabillee" to "nude",
    )

    private val COLORS: List<Pair<String, String>> = listOf(
        "rouges?" to "red", "bleue?s?" to "blue", "noire?s?" to "black", "blanche?s?|blancs?" to "white", "verte?s?" to "green",
        "jaunes?" to "yellow", "roses?" to "pink", "violette?s?" to "purple", "oranges?" to "orange", "grise?s?" to "grey",
        "marrons?|brune?s?" to "brown", "dorée?s?|doree?s?" to "gold", "argentée?s?|argentee?s?" to "silver", "beiges?" to "beige",
        "red" to "red", "blue" to "blue", "black" to "black", "white" to "white", "green" to "green", "yellow" to "yellow",
        "pink" to "pink", "purple" to "purple", "grey|gray" to "grey", "brown" to "brown", "gold" to "gold", "silver" to "silver",
    )
    private val COLOR_ALT = COLORS.joinToString("|") { it.first }

    private val CHANGE_VERB = ci(
        "chang|remplac|modifi|\\bmets?\\b|\\bmet-|\\bmets-|mettre|habill|déguis|deguis|\\bporte|enfile|\\btenue\\b|\\bautre\\b|" +
            "\\bwear|put (?:her|him|them) in|put on|dress (?:her|him|them)|switch|swap|replace|change|give (?:her|him|them)|en tenue de",
    )
    private val CLOTHING_TOPIC = ci("vêtement|vetement|habit|fringue|tenue|outfit|clothes|clothing|costume|\\blook\\b")
    private val UNDRESS = ci("déshabill|deshabill|\\btoute nue\\b|\\bnue\\b|\\bnaked\\b|\\bnude\\b")
    private val REMOVE_ONLY = ci("^\\s*(?:enlève|enleve|retire|supprime|vire|remove|delete)\\b")

    private val weightPrefix = Regex("^\\s*-?\\d*\\.?\\d+::")

    /** Tag without weights or brackets: "{{nurse outfit}}" → "nurse outfit". */
    fun core(tag: String): String {
        var t = tag.trim()
        t = weightPrefix.replace(t, "")
        t = t.removeSuffix("::")
        t = t.trim('{', '}', '[', ']', '(', ')', ' ', '"')
        t = Regex(":\\s*-?\\d*\\.?\\d+$").replace(t, "") // (tag:1.2) style
        return t.trim()
    }

    fun isClothing(tag: String): Boolean {
        val c = core(tag)
        if (c.isEmpty()) return false
        return EN_RX.containsMatchIn(c)
    }

    private fun frenchItems(request: String): List<Pair<IntRange, String>> {
        val out = mutableListOf<Pair<IntRange, String>>()
        val taken = BooleanArray(request.length + 1)
        for ((fr, en) in FR_ITEMS) {
            for (m in ci("(?<![\\p{L}])(?:$fr)(?![\\p{L}])").findAll(request)) {
                if (m.range.any { taken[it] }) continue
                m.range.forEach { taken[it] = true }
                out += m.range to en
            }
        }
        return out.sortedBy { it.first.first }
    }

    private fun colorNear(request: String, range: IntRange): String? {
        val after = request.substring(minOf(request.length, range.last + 1))
        ci("^\\s+(?:(?:très|tres|assez|bien|d'un|d’un)\\s+)?($COLOR_ALT)(?![\\p{L}])").find(after)?.let { return colorEn(it.groupValues[1]) }
        val before = request.substring(0, range.first)
        ci("(?<![\\p{L}])($COLOR_ALT)\\s+$").find(before)?.let { return colorEn(it.groupValues[1]) }
        return null
    }

    private fun colorEn(word: String): String? = COLORS.firstOrNull { ci("^(?:${it.first})$").matches(word) }?.second

    /** New clothing tags asked for in the request ("mets-lui une robe rouge" → ["red dress"]). */
    fun requestedTags(request: String): List<String> {
        // "remplace la tenue d'infirmière par une robe rouge": only the part after "par" is new.
        REPLACE_SPLIT.find(request)?.let { m ->
            val after = rawRequestedTags(m.groupValues[1])
            if (after.isNotEmpty()) return after
        }
        return rawRequestedTags(request)
    }

    private val REPLACE_SPLIT = ci("(?:remplac\\p{L}*|chang\\p{L}*|replace\\p{L}*|swap|switch|transform\\p{L}*)\\b.*?(?<![\\p{L}])(?:par|pour|into|with|for|contre|to|en)(?![\\p{L}])(.+)$")

    private fun rawRequestedTags(request: String): List<String> {
        val tags = LinkedHashSet<String>()
        val french = frenchItems(request)
        for ((range, en) in french) {
            val color = if (en == "nude") null else colorNear(request, range)
            tags += if (color != null) "$color $en" else en
        }
        // English phrases typed directly ("give her a red dress", "school uniform").
        val enPhrase = ci("(?<![\\p{L}])(?:($COLOR_ALT)\\s+)?((?:[\\p{L}-]+\\s+)?(?:$EN_ITEMS))(?:e?s)?(?![\\p{L}])")
        for (m in enPhrase.findAll(request)) {
            if (french.any { (r, _) -> r.first <= m.range.last && m.range.first <= r.last }) continue
            var item = m.groupValues[2].trim().lowercase()
            val first = item.substringBefore(' ')
            // Drop a leading non-clothing word ("her dress" → "dress") but keep compounds ("school uniform").
            if (item.contains(' ') && first in setOf("her", "his", "a", "an", "the", "in", "into", "une", "un", "la", "le", "des", "de", "en", "wear", "wearing", "put", "on", "give")) {
                item = item.substringAfter(' ')
            }
            if (item in setOf("clothes", "clothing", "outfit", "costume", "attire", "habit") ) continue
            if (!EN_RX.containsMatchIn(item)) continue
            val color = m.groupValues[1].takeIf { it.isNotBlank() }?.let(::colorEn)
            val tag = if (color != null) "$color $item" else item
            if (tags.none { it.equals(tag, true) || it.endsWith(" $item", true) }) tags += tag
        }
        return tags.toList()
    }

    /** True when the request asks to change / replace what the character wears. */
    fun isChange(request: String): Boolean {
        if (request.isBlank()) return false
        if (REMOVE_ONLY.containsMatchIn(request) && requestedTags(request).none { it != "nude" } && !UNDRESS.containsMatchIn(request)) return false
        if (UNDRESS.containsMatchIn(request)) return true
        val mentionsClothing = CLOTHING_TOPIC.containsMatchIn(request) || frenchItems(request).isNotEmpty() || EN_RX.containsMatchIn(request)
        return mentionsClothing && CHANGE_VERB.containsMatchIn(request)
    }

    // ---------- prompt splitting that keeps weighted groups intact ----------
    private val groupOpen = Regex("^\\s*-?\\d*\\.?\\d+::")

    /** Top-level comma split; "1.2::a, b::", "{a, b}" and "[a, b]" stay single units. */
    fun units(prompt: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var depth = 0
        var inWeight = false
        var i = 0
        while (i < prompt.length) {
            val c = prompt[i]
            if (c == ':' && i + 1 < prompt.length && prompt[i + 1] == ':') {
                if (inWeight) inWeight = false
                else if (groupOpen.containsMatchIn(sb.toString() + "::")) inWeight = true
                sb.append("::"); i += 2; continue
            }
            when (c) {
                '{', '[', '(' -> depth++
                '}', ']', ')' -> if (depth > 0) depth--
            }
            if (c == ',' && depth == 0 && !inWeight) { out += sb.toString(); sb.clear() } else sb.append(c)
            i++
        }
        out += sb.toString()
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Removes clothing from one unit; returns null if nothing is left. */
    private fun stripUnit(unit: String): String? {
        val w = Regex("^(\\s*-?\\d*\\.?\\d+::)([\\s\\S]*?)(::)?\\s*$").find(unit)
        if (w != null && w.groupValues[2].contains(',')) {
            val inner = units(w.groupValues[2]).mapNotNull(::stripUnit)
            return if (inner.isEmpty()) null else w.groupValues[1] + inner.joinToString(", ") + "::"
        }
        val b = Regex("^([{\\[(]+)([\\s\\S]*?)([}\\])]+)$").find(unit.trim())
        if (b != null && b.groupValues[2].contains(',')) {
            val inner = units(b.groupValues[2]).mapNotNull(::stripUnit)
            return if (inner.isEmpty()) null else b.groupValues[1] + inner.joinToString(", ") + b.groupValues[3]
        }
        return if (isClothing(unit)) null else unit
    }

    fun removeClothing(prompt: String): List<String> = units(prompt).mapNotNull(::stripUnit)

    private fun join(base: List<String>, add: List<String>): String {
        val seen = base.map { core(it).lowercase() }.toMutableSet()
        val out = base.toMutableList()
        for (t in add) if (t.isNotBlank() && seen.add(core(t).lowercase())) out += t.trim()
        return out.joinToString(", ")
    }

    /**
     * Deterministic outfit replacement. [candidates] are extra tags (model ADD line, Danbooru hits)
     * used only when the request itself names no garment. Returns null when nothing usable.
     */
    fun change(original: String, request: String, candidates: List<String> = emptyList()): String? {
        if (!isChange(request)) return null
        var add = requestedTags(request)
        val oldCores = leafTags(original).filter { isClothing(it) }.map { core(it).lowercase() }.toSet()
        if (add.isEmpty()) add = candidates.filter { isClothing(it) && it.length <= 40 && core(it).lowercase() !in oldCores }.distinctBy { core(it).lowercase() }.take(3)
        if (add.isEmpty()) return null
        val kept = removeClothing(original)
        val result = join(kept, add)
        return result.takeIf { it.isNotBlank() }
    }

    /** All leaf tags, weighted / bracketed groups opened. */
    fun leafTags(prompt: String): List<String> = units(prompt).flatMap { u ->
        val w = Regex("^\\s*-?\\d*\\.?\\d+::([\\s\\S]*?)(?:::)?\\s*$").find(u)
        val b = Regex("^[{\\[(]+([\\s\\S]*?)[}\\])]+$").find(u.trim())
        val inner = w?.groupValues?.get(1) ?: b?.groupValues?.get(1)
        if (inner != null && inner.contains(',')) leafTags(inner) else listOf(u)
    }

    /**
     * Safety net for any proposal (model answer, delta, chat EDIT): for a clothing change,
     * the old clothing tags of [original] must not survive next to the new ones.
     */
    fun enforce(original: String, proposed: String, request: String): String {
        if (!isChange(request) || proposed.isBlank()) return proposed
        val oldCores = leafTags(original).filter { isClothing(it) }.map { core(it).lowercase() }.toSet()
        val newClothing = leafTags(proposed).filter { isClothing(it) && core(it).lowercase() !in oldCores }
        val add = (requestedTags(request) + newClothing).distinctBy { core(it).lowercase() }
        if (add.isEmpty()) return proposed
        return join(removeClothing(proposed), add)
    }
}
