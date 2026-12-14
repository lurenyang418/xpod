package app.xpod.data

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import org.xmlpull.v1.XmlPullParser

object OpmlCodec {
  internal const val MAX_OPML_BYTES = 10 * 1024 * 1024

  fun read(input: InputStream): List<String> {
    val parser = newHardenedXmlPullParser(readBytesAtMost(input, MAX_OPML_BYTES))
    val urls = linkedSetOf<String>()
    while (parser.next() != XmlPullParser.END_DOCUMENT) {
      if (parser.eventType == XmlPullParser.START_TAG && parser.name.equals("outline", true)) {
        parser.getAttributeValue(null, "xmlUrl")?.trim()?.takeIf { it.isNotEmpty() }?.let(urls::add)
      }
    }
    return urls.toList()
  }

  fun write(
      output: OutputStream,
      podcasts: List<PodcastEntity>,
      articleFeeds: List<ArticleFeedEntity> = emptyList(),
  ) {
    fun escape(value: String) =
        value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
    val content = buildString {
      append(
          "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\"><head><title>XPOD subscriptions</title></head><body>\n"
      )
      podcasts.forEach {
        append("<outline text=\"")
            .append(escape(it.title))
            .append("\" type=\"rss\" xmlUrl=\"")
            .append(escape(it.feedUrl))
            .append("\"/>\n")
      }
      articleFeeds.forEach {
        append("<outline text=\"")
            .append(escape(it.title))
            .append("\" type=\"rss\" xmlUrl=\"")
            .append(escape(it.feedUrl))
            .append("\"/>")
            .append('\n')
      }
      append("</body></opml>\n")
    }
    output.write(content.toByteArray(Charsets.UTF_8))
  }

  private fun readBytesAtMost(input: InputStream, maxBytes: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0
    while (true) {
      val count = input.read(buffer)
      if (count < 0) break
      total += count
      require(total <= maxBytes) { "OPML file exceeds the 10 MiB limit" }
      output.write(buffer, 0, count)
    }
    return output.toByteArray()
  }
}
