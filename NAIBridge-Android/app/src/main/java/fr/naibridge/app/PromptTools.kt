package fr.naibridge.app

/**
 * Pure prompt helpers ported from NAIBridge-Windows-DotNet/OllamaAssistant.cs.
 * Kept free of Android APIs so they can be unit-tested on the JVM.
 */
object PromptTools {
    /**
     * Android compiles java.util.regex with ICU, which rejects the inline `(?U)` flag
     * (PatternSyntaxException at class init → ExceptionInInitializerError → app crash).
     * Use only flags both ICU and the JVM accept, and spell word characters explicitly.
     */
    internal const val W = "[\\p{L}\\p{N}_]"
    private val NEVER = Regex("(?!)")

    internal fun compile(pattern: String, ignoreCase: Boolean): Regex = try {
        val flags = if (ignoreCase) java.util.regex.Pattern.CASE_INSENSITIVE or java.util.regex.Pattern.UNICODE_CASE else 0
        java.util.regex.Pattern.compile(pattern, flags).toRegex()
    } catch (t: Throwable) {
        // Never let a bad pattern take the whole app down: log and match nothing.
        try { android.util.Log.e("NAIBridge", "Regex invalide : $pattern", t) } catch (_: Throwable) {}
        NEVER
    }

    private fun rx(pattern: String) = compile(pattern, false)
    private fun ci(pattern: String) = compile(pattern, true)

    val EDIT_WORDS = ci("(?:modifi$W*|corrig$W*|amélior$W*|amelior$W*|ajout$W*|retir$W*|supprim$W*|remplac$W*|chang$W*|optimis$W*|réécri$W*|reecri$W*|enlev$W*|vire$W*|rewrite|edit|improve|change|remove|delete|ne met pas|pas de tag|français|francais)\\b")

    fun wantsEdit(request: String): Boolean = EDIT_WORDS.containsMatchIn(request)

    fun requestedField(request: String): Int? =
        ci("\\bchamp\\s*#?\\s*(\\d+)\\b").find(request)?.groupValues?.get(1)?.toIntOrNull()

    fun splitTags(s: String?): List<String> {
        if (s.isNullOrBlank()) return emptyList()
        return s.split(',').map { it.trim().trim('"', '“', '”') }
            .filter { it.isNotEmpty() && !it.equals("NONE", ignoreCase = true) }
    }

    fun isGarbageTag(tag: String): Boolean {
        if (tag.length < 2 || tag.length > 60) return true
        if (tag.count { it == '_' } >= 4) return true
        if (ci("danbooru_tags|zenless_zone_zero_futanari").containsMatchIn(tag)) return true
        if (ci("^(je veux|améliore|ameliore|change|ajoute|modifie|supprime)\\b").containsMatchIn(tag)) return true
        val parts = tag.split(' ', '_').filter { it.isNotEmpty() }
        if (parts.size >= 2 && parts.first().equals(parts.last(), ignoreCase = true)) return true
        if (ci("(seduction|allure|sensual_sensual|passionate_passion|beautiful_person|stunning_woman|exotic_skin|sensual_look|voluptuous_figure|seductive_pose|elegant_dress|confident_attitude|flirtatious_expression|captivating_eyes|passionate_kiss|intimate_touch|romantic_connection)").containsMatchIn(tag)) return true
        return false
    }

    fun looksLikeArtist(tag: String): Boolean {
        if (tag.contains("::") || tag.contains(' ')) return false
        if (ci("(hair|eyes|ass|breast|thigh|bikini|swimsuit|blush|skin|pose|looking|hand|grabbing|curvy)").containsMatchIn(tag)) return false
        return tag.length >= 4 && !tag.contains('_')
    }

    fun isClothing(tag: String): Boolean =
        ci("\\b(bikini|swimsuit|maillot|dress|shirt|skirt|bra|panties|lingerie|clothes|uniform|outfit|apron|leotard|stockings|thighhighs|garter|nude|naked)\\b").containsMatchIn(tag)

    fun isRepetitive(value: String): Boolean {
        val words = rx("[\\p{L}\\p{N}]+").findAll(value.lowercase()).map { it.value }.toList()
        if (words.size < 24) return false
        val seen = HashMap<String, Int>()
        var i = 0
        while (i + 7 <= words.size) {
            val key = words.subList(i, i + 7).joinToString(" ")
            val count = seen[key] ?: 0
            seen[key] = count + 1
            if (count >= 4) return true
            i++
        }
        return false
    }

