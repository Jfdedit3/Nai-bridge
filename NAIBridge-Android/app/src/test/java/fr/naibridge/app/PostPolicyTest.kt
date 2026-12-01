package fr.naibridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostPolicyTest {
    @Test fun modifiedExceptionOnlyForVerifiedUploaders() {
        assertTrue(PostPolicy.allowModified("RedGod69"))
        assertTrue(PostPolicy.allowModified("redgod69"))
        assertTrue(PostPolicy.allowModified("minchillarmy"))
        assertTrue(PostPolicy.allowModified("MinChillArmy"))
        assertFalse(PostPolicy.allowModified("RedGod690"))
        assertFalse(PostPolicy.allowModified("minchillarmy2"))
        assertFalse(PostPolicy.allowModified("other"))
        assertFalse(PostPolicy.allowModified(null))
    }

    @Test fun metadataRules() {
        assertTrue(PostPolicy.acceptMetadata(true, true, true))
        assertFalse(PostPolicy.acceptMetadata(true, true, false))
        assertFalse(PostPolicy.acceptMetadata(false, false, true))
        assertTrue(PostPolicy.acceptMetadata(true, false, false))
    }

    @Test fun searchTagsMatchWindows() {
        assertEquals("novelai -loli -shota -young -child", PostPolicy.searchTags("all"))
        assertEquals("novelai 3d -loli -shota -young -child", PostPolicy.searchTags("3d"))
        assertEquals("novelai -3d -3d_(artwork) -loli -shota -young -child", PostPolicy.searchTags("2d"))
    }
}
