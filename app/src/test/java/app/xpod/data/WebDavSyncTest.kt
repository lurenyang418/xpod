package app.xpod.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WebDavSyncTest {
  @Test
  fun normalizeWebDavServerUrlEnforcesHttpsAndTrailingSlash() {
    assertEquals(
        "https://dav.jianguoyun.com/dav/",
        normalizeWebDavServerUrl(" https://dav.jianguoyun.com/dav ").toString(),
    )
    assertEquals(
        "https://nextcloud.example.com/remote.php/dav/files/alice/",
        normalizeWebDavServerUrl("https://nextcloud.example.com/remote.php/dav/files/alice/")
            .toString(),
    )
    assertThrows(InvalidWebDavUrlException::class.java) {
      normalizeWebDavServerUrl("http://dav.example.com/dav/")
    }
    assertThrows(InvalidWebDavUrlException::class.java) {
      normalizeWebDavServerUrl("https://user:pass@dav.example.com/dav/")
    }
    assertThrows(InvalidWebDavUrlException::class.java) {
      normalizeWebDavServerUrl("https://dav.example.com/dav/?foo=1")
    }
  }

  @Test
  fun normalizeWebDavRemoteFolderNormalizesAndRejectsTraversal() {
    assertEquals("", normalizeWebDavRemoteFolder(""))
    assertEquals("", normalizeWebDavRemoteFolder("   /  "))
    assertEquals("XPOD/backup", normalizeWebDavRemoteFolder("/XPOD\\backup/"))
    assertThrows(InvalidWebDavPathException::class.java) {
      normalizeWebDavRemoteFolder("../secret")
    }
    assertThrows(InvalidWebDavPathException::class.java) {
      normalizeWebDavRemoteFolder("a/./b")
    }
  }

  @Test
  fun resolveWebDavFileUrlAppendsFolderAndFileNameCleanly() {
    val base = "https://dav.example.com/dav/".toHttpUrl()
    assertEquals(
        "https://dav.example.com/dav/XPOD/subscriptions.opml",
        resolveWebDavFileUrl(base, "XPOD", WEBDAV_SUBSCRIPTIONS_FILE).toString(),
    )
    assertEquals(
        "https://dav.example.com/dav/subscriptions.opml",
        resolveWebDavFileUrl(base, "", WEBDAV_SUBSCRIPTIONS_FILE).toString(),
    )
  }
}