    fun queriesFor(request: String): List<String> {
        val q = mutableListOf<String>()
        if (ci("pose|posture|position").containsMatchIn(request)) q += listOf("looking back", "from behind", "arched back", "ass focus")
        if (ci("expression|visage|blush|gêné|gene|shy").containsMatchIn(request)) q += listOf("embarrassed", "heavy blush", "shy", "ahegao")
        if (ci("vêtement|vetement|bikini|maillot|habit|clothing").containsMatchIn(request)) q += listOf("micro bikini", "side-tie bikini", "swimsuit")
        if (ci("cheveux|hair").containsMatchIn(request)) q += listOf("long hair", "messy hair")
        if (ci("peau|skin").containsMatchIn(request)) q += listOf("shiny skin", "wet skin")
        if (q.isEmpty()) q += request
        return q.distinctBy { it.lowercase() }.take(6)
    }

    data class Intent(val action: String, val target: String, val kind: String)

    fun extractIntent(request: String): Intent {
        val r = request.trim()
        val m = ci("(?:en|par|to|into|vers|mets?|mettre|ajoute)\\s+(.+)$").find(r)
        var target = if (m != null) m.groupValues[1].trim().trim('.', '!') else r
        target = ci("^(des|les|de|du|d'|d’)?\\s*tags?\\s+").replace(target, "").trim()
        if (target.isEmpty()) target = r
        val kind = when {
            ci("vêtement|vetement|habit|tenue|outfit|clothing|bikini|nude|clothed").containsMatchIn(r) -> "clothes"
            ci("personnage|character|vivian|belle|makima").containsMatchIn(r) -> "character"
            ci("pose|scène|scene|position").containsMatchIn(r) -> "scene"
            ci("artist|artiste").containsMatchIn(r) -> "artist"
            else -> "add"
        }
        val action = if (ci("chang|remplac|modifi").containsMatchIn(r)) "replace" else "add"
        return Intent(action, target, kind)
    }

    /** Search query used for Danbooru, same special cases as Windows. */
    fun danbooruQuery(intent: Intent): String = when {
        intent.kind == "clothes" && ci("vêtement|vetement|habit|tenue").containsMatchIn(intent.target) -> "lingerie"
        ci("^3d$").containsMatchIn(intent.target) -> "3d"
        else -> intent.target
    }

    fun is3d(intent: Intent) = ci("^3d$").containsMatchIn(intent.target)

    fun applyIntent(original: String, intent: Intent, found: List<String>): String? {
        if (intent.kind != "clothes" && (found.isEmpty() || intent.target.isBlank())) return null
        var tags = splitTags(original).filter { !isGarbageTag(it) }.toMutableList()
        var seen = tags.map { it.lowercase() }.toMutableSet()
        fun add(t: String): Boolean = if (seen.add(t.lowercase())) { tags.add(t); true } else false
        if (intent.kind == "artist") {
            var n = 0
            for (t in found) { if (n >= 5) break; if (add(t)) n++ }
            return if (n == 0) null else tags.joinToString(", ")
        }
        if (intent.kind == "clothes") {
            tags = tags.filter { !isClothing(it) }.toMutableList()
            seen = tags.map { it.lowercase() }.toMutableSet()
            val pick = found.firstOrNull { !isGarbageTag(it) && isClothing(it) }
                ?: found.firstOrNull { !isGarbageTag(it) }
                ?: if (ci("lingerie").containsMatchIn(original)) "nude" else "lingerie"
            add(pick)
            return tags.joinToString(", ")
        }
        var added = 0
        for (t in found) {
            if (added >= 6) break
            if (isGarbageTag(t) || t.contains('(')) continue
            if (!t.contains(intent.target, ignoreCase = true) && !intent.target.contains(t, ignoreCase = true)) continue
            if (add(t)) added++
        }
        if (added == 0) {
            val pick = found.firstOrNull { !isGarbageTag(it) }
            if (!pick.isNullOrBlank() && add(pick)) added++
        }
        return if (added == 0) null else tags.joinToString(", ")
    }

