package fr.naibridge.app

/**
 * Clothing edits for the assistant. Same logic as NAIBridge-Linux/ClothingLogic.cs and the
 * shared cases in tests/clothing-cases.json: keep all three in sync.
 *
 * Rules (v2, after android-1011 was too aggressive):
 *  - Questions ("que penses-tu de sa tenue ?", "porte-t-elle un chapeau ?") and "garde sa tenue…" never edit clothing.
 *  - A whole-outfit replacement only for clear requests: "change de tenue/vêtement(s)", "habille-la en X",
 *    "mets-lui <main garment>", "wear / put her in X", "déshabille-la".
 *  - Changing one garment ("change le chapeau en casquette", "mets-lui des bas noirs") replaces only that slot.
 *  - "change la couleur de sa robe en bleu" only recolours the dress.
 *  - Never fills in Danbooru/default tags; never removes negative weights (-1::x::) or action tags (shirt lift…).
 * Kept free of Android APIs (JVM unit tests).
 */
object Clothing {
    enum class Mode { NONE, OUTFIT, ITEM, RECOLOR }

    data class Plan(val mode: Mode, val add: List<String> = emptyList(), val slots: Set<String> = emptySet(), val color: String? = null, val noun: String? = null)

    private fun ci(p: String) = PromptTools.compile(p, true)

    // ---------- vocabulary ----------
    private const val EN_COLORS = "red|blue|black|white|green|yellow|pink|purple|orange|grey|gray|brown|gold|silver|beige|navy|cyan|aqua"

    /** Slot → Danbooru words. Order matters: first match wins ("nurse cap" is headwear, not the nurse outfit). */
    private val SLOTS: List<Pair<String, Regex>> = listOf(
        "nudity" to "nude|naked|topless|bottomless|completely nude",
        "headwear" to "hat|hats|cap|caps|beret|headdress|helmet|hood|bonnet|headwear|hairband|veil",
        "hands" to "gloves|glove|mittens",
        "neck" to "scarf|necktie|bowtie|bow tie|choker|ascot|neckerchief",
        "footwear" to "shoes|shoe|boots|boot|high heels|heels|sneakers|sandals|loafers|slippers|footwear|pumps",
        "legwear" to "stockings|thighhighs|thigh highs|pantyhose|kneehighs|kneehigh|socks|legwear|fishnets|leg warmers|garter straps|garters|garter",
        "underwear" to "bra|bras|panties|lingerie|underwear|thong|g-string|babydoll|negligee|garter belt|corset|bustier|bikini briefs",
        "swim" to "bikini|bikinis|swimsuit|swimsuits|swimwear|one-piece swimsuit|school swimsuit",
        "dress" to "dress|dresses|gown|sundress|qipao|cheongsam|china dress|robe|wedding dress|evening gown",
        "outer" to "jacket|coat|labcoat|lab coat|blazer|vest|cape|cloak|capelet|poncho|parka|raincoat",
        "bottom" to "skirt|skirts|miniskirt|pants|trousers|jeans|shorts|hotpants|leggings|bloomers",
        "top" to "shirt|shirts|t-shirt|tshirt|blouse|crop top|tube top|tank top|halter top|camisole|sweater|cardigan|hoodie|jersey|turtleneck",
        "fullbody" to "outfit|outfits|uniform|uniforms|costume|cosplay|attire|clothes|clothing|garment|kimono|yukata|hakama|hanbok|sari|sarong|apron|maid|nurse|serafuku|sailor collar|armor|armour|bikini armor|bodysuit|bodystocking|catsuit|leotard|suit|tuxedo|tracksuit|pajamas|pyjamas|nightgown|nightie|latex|sportswear|fully clothed|habit",
    ).map { (slot, words) -> slot to ci("(?<![\\p{L}-])(?:$words)(?![\\p{L}])") }

    private val PLAIN_TOP = ci("^(?:(?:$EN_COLORS|lace|silk|leather|white|black) )?tops?$")
    private val WEAR_SUFFIX = ci("^\\p{L}+wear$")
    private val MAIN = setOf("nudity", "underwear", "swim", "dress", "bottom", "top", "fullbody")

