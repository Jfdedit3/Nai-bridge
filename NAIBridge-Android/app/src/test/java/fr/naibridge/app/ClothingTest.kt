package fr.naibridge.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Runs the shared cases in tests/clothing-cases.json (also run by NAIBridge-Linux.Tests). */
class ClothingTest {
    private val data: JSONObject by lazy {
        val f = listOf("../../tests/clothing-cases.json", "../tests/clothing-cases.json", "tests/clothing-cases.json").map { File(it) }.first { it.exists() }
        JSONObject(f.readText())
    }

    private fun list(o: JSONObject, k: String): List<String> = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

    private fun has(out: String, tag: String): Boolean {
        val t = tag.trim().lowercase()
        return Clothing.units(out).any { it.trim().lowercase() == t } || Clothing.leafTags(out).any { Clothing.core(it).trim().lowercase() == t }
    }

    private fun check(c: JSONObject): List<String> {
        val errors = mutableListOf<String>()
        val name = c.getString("name"); val req = c.getString("request"); val orig = c.getString("original")
        fun err(msg: String) { errors += "[$name] $msg" }
        val plan = Clothing.plan(req)
        c.optString("mode").takeIf { it.isNotEmpty() }?.let { if (plan.mode.name != it) err("mode ${plan.mode} != $it") }
        if (c.has("wantsEdit") && PromptTools.wantsEdit(req) != c.getBoolean("wantsEdit")) err("wantsEdit != ${c.getBoolean("wantsEdit")}")
        if (c.has("requested") && plan.add != list(c, "requested")) err("requested ${plan.add}")
        if (c.optBoolean("unchanged") || c.optBoolean("noDeterministic")) {
            val out = Clothing.change(orig, req)
            if (out != null) err("expected no deterministic change, got: $out")
        }
        if (c.has("contains")) {
            val out = Clothing.change(orig, req, list(c, "modelAdds"))
            if (out == null) err("no result") else {
                list(c, "contains").filterNot { has(out, it) }.forEach { err("missing '$it' in: $out") }
                list(c, "absent").filter { has(out, it) }.forEach { err("unexpected '$it' in: $out") }
            }
        }
        if (c.has("proposal")) {
            val prop = c.getString("proposal")
            val out = Clothing.enforce(orig, prop, req)
            if (c.optBoolean("enforceUnchanged")) { if (out != prop) err("enforce changed proposal: $out") }
            else {
                list(c, "enforceContains").filterNot { has(out, it) }.forEach { err("enforce missing '$it' in: $out") }
                list(c, "enforceAbsent").filter { has(out, it) }.forEach { err("enforce kept '$it' in: $out") }
            }
        }
        return errors
    }

    @Test fun sharedCases() {
        val cases: JSONArray = data.getJSONArray("cases")
        assertTrue(cases.length() >= 30)
        val errors = (0 until cases.length()).flatMap { check(cases.getJSONObject(it)) }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun vocabulary() {
        val bad = list(data, "clothing").filterNot { Clothing.isClothing(it) } + list(data, "notClothing").filter { Clothing.isClothing(it) }
        assertTrue("misclassified: $bad", bad.isEmpty())
    }

    @Test fun questionsNeverRouteToClothingEdit() {
        for (q in listOf("Que penses-tu de sa tenue ?", "porte-t-elle un chapeau ?", "Décris son outfit")) {
            assertFalse(q, PromptTools.wantsEdit(q))
            assertNull(q, Clothing.change("1girl, nurse outfit", q, listOf("bikini")))
        }
    }

    @Test fun noDanbooruOrDefaultFill() {
        val i = PromptTools.extractIntent("change de vêtement")
        assertEquals("clothes", i.kind)
        assertNull(Clothing.change("1girl, nurse outfit, smile", "change de vêtement"))
        assertFalse((PromptTools.applyIntent("1girl, nurse outfit, smile", i, emptyList()) ?: "").contains("lingerie"))
    }
}