    fun applyDelta(original: String, raw: String?, request: String): String {
        val remove = HashSet<String>()
        val add = mutableListOf<String>()
        for (line in (raw ?: "").split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }) {
            val m = ci("^(REMOVE|ADD|RETIRER|AJOUTER)\\s*:\\s*(.*)$").find(line) ?: continue
            val isRemove = m.groupValues[1].startsWith("RE", ignoreCase = true)
            for (item in splitTags(m.groupValues[2])) {
                if (item.equals("NONE", ignoreCase = true)) continue
                if (isRemove) remove += item.lowercase()
                else if (!isGarbageTag(item) && item.length <= 40 && item.count { it == '_' } < 3) add += item
            }
        }
        val askedRemove = ci("supprim|retir|enlev|vire|remove|delete").containsMatchIn(request)
        val askedArtist = ci("artist|artiste").containsMatchIn(request)
        val result = mutableListOf<String>()
        val seen = HashSet<String>()
        for (tag in splitTags(original)) {
            if (tag.lowercase() in remove) continue
            if (askedRemove && askedArtist && looksLikeArtist(tag)) continue
            if (seen.add(tag.lowercase())) result += tag
        }
        for (tag in add) if (seen.add(tag.lowercase())) result += tag
        return if (result.isEmpty()) "" else result.joinToString(", ")
    }

    fun parseCast(request: String): List<String> {
        var girls = 0
        var boys = 0
        var others = 0
        ci("(\\d+)\\s*(?:girl|girls|fille|femmes?|female)").findAll(request).forEach { girls += it.groupValues[1].toInt() }
        ci("(\\d+)\\s*(?:boy|boys|garçon|garcon|homme|male)").findAll(request).forEach { boys += it.groupValues[1].toInt() }
        if (girls == 0 && ci("\\b(girl|fille|female|femme)\\b").containsMatchIn(request)) girls = 1
        if (boys == 0 && ci("\\b(boy|garçon|garcon|male|homme)\\b").containsMatchIn(request)) boys = 1
        ci("(\\d+)\\s*personnages?").find(request)?.let { others = maxOf(0, it.groupValues[1].toInt() - girls - boys) }
        return List(girls) { "Female" } + List(boys) { "Male" } + List(others) { "Other" }
    }

    fun looksLikeEditCommand(answer: String) = ci("\\b(REMOVE|ADD|RETIRER|AJOUTER)\\s*:").containsMatchIn(answer)

    /** Style notes shown for the first local analysis (no model call). */
    fun styles(text: String): List<String> {
        val styles = mutableListOf<String>()
        if (ci("\\b(?:3d|cgi|blender|render)\\b").containsMatchIn(text)) styles += "rendu 3D"
        if (ci("\\b(?:anime|cel[ _-]shading)\\b").containsMatchIn(text)) styles += "style anime / cel shading"
        if (ci("\\b(?:lighting|shading|shadow|rim light)\\b").containsMatchIn(text)) styles += "éclairage"
        if (ci("\\bartist\\s*:").containsMatchIn(text)) styles += "références d'artistes"
        if (text.contains("::")) styles += "pondérations"
        return styles
    }

    data class Edit(val field: Int, val text: String, val start: Int)

    fun parseEdit(answer: String): Edit? {
        val m = Regex("(?im)^\\s*EDIT\\s*[:#]?\\s*(\\d+)\\s*\\r?\\n([\\s\\S]+)$").find(answer) ?: return null
        val index = m.groupValues[1].toIntOrNull() ?: return null
        return Edit(index, m.groupValues[2].trim(), m.range.first)
    }

    /** True when the model echoed the page instead of answering. */
    fun isEcho(answer: String, fields: List<String>): Boolean {
        if (Regex("(?im)^\\s*(CHAMPS ACTUELS|EXTRAITS WEB|DEMANDE)\\s*[:\\r\\n]").containsMatchIn(answer)) return true
        val normalized = answer.replace(Regex("\\s+"), " ").trim()
        val hasEdit = Regex("(?im)^\\s*EDIT\\s*[:#]?\\s*\\d+\\s*$").containsMatchIn(answer)
        return fields.any { text ->
            text.length >= 100 && normalized.contains(text.take(180).replace(Regex("\\s+"), " ").trim(), ignoreCase = true)
        } && !hasEdit
    }

    fun limit(s: String?, max: Int): String = if (s.isNullOrEmpty()) "" else if (s.length <= max) s else s.substring(0, max)
}