    /** Tags that mention a garment but describe an action/pose: never removed. */
    private val ACTION = ci("(?<![\\p{L}])(?:lift|lifted|lifting|pull|pulled|pulling|removed|removing|aside|tug|tugging|adjusting|grab|grabbing|holding|biting|together|over mouth|over face|peek|peeking|taking off|undressing|in mouth|on head|around neck|down|partially)(?![\\p{L}])")

    private val weightPrefix = Regex("^\\s*-?\\d*\\.?\\d+::")
    private val negativeWeight = Regex("^\\s*-\\d*\\.?\\d+::")

    /** Tag without weights or brackets: "{{nurse outfit}}" → "nurse outfit", "(sailor collar:1.2)" → "sailor collar". */
    fun core(tag: String): String {
        var t = weightPrefix.replace(tag.trim(), "")
        t = t.removeSuffix("::")
        t = t.trim('{', '}', '[', ']', ' ', '"')
        if (t.startsWith("(") && t.endsWith(")")) t = t.substring(1, t.length - 1)
        t = Regex(":\\s*-?\\d*\\.?\\d+$").replace(t, "")
        return t.trim()
    }

    /** Clothing slot of a tag, or null when it is not clothing (or is an action / qualified name). */
    fun slotOf(tag: String): String? {
        val c = core(tag)
        if (c.isEmpty() || ACTION.containsMatchIn(c)) return null
        if (c.contains('(')) return null // "cape (geography)", "makima (chainsaw man)"
        if (c.contains(':') && !c.contains("::")) return null // "artist:wlop", "character:…"
        for ((slot, rx) in SLOTS) if (rx.containsMatchIn(c)) return slot
        if (PLAIN_TOP.matches(c)) return "top"
        if (WEAR_SUFFIX.matches(c)) return "fullbody"
        return null
    }

    fun isClothing(tag: String): Boolean = slotOf(tag) != null

