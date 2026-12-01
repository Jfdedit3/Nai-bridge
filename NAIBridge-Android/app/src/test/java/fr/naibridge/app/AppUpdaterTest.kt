package fr.naibridge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdaterTest {
    @Test fun picksNewestAndroidRelease() {
        val json = """[
          {"tag_name":"build-12","name":"Build x","draft":false,"assets":[{"name":"NAI-Bridge-Windows-x64.zip","browser_download_url":"w"}]},
          {"tag_name":"android-1005","name":"Android 1005","draft":false,"assets":[{"name":"NAI-Bridge-Android-arm64.apk","browser_download_url":"a5"}]},
          {"tag_name":"android-1007","name":"Android 1007","draft":false,"assets":[{"name":"NAI-Bridge-Android-arm64.apk","browser_download_url":"a7"}]},
          {"tag_name":"android-1009","name":"Draft","draft":true,"assets":[{"name":"x.apk","browser_download_url":"a9"}]}
        ]"""
        val release = AppUpdater.pick(json)
        assertEquals(1007, release!!.code)
        assertEquals("a7", release.apkUrl)
        assertNull(AppUpdater.pick("[]"))
    }
}
