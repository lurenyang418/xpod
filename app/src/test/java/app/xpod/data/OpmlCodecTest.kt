package app.xpod.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OpmlCodecTest {
  @Test
  fun preservesUniqueFeedUrlsSoRejectedImportsCanBeReported() {
    val source =
        "<opml><body><outline xmlUrl=\"https://one.example/feed.xml\"/><outline xmlUrl=\"https://one.example/feed.xml\"/><outline xmlUrl=\"http://unsafe.example/feed.xml\"/></body></opml>"
    val urls = OpmlCodec.read(ByteArrayInputStream(source.toByteArray()))
    assertEquals(
        listOf("https://one.example/feed.xml", "http://unsafe.example/feed.xml"),
        urls,
    )

    val output = ByteArrayOutputStream()
    OpmlCodec.write(output, listOf(PodcastEntity("id", urls.first(), "One", "", "", null)))
    assertEquals(
        listOf("https://one.example/feed.xml"),
        OpmlCodec.read(ByteArrayInputStream(output.toByteArray())),
    )
  }

  @Test
  fun exportsPodcastAndArticleFeedsTogether() {
    val output = ByteArrayOutputStream()
    OpmlCodec.write(
        output,
        podcasts =
            listOf(PodcastEntity("podcast", "https://pod.example/feed", "Podcast", "", "", null)),
        articleFeeds =
            listOf(
                ArticleFeedEntity("articles", "https://news.example/feed", "News", "", "", null)
            ),
    )
    val urls = OpmlCodec.read(ByteArrayInputStream(output.toByteArray()))
    assertEquals(listOf("https://pod.example/feed", "https://news.example/feed"), urls)
    assertTrue(String(output.toByteArray()).contains("News"))
  }

  @Test
  fun rejectsOpmlWithInternalDtdEntityDeclarations() {
    val source =
        """<?xml version="1.0"?><!DOCTYPE opml [<!ENTITY bomb "boom">]><opml><body><outline xmlUrl="https://one.example/feed.xml"/></body></opml>"""

    assertThrows(IllegalArgumentException::class.java) {
      OpmlCodec.read(ByteArrayInputStream(source.toByteArray()))
    }
  }

  @Test
  fun rejectsOpmlWithDoctypeAfterProcessingInstructionContainingAngleBracket() {
    val source =
        """<?xml version="1.0"?><?pi hint="a>b"?><!DOCTYPE opml [<!ENTITY bomb "boom">]><opml><body><outline xmlUrl="https://one.example/feed.xml"/></body></opml>"""

    assertThrows(IllegalArgumentException::class.java) {
      OpmlCodec.read(ByteArrayInputStream(source.toByteArray()))
    }
  }

  @Test
  fun rejectsOpmlExceedingMaximumSizeLimit() {
    val oversized =
        object : InputStream() {
          private var remaining = OpmlCodec.MAX_OPML_BYTES + 1

          override fun read(): Int {
            if (remaining <= 0) return -1
            remaining--
            return ' '.code
          }

          override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val count = minOf(len, remaining)
            b.fill(' '.code.toByte(), off, off + count)
            remaining -= count
            return count
          }
        }

    assertThrows(IllegalArgumentException::class.java) { OpmlCodec.read(oversized) }
  }
}