    // ---------- French → Danbooru ----------
    private val FR_ITEMS: List<Pair<String, String>> = listOf(
        "robe de mariée|robe de mariee" to "wedding dress", "robe de soirée|robe de soiree" to "evening gown",
        "maillot de bain une pièce|maillot une pièce|maillot une piece" to "one-piece swimsuit", "maillot de bain|maillot" to "swimsuit",
        "uniforme scolaire|uniforme d'écolière|uniforme d'ecoliere|uniforme d’écolière" to "school uniform",
        "tenue de sport|survêtement|survetement" to "sportswear",
        "tenue d'infirmière|tenue d'infirmiere|tenue d’infirmière|infirmière|infirmiere" to "nurse",
        "tenue de soubrette|tenue de servante|soubrette|servante|tenue de maid" to "maid",
        "soutien-gorge|soutien gorge" to "bra", "bas résille|bas resille" to "fishnet thighhighs",
        "minijupe|mini-jupe|mini jupe" to "miniskirt",
        "robe" to "dress", "jupe" to "skirt", "chemisier" to "blouse", "chemise" to "shirt", "t-shirt|tee-shirt|tshirt" to "t-shirt",
        "débardeur|debardeur" to "tank top", "pull-over|pull" to "sweater", "sweat à capuche|sweat a capuche|sweat" to "hoodie",
        "(?<=(?:un|le|son|ce|mon|ton|des|ses|les|petit) )haut" to "top", "veste" to "jacket", "blouson" to "jacket", "manteau" to "coat", "pantalon" to "pants", "jean" to "jeans",
        "short" to "shorts", "legging" to "leggings", "bikini" to "bikini", "lingerie" to "lingerie", "culotte" to "panties",
        "string" to "thong", "collants|collant" to "pantyhose", "chaussettes" to "socks", "chaussures" to "shoes",
        "cuissardes" to "thigh boots", "bottes" to "boots", "talons hauts|talons" to "high heels", "gants" to "gloves",
        "chapeau" to "hat", "casquette" to "baseball cap", "béret|beret" to "beret", "kimono" to "kimono", "yukata" to "yukata",
        "uniforme" to "uniform", "armure" to "armor", "combinaison" to "bodysuit", "justaucorps" to "leotard", "pyjama" to "pajamas",
        "nuisette" to "nightgown", "tablier" to "apron", "corset" to "corset", "cape" to "cape", "tailleur" to "suit",
        "écharpe|echarpe" to "scarf", "cravate" to "necktie",
        "(?<=(?:des|les|ses|mes|tes|de|en|aux) )bas" to "thighhighs",
    )
    private val FR_COLORS: List<Pair<String, String>> = listOf(
        "rouges?" to "red", "bleue?s?" to "blue", "noire?s?" to "black", "blanche?s?|blancs?" to "white", "verte?s?" to "green",
        "jaunes?" to "yellow", "roses?" to "pink", "violette?s?|violets?" to "purple", "oranges?" to "orange", "grise?s?" to "grey",
        "marrons?|brune?s?" to "brown", "dorée?s?|doree?s?" to "gold", "argentée?s?|argentee?s?" to "silver", "beiges?" to "beige",
        "red" to "red", "blue" to "blue", "black" to "black", "white" to "white", "green" to "green", "yellow" to "yellow",
        "pink" to "pink", "purple" to "purple", "grey|gray" to "grey", "brown" to "brown", "gold" to "gold", "silver" to "silver",
    )
    private val COLOR_ALT = FR_COLORS.joinToString("|") { it.first }
    private val MATERIALS = listOf("cuir|leather" to "leather", "dentelle|lace" to "lace", "soie|silk" to "silk", "latex" to "latex", "satin" to "satin")
    private val FILLERS = setOf("her", "his", "their", "a", "an", "the", "some", "new", "une", "un", "des", "de", "du", "la", "le", "les", "en", "son", "sa", "ses",
        "leur", "leurs", "in", "into", "to", "with", "wear", "wearing", "put", "on", "give", "cute", "sexy", "nouvelle", "nouveau", "make", "change", "replace")
    private val GENERIC_EN = setOf("clothes", "clothing", "outfit", "outfits", "costume", "attire", "habit", "garment", "uniform")

    private fun colorEn(word: String): String? = FR_COLORS.firstOrNull { ci("^(?:${it.first})$").matches(word) }?.second

    private val SINGULAR = setOf("bikini", "skirt", "shirt", "swimsuit", "uniform", "outfit", "hat", "cap", "bra", "kimono", "apron", "jacket", "coat",
        "corset", "top", "hoodie", "sweater", "blouse", "gown", "cape", "choker", "scarf", "yukata", "leotard", "bodysuit", "costume", "suit")

    private fun singular(phrase: String): String {
        if (phrase.endsWith("dresses")) return phrase.removeSuffix("es")
        val last = phrase.substringAfterLast(' ')
        if (last.endsWith("s") && last.dropLast(1) in SINGULAR) return phrase.dropLast(1)
        return phrase
    }

    data class Item(val tag: String, val slot: String, val start: Int, val end: Int)

    private fun decorate(text: String, start: Int, end: Int, base: String): String {
        var color: String? = null
        var material: String? = null
        var length: String? = null
        // Up to three words after the noun (French adjectives follow the noun).
        val after = text.substring(minOf(text.length, end + 1))
        val words = Regex("^(?:\\s+(?:très|tres|assez|bien|en|de|d'|d’)?\\s*([\\p{L}’'-]+)){1,3}").find(after)?.value.orEmpty()
        for (w in Regex("[\\p{L}’'-]+").findAll(words).map { it.value }) {
            if (color == null) colorEn(w)?.let { color = it; continue }
            if (material == null) MATERIALS.firstOrNull { ci("^(?:${it.first})$").matches(w) }?.let { material = it.second; continue }
            if (length == null && ci("^courte?s?$").matches(w)) { length = "short"; continue }
            if (length == null && ci("^longue?s?$").matches(w)) { length = "long"; continue }
            if (ci("^(?:et|and|avec|with|pour|for|ou|or|sur|on)$").matches(w)) break
        }
        // English / prefixed colour ("une red dress", "black thighhighs").
        if (color == null) ci("(?<![\\p{L}])($COLOR_ALT)\\s+$").find(text.substring(0, start))?.let { color = colorEn(it.groupValues[1]) }
        var noun = base
        if (length == "short" && noun == "skirt") { noun = "miniskirt"; length = null }
        return listOfNotNull(color, material, length?.takeIf { noun in setOf("dress", "skirt", "coat", "hair") || noun.endsWith("dress") }, noun).joinToString(" ")
    }

