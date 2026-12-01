package fr.naibridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Android compiles java.util.regex with ICU. ICU rejects inline flags the JVM accepts,
 * notably `(?U)` (UNICODE_CHARACTER_CLASS): android-1006/1009 crashed with
 * ExceptionInInitializerError in PromptTools as soon as a model was selected.
 */
class RegexCompatTest {
    private val sourceDir = listOf(File("src/main/java"), File("app/src/main/java"), File("NAIBridge-Android/app/src/main/java"))
        .first { it.isDirectory }

    @Test fun noIcuIncompatibleRegexInSources() {
        val forbidden = listOf("(?U", "(?u", "UNICODE_CHARACTER_CLASS")
        val offenders = sourceDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
            file.readLines().withIndex()
                .filter { (_, line) -> !line.trimStart().startsWith("*") && !line.trimStart().startsWith("//") }
                .filter { (_, line) -> forbidden.any { it in line } }
                .map { (i, line) -> "${file.name}:${i + 1}: ${line.trim()}" }
        }.toList()
        assertTrue("Syntaxe regex refusée par ICU (Android) :\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test fun promptToolsInitialisesAndPatternsWork() {
        // Touching the object runs <clinit>; it must not throw.
        assertTrue(PromptTools.EDIT_WORDS.pattern.isNotEmpty())
        assertFalse("EDIT_WORDS ne doit pas être le motif de secours", PromptTools.EDIT_WORDS.pattern == "(?!)")
        assertTrue(PromptTools.wantsEdit("AMÉLIORE la scène"))
        assertTrue(PromptTools.wantsEdit("réécris le champ 1"))
        assertTrue(PromptTools.wantsEdit("Modifiée"))
        assertFalse(PromptTools.wantsEdit("Bonjour"))
        assertEquals(3, PromptTools.requestedField("champ #3"))
    }

    @Test fun invalidPatternDoesNotThrow() {
        val r = PromptTools.compile("(?U)(", true)
        assertFalse(r.containsMatchIn("anything"))
    }
}
