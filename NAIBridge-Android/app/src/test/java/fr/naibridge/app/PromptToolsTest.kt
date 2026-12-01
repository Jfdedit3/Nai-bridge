package fr.naibridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptToolsTest {
    @Test fun detectsEditRequests() {
        assertTrue(PromptTools.wantsEdit("Améliore la qualité"))
        assertTrue(PromptTools.wantsEdit("retire les tags français"))
        assertTrue(PromptTools.wantsEdit("change her outfit"))
        assertFalse(PromptTools.wantsEdit("Explique-moi ce prompt"))
        assertEquals(2, PromptTools.requestedField("modifie le champ 2 stp"))
    }

    @Test fun splitAndDelta() {
        assertEquals(listOf("1girl", "looking back", "2::smile::"), PromptTools.splitTags(" 1girl, \"looking back\", ,NONE, 2::smile::"))
        val result = PromptTools.applyDelta("1girl, red dress, smile", "REMOVE: red dress\nADD: blue dress, NONE", "change la robe")
        assertEquals("1girl, smile, blue dress", result)
    }

    @Test fun intents() {
        val clothes = PromptTools.extractIntent("change la tenue en bikini")
        assertEquals("clothes", clothes.kind)
        assertEquals("replace", clothes.action)
        assertEquals("bikini", clothes.target)
        val applied = PromptTools.applyIntent("1girl, red dress, smile", clothes, listOf("bikini", "micro bikini"))
        assertEquals("1girl, smile, bikini", applied)
        val artist = PromptTools.extractIntent("ajoute des artistes")
        assertEquals("artist", artist.kind)
        assertNull(PromptTools.applyIntent("1girl", PromptTools.extractIntent("ajoute un chat"), emptyList()))
    }

    @Test fun castAndEdits() {
        assertEquals(listOf("Female", "Female", "Male"), PromptTools.parseCast("2 filles et 1 garçon"))
        val edit = PromptTools.parseEdit("Voici.\nEDIT 2\n1girl, smile")
        assertNotNull(edit)
        assertEquals(2, edit!!.field)
        assertEquals("1girl, smile", edit.text)
        assertTrue(PromptTools.isEcho("CHAMPS ACTUELS :\nfoo", listOf("foo")))
    }

    @Test fun repetition() {
        val repeated = (1..6).joinToString(" ") { "one two three four five six seven" }
        assertTrue(PromptTools.isRepetitive(repeated))
        assertFalse(PromptTools.isRepetitive("short answer"))
        assertTrue(PromptTools.isGarbageTag("x"))
        assertTrue(PromptTools.isGarbageTag("ameliore la photo"))
        assertFalse(PromptTools.isGarbageTag("looking back"))
    }
}