    /** Garments named in [text] (French and English), with colour/material, in order. */
    fun items(text: String): List<Item> {
        val out = mutableListOf<Item>()
        val taken = BooleanArray(text.length + 1)
        for ((fr, en) in FR_ITEMS) {
            for (m in ci("(?<![\\p{L}-])(?:$fr)(?![\\p{L}-])").findAll(text)) {
                if (m.range.any { taken[it] }) continue
                m.range.forEach { taken[it] = true }
                val tag = decorate(text, m.range.first, m.range.last, en)
                out += Item(tag, slotOf(tag) ?: slotOf(en) ?: "fullbody", m.range.first, m.range.last)
            }
        }
        // English words, token by token: optional colour, then a two-word garment ("school uniform") or one word.
        val words = Regex("[\\p{L}-]+").findAll(text).filter { m -> m.range.none { taken[it] } }.toList()
        var pendingColor: String? = null
        var pendingStart = -1
        var i = 0
        while (i < words.size) {
            val w = words[i].value.lowercase()
            val adjacent = i + 1 < words.size && text.substring(words[i].range.last + 1, words[i + 1].range.first).isBlank()
            if (ci("^(?:$EN_COLORS)$").matches(w)) { pendingColor = colorEn(w); pendingStart = words[i].range.first; i++; continue }
            if (w in FILLERS) { i++; continue }
            var phrase: String? = null
            var last = i
            if (adjacent) {
                val next = words[i + 1].value.lowercase()
                val two = "$w $next"
                if (next !in FILLERS && slotOf(two) != null && (slotOf(next) != null || slotOf(w) == null)) { phrase = two; last = i + 1 }
            }
            if (phrase == null && slotOf(w) != null) phrase = w
            if (phrase != null) phrase = singular(phrase)
            if (phrase != null && phrase !in GENERIC_EN) {
                val color = pendingColor
                val tag = if (color != null && !phrase.startsWith("$color ")) "$color $phrase" else phrase
                val start = if (color != null) pendingStart else words[i].range.first
                out += Item(tag, slotOf(tag) ?: slotOf(phrase)!!, start, words[last].range.last)
            }
            pendingColor = null
            i = last + 1
        }
        return out.sortedBy { it.start }.distinctBy { core(it.tag).lowercase() }
    }

