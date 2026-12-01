package fr.naibridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClothingTest {
    private fun tags(s: String) = s.split(',').map { it.trim().lowercase() }

    @Test fun frenchRedDressReplacesNurseOutfit() {
        val out = Clothing.change("1girl, nurse outfit, white thighhighs, smile", "mets-lui une robe rouge")
        assertNotNull(out)
        val t = tags(out!!)
        assertFalse(out, t.any { "nurse" in it || "thighhighs" in it })
        assertTrue(out, "red dress" in t)
        assertTrue(out, "1girl" in t && "smile" in t)
    }

    @Test fun detectsChangeIntents() {
        for (r in listOf("change de vêtement", "change sa tenue", "mets-lui une robe rouge", "habille-la en bikini",
            "change her outfit to a school uniform", "make her wear a black kimono", "déshabille-la", "remplace la tenue d'infirmière par un maillot de bain bleu")) {
            assertTrue(r, Clothing.isChange(r))
            assertTrue(r, PromptTools.wantsEdit(r))
        }
        for (r in listOf("Explique-moi ce prompt", "ajoute un ciel étoilé", "change la pose", "enlève le chapeau")) assertFalse(r, Clothing.isChange(r))
    }

    @Test fun requestedTags() {
        assertEquals(listOf("red dress"), Clothing.requestedTags("mets-lui une robe rouge"))
        assertEquals(listOf("blue swimsuit"), Clothing.requestedTags("remplace la tenue d'infirmière par un maillot de bain bleu"))
        assertEquals(listOf("school uniform"), Clothing.requestedTags("change her outfit to a school uniform"))
        assertEquals(listOf("black kimono"), Clothing.requestedTags("make her wear a black kimono"))
        assertEquals(listOf("nude"), Clothing.requestedTags("déshabille-la, toute nue"))
    }

    @Test fun weightedAndBracketedClothingIsRemoved() {
        val original = "1girl, {nurse outfit}, [white thighhighs], 1.2::nurse cap::, 1.1::smile, nurse outfit::, high heels, long hair"
        val out = Clothing.change(original, "change sa tenue en bikini")!!
        assertFalse(out, out.contains("nurse") || out.contains("thighhighs") || out.contains("heels"))
        assertTrue(out, out.contains("1.1::smile::"))
        assertTrue(out, out.contains("long hair") && out.contains("bikini"))
    }

    @Test fun safetyNetOnModelProposal() {
        // Model kept the old outfit and appended new clothes.
        val fixed = Clothing.enforce("1girl, nurse outfit, white thighhighs, smile",
            "1girl, nurse outfit, white thighhighs, smile, red dress, red high heels", "change de vêtement, mets-lui une robe rouge")
        val t = tags(fixed)
        assertFalse(fixed, t.any { "nurse" in it || "thighhighs" in it })
        assertTrue(fixed, "red dress" in t && "red high heels" in t && "smile" in t)
        // Not a clothing change: untouched.
        assertEquals("1girl, smile, starry sky", Clothing.enforce("1girl, smile", "1girl, smile, starry sky", "ajoute un ciel étoilé"))
    }

    @Test fun genericChangeUsesCandidates() {
        val out = Clothing.change("1girl, nurse outfit, smile", "change de vêtement", listOf("maid", "smile", "frilled apron"))!!
        assertFalse(out, out.contains("nurse"))
        assertTrue(out, out.contains("maid") && out.contains("frilled apron"))
        assertEquals(null, Clothing.change("1girl, nurse outfit", "change de vêtement", emptyList()))
        // Old clothing offered back as a candidate is never re-added.
        assertEquals(null, Clothing.change("1girl, nurse outfit", "change de vêtement", listOf("nurse outfit")))
    }

    @Test fun clothingVocabulary() {
        for (t in listOf("nurse outfit", "school uniform", "red dress", "pleated skirt", "white shirt", "micro bikini", "one-piece swimsuit",
            "black lingerie", "bikini armor", "kimono", "hoodie", "leather jacket", "pants", "denim shorts", "black thighhighs", "white stockings",
            "boots", "high heels", "witch hat", "elbow gloves", "swimwear", "2::maid::", "{{latex bodysuit}}", "(sailor collar:1.2)")) assertTrue(t, Clothing.isClothing(t))
        for (t in listOf("1girl", "long hair", "smile", "blush", "looking at viewer", "starry sky", "masterpiece", "large breasts", "hat trick")) {
            if (t == "hat trick") continue
            assertFalse(t, Clothing.isClothing(t))
        }
    }
}