    // ---------- understanding the request ----------
    private val POLITE = ci("^\\s*(?:est-ce que |est ce que )?(?:tu peux|tu pourrais|peux-tu|pourrais-tu|can you|could you|please|stp|svp|s'il te pla[iî]t|s’il te pla[iî]t)\\s*,?\\s*")
    private val QUESTION = ci("^\\s*(?:que|qu['’]|quoi|quel|quelle|quels|quelles|est-ce|est ce|décri|decri|explique|analyse|pourquoi|comment|combien|what|which|why|how|describe|explain|is she|is he|does she|does he|do you)(?![\\p{L}])|(?<![\\p{L}])\\p{L}+-t-(?:elle|il|on)(?![\\p{L}])|(?<![\\p{L}])porte-(?:elle|il)(?![\\p{L}])")
    private val KEEP = ci("(?<![\\p{L}])(?:garde|gardes|garder|conserve|keep)(?![\\p{L}])|ne change pas|sans changer")
    private val UNDRESS = ci("déshabill|deshabill|undress|(?:mets|met|rends|laisse|fais)[- ]+(?:la|le|les)[- ]+(?:toute?s?[- ]+)?(?:nue?s?|naked|nude)(?![\\p{L}])|(?:make|leave) (?:her|him|them) (?:naked|nude)|(?<![\\p{L}])toute nue(?![\\p{L}])|enl[eè]ve (?:tous )?(?:ses|les) v[eê]tements|remove (?:all )?(?:her|his|their) clothes")
    private val DRESS = ci(
        "(?<![\\p{L}])(?:mets|met|mettez)[- ]+(?:lui|leur|la|le|les)(?![\\p{L}])|(?:lui|leur) (?:mettre|mets|met|donner|enfiler|faire porter)(?![\\p{L}])|" +
            "habill|déguis|deguis|(?<![\\p{L}])enfile|donne[- ]+(?:lui|leur)(?![\\p{L}])|fais[- ]+(?:la|le|les)[- ]+porter|qu['’](?:elle|il) porte|" +
            "(?<![\\p{L}])wear(?![\\p{L}])|put (?:her|him|them) in|dress (?:her|him|them)|give (?:her|him|them)|en tenue de",
    )
    private val CHANGE = ci("(?<![\\p{L}])(?:chang\\p{L}*|remplac\\p{L}*|modifi\\p{L}*|replace\\p{L}*|switch|swap|autre|nouvelle|nouveau|différent\\p{L}*|different)(?![\\p{L}])")
    private val GENERIC = ci("v[eê]tements?|(?<![\\p{L}])habits?(?![\\p{L}])|fringues?|(?<![\\p{L}])tenues?(?![\\p{L}])|outfits?|clothes|clothing|(?<![\\p{L}])look(?![\\p{L}])")
    private val RECOLOR_WORD = ci("couleur|colou?r|recolor|teins|teindre|dye")
    private val REMOVE_VERB = ci("^\\s*(?:enl[eè]ve|retire|supprime|vire|[ôo]te|remove|take off|delete|sans|without)(?![\\p{L}])")
    private val REPLACE_SPLIT = ci("(?<![\\p{L}])(?:remplac\\p{L}*|chang\\p{L}*|replace\\p{L}*|swap|switch|transform\\p{L}*|modifi\\p{L}*)(?![\\p{L}])(.*?)(?<![\\p{L}])(?:par|pour|into|with|for|contre|to|en)(?![\\p{L}])(.+)$")
    private val CLAUSE = Regex("\\s*(?:[,;]|(?<![\\p{L}])(?:et|and|puis|then|mais|but)(?![\\p{L}]))\\s*", RegexOption.IGNORE_CASE)

    fun plan(request: String): Plan {
        var r = request.trim()
        if (r.isEmpty()) return Plan(Mode.NONE)
        r = POLITE.replace(r, "")
        if (QUESTION.containsMatchIn(r) || KEEP.containsMatchIn(r)) return Plan(Mode.NONE)
        if (UNDRESS.containsMatchIn(r)) return Plan(Mode.OUTFIT, listOf("nude"))

        // Clauses: "enlève la jupe et mets-lui un short" → removal clause + dressing clause.
        val removed = mutableListOf<Item>()
        val wanted = mutableListOf<Item>()
        var removing = false
        for (clause in r.split(CLAUSE).filter { it.isNotBlank() }) {
            if (REMOVE_VERB.containsMatchIn(clause)) removing = true
            else if (DRESS.containsMatchIn(clause) || CHANGE.containsMatchIn(clause) || ci("ajout|add").containsMatchIn(clause)) removing = false
            (if (removing) removed else wanted) += items(clause)
        }
        val removedCores = removed.map { core(it.tag).lowercase() }.toSet()
        fun adds(list: List<Item>) = list.filter { core(it.tag).lowercase() !in removedCores }

        // Recolour one garment: "change la couleur de sa robe en bleu".
        if (RECOLOR_WORD.containsMatchIn(r) && wanted.isNotEmpty()) {
            val color = ci("(?<![\\p{L}])($COLOR_ALT)(?![\\p{L}])").findAll(r).lastOrNull()?.groupValues?.get(1)?.let(::colorEn)
            if (color != null) {
                val noun = wanted.first().tag.split(' ').last()
                return Plan(Mode.RECOLOR, color = color, noun = noun, slots = setOf(wanted.first().slot))
            }
        }

        // "change/remplace X par|en|pour Y".
        REPLACE_SPLIT.find(r)?.let { m ->
            val source = m.groupValues[1]
            val target = m.groupValues[2]
            val targetItems = adds(items(target))
            val sourceItems = items(source)
            if (targetItems.isEmpty()) {
                // "change sa robe en bleu" → recolour.
                val color = ci("^\\s*(?:du |de |en )?($COLOR_ALT)(?![\\p{L}])").find(target)?.groupValues?.get(1)?.let(::colorEn)
                if (color != null && sourceItems.isNotEmpty()) {
                    return Plan(Mode.RECOLOR, color = color, noun = sourceItems.first().tag.split(' ').last(), slots = setOf(sourceItems.first().slot))
                }
            } else if (GENERIC.containsMatchIn(source) || sourceItems.isEmpty()) {
                return Plan(Mode.OUTFIT, targetItems.map { it.tag })
            } else {
                return Plan(Mode.ITEM, targetItems.map { it.tag }, (sourceItems + targetItems).map { it.slot }.toSet())
            }
        }

        val wantedAdds = adds(wanted)
        // "mets-lui une robe rouge", "habille-la en maid", "make her wear a kimono".
        if (DRESS.containsMatchIn(r) && wantedAdds.isNotEmpty()) {
            return if (wantedAdds.any { it.slot in MAIN }) Plan(Mode.OUTFIT, wantedAdds.map { it.tag })
            else Plan(Mode.ITEM, wantedAdds.map { it.tag }, wantedAdds.map { it.slot }.toSet() + removed.map { it.slot })
        }
        // "change de vêtement", "change sa tenue", "change son outfit".
        if (GENERIC.containsMatchIn(r) && CHANGE.containsMatchIn(r)) return Plan(Mode.OUTFIT, wantedAdds.map { it.tag })
        return Plan(Mode.NONE)
    }

    fun isChange(request: String): Boolean = plan(request).mode != Mode.NONE

    /** New clothing tags asked for ("mets-lui une robe rouge" → ["red dress"]). */
    fun requestedTags(request: String): List<String> = plan(request).add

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

    private val weightedGroup = Regex("^(\\s*-?\\d*\\.?\\d+::)([\\s\\S]*?)(::)?\\s*$")
    private val bracketGroup = Regex("^([{\\[(]+)([\\s\\S]*?)([}\\])]+)$")

    /** Applies [f] to every leaf tag (groups opened); f returns the new leaf or null to drop it. Negative weights are never touched. */
    private fun mapUnit(unit: String, f: (String) -> String?): String? {
        if (negativeWeight.containsMatchIn(unit)) return unit
        val w = weightedGroup.find(unit)
        if (w != null && w.groupValues[2].contains(',')) {
            val inner = units(w.groupValues[2]).mapNotNull { mapUnit(it, f) }
            return if (inner.isEmpty()) null else w.groupValues[1] + inner.joinToString(", ") + "::"
        }
        val b = bracketGroup.find(unit.trim())
        if (b != null && b.groupValues[2].contains(',')) {
            val inner = units(b.groupValues[2]).mapNotNull { mapUnit(it, f) }
            return if (inner.isEmpty()) null else b.groupValues[1] + inner.joinToString(", ") + b.groupValues[3]
        }
        return f(unit)
    }

    private fun mapAll(prompt: String, f: (String) -> String?): List<String> = units(prompt).mapNotNull { mapUnit(it, f) }

    /** All leaf tags, weighted / bracketed groups opened (negative weights excluded). */
    fun leafTags(prompt: String): List<String> {
        val out = mutableListOf<String>()
        mapAll(prompt) { out += it; it }
        return out
    }

    fun removeClothing(prompt: String): List<String> = mapAll(prompt) { if (isClothing(it)) null else it }

    private fun join(base: List<String>, add: List<String>): String {
        val seen = base.flatMap { leafTags(it) }.map { core(it).lowercase() }.toMutableSet()
        val out = base.toMutableList()
        for (t in add) if (t.isNotBlank() && seen.add(core(t).lowercase())) out += t.trim()
        return out.joinToString(", ")
    }

    private fun recolor(prompt: String, plan: Plan): String {
        val color = plan.color ?: return prompt
        val noun = plan.noun ?: return prompt
        var changed = false
        val nounRx = ci("(?<![\\p{L}])${Regex.escape(noun)}")
        val colorRx = ci("(?<![\\p{L}])(?:$EN_COLORS)\\s+(?=(?:[\\p{L}-]+\\s+)?${Regex.escape(noun)})")
        val out = mapAll(prompt) { leaf ->
            if (slotOf(leaf) != null && nounRx.containsMatchIn(core(leaf)) && !ACTION.containsMatchIn(core(leaf))) {
                changed = true
                val stripped = colorRx.replace(leaf, "")
                nounRx.replaceFirst(stripped, "$color $noun").replace(Regex("(?i)\\b${Regex.escape(color)} ${Regex.escape(color)}\\b"), color)
            } else leaf
        }
        return if (changed) out.joinToString(", ") else join(out, listOf("$color $noun"))
    }

    /**
     * Deterministic edit for clothing requests. [modelAdds] (tags from the model's ADD line) are used only
     * when a whole-outfit change names no garment. Returns null when this is not a clothing edit or nothing is certain.
     */
    fun change(original: String, request: String, modelAdds: List<String> = emptyList()): String? {
        val p = plan(request)
        return when (p.mode) {
            Mode.NONE -> null
            Mode.RECOLOR -> recolor(original, p).takeIf { it != original }
            Mode.ITEM -> join(mapAll(original) { if (slotOf(it) in p.slots) null else it }, p.add)
            Mode.OUTFIT -> {
                val old = leafTags(original).filter { isClothing(it) }.map { core(it).lowercase() }.toSet()
                val add = p.add.ifEmpty { modelAdds.filter { isClothing(it) && it.length <= 40 && core(it).lowercase() !in old }.distinctBy { core(it).lowercase() }.take(4) }
                if (add.isEmpty()) null else {
                    val keep = add.map { core(it).lowercase() }.toSet()
                    join(mapAll(original) { if (isClothing(it) && core(it).lowercase() !in keep) null else it }, add)
                }
            }
        }
    }

    /**
     * Safety net on a model proposal: for a clear clothing request, old garments that the request replaces
     * must not survive next to the new ones. Never removes a garment the request asked for.
     */
    fun enforce(original: String, proposed: String, request: String): String {
        if (proposed.isBlank()) return proposed
        val p = plan(request)
        val requested = p.add.map { core(it).lowercase() }.toSet()
        return when (p.mode) {
            Mode.NONE -> proposed
            Mode.RECOLOR -> recolor(proposed, p)
            Mode.ITEM -> {
                val old = leafTags(original).filter { slotOf(it) in p.slots }.map { core(it).lowercase() }.toSet() - requested
                join(mapAll(proposed) { if (core(it).lowercase() in old) null else it }, p.add)
            }
            Mode.OUTFIT -> {
                val old = leafTags(original).filter { isClothing(it) }.map { core(it).lowercase() }.toSet() - requested
                val newClothing = leafTags(proposed).filter { isClothing(it) && core(it).lowercase() !in old }
                if (p.add.isEmpty() && newClothing.isEmpty()) proposed
                else join(mapAll(proposed) { if (core(it).lowercase() in old) null else it }, p.add)
            }
        }
    }
}
