package app.xpod.data

import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import org.xmlpull.v1.XmlPullParser

data class ParsedFeed(
    val title: String,
    val author: String,
    val description: String,
    val artworkUrl: String?,
    val episodes: List<ParsedEpisode>,
)

data class ParsedEpisode(
    val stableKey: String,
    val title: String,
    val description: String,
    val audioUrl: String,
    val publishedEpochMs: Long,
    val durationMs: Long?,
    val artworkUrl: String?,
)

object FeedId {
  fun from(value: String): String =
      MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") {
        "%02x".format(it)
      }
}

class FeedParser @Inject constructor() {
  fun parse(input: ByteArray): ParsedFeed {
    val parser = newHardenedXmlPullParser(input)
    while (
        parser.eventType != XmlPullParser.START_TAG &&
            parser.eventType != XmlPullParser.END_DOCUMENT
    ) {
      parser.next()
    }
    require(
        parser.eventType == XmlPullParser.START_TAG &&
            parser.name.lowercase() in setOf("rss", "rdf:rdf")
    ) {
      "Unsupported podcast feed format"
    }
    var feedTitle = "Untitled podcast"
    var author = ""
    var description = ""
    var image: String? = null
    val episodes = mutableListOf<ParsedEpisode>()
    val rootDepth = parser.depth
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      // Only direct children of the root count: <channel> for RSS, <item> siblings for RDF.
      val isRootChild = event == XmlPullParser.START_TAG && parser.depth == rootDepth + 1
      if (isRootChild && parser.name.equals("item", true)) parseItem(parser)?.let { episodes += it }
      if (isRootChild && parser.name.equals("channel", true)) {
        val channel = parseChannel(parser)
        feedTitle = channel.title
        author = channel.author
        description = channel.description
        image = channel.artworkUrl
        episodes += channel.episodes
      }
      event = parser.next()
    }
    return ParsedFeed(feedTitle, author, description, image, episodes.distinctBy { it.stableKey })
  }

  private fun parseChannel(parser: XmlPullParser): ParsedFeed {
    var title = "Untitled podcast"
    var author = ""
    var description = ""
    var image: String? = null
    val episodes = mutableListOf<ParsedEpisode>()
    val depth = parser.depth
    while (parser.next() != XmlPullParser.END_DOCUMENT) {
      if (
          parser.eventType == XmlPullParser.END_TAG &&
              parser.depth == depth &&
              parser.name.equals("channel", true)
      )
          break
      if (parser.eventType != XmlPullParser.START_TAG) continue
      // Only direct children may set channel fields: <image><title> must not win the title.
      if (parser.depth != depth + 1) continue
      when (parser.name.lowercase()) {
        "title" -> title = parser.nextText().trim()
        "description",
        "subtitle",
        "summary" -> if (description.isBlank()) description = plainText(parser.nextText())
        "author",
        "itunes:author" -> author = parser.nextText().trim()
        "image",
        "itunes:image" -> image = readImageArtworkUrl(parser) ?: image
        "item" -> parseItem(parser)?.let { episodes += it }
      }
    }
    return ParsedFeed(title, author, description, image, episodes)
  }

  /**
   * Returns null for items without a usable HTTPS audio enclosure: a single bad item must be
   * skipped instead of rejecting the whole feed.
   */
  private fun parseItem(parser: XmlPullParser): ParsedEpisode? {
    var title = "Untitled episode"
    var description = ""
    var guid = ""
    var audioUrl = ""
    var image: String? = null
    var publishedEpochMs = 0L
    var durationMs: Long? = null
    val depth = parser.depth
    while (parser.next() != XmlPullParser.END_DOCUMENT) {
      if (
          parser.eventType == XmlPullParser.END_TAG &&
              parser.depth == depth &&
              parser.name.equals("item", true)
      )
          break
      if (parser.eventType != XmlPullParser.START_TAG) continue
      // Only direct children may set item fields; skip nested subtrees.
      if (parser.depth != depth + 1) continue
      when (parser.name.lowercase()) {
        "title" -> title = parser.nextText().trim()
        "description",
        "summary",
        "itunes:summary" -> if (description.isBlank()) description = plainText(parser.nextText())
        "guid" -> guid = parser.nextText().trim()
        "pubdate",
        "dc:date",
        "published",
        "updated" -> {
          val parsed = parsePublishedEpochMs(parser.nextText())
          if (parsed > 0L) publishedEpochMs = parsed
        }
        "itunes:duration",
        "duration" -> durationMs = parseDurationMs(parser.nextText())
        "enclosure" -> {
          val url = parser.getAttributeValue(null, "url")
          val type = parser.getAttributeValue(null, "type")
          if (url != null && isAudioEnclosure(url, type)) audioUrl = url
        }
        "image",
        "itunes:image" -> image = readImageArtworkUrl(parser) ?: image
      }
    }
    if (!audioUrl.startsWith("https://", ignoreCase = true)) return null
    val key = guid.ifBlank { audioUrl }
    return ParsedEpisode(key, title, description, audioUrl, publishedEpochMs, durationMs, image)
  }

  fun id(value: String): String = FeedId.from(value)

  private fun isAudioEnclosure(url: String, type: String?): Boolean =
      type?.startsWith("audio/", ignoreCase = true) == true ||
          url.substringBefore('?')
              .lowercase()
              .endsWithAny(".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".flac")

  private fun String.endsWithAny(vararg suffixes: String): Boolean = suffixes.any(::endsWith)

  private fun parsePublishedEpochMs(value: String): Long {
    val text = value.trim()
    val parsers =
        listOf<() -> Long>(
            {
              ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME)
                  .toInstant()
                  .toEpochMilli()
            },
            { Instant.parse(text).toEpochMilli() },
            { OffsetDateTime.parse(text).toInstant().toEpochMilli() },
            { LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() },
        )
    return parsers.firstNotNullOfOrNull { parser -> runCatching { parser() }.getOrNull() } ?: 0L
  }

  private fun parseDurationMs(value: String): Long? {
    val parts = value.trim().split(':')
    val seconds =
        when (parts.size) {
          1 -> parts[0].toDoubleOrNull()
          2 -> parts[0].toLongOrNull()?.times(60)?.plus(parts[1].toDoubleOrNull() ?: return null)
          3 ->
              parts[0]
                  .toLongOrNull()
                  ?.times(3_600)
                  ?.plus(parts[1].toLongOrNull()?.times(60) ?: return null)
                  ?.plus(parts[2].toDoubleOrNull() ?: return null)
          else -> null
        } ?: return null
    return (seconds * 1_000).toLong().takeIf { it >= 0L }
  }

  private fun plainText(value: String): String =
      value
          .replace("&nbsp;", " ")
          .replace("&amp;", "&")
          .replace("&lt;", "<")
          .replace("&gt;", ">")
          .replace(Regex("(?i)<(?:br\\s*/?|/p|/div|/li|/h[1-6])\\s*>"), "\n")
          .replace(Regex("<[^>]*>"), "")
          .replace(Regex("[ \\t]+"), " ")
          .replace(Regex("\\n{3,}"), "\n\n")
          .trim()
}

/**
 * Reads artwork from an artwork start tag (`<image>`, `<itunes:image>`, `<media:thumbnail>`):
 * prefers the href/url attributes and falls back to the text of a direct `<url>` child element as
 * used by plain RSS `<image>` blocks. When it falls back, it consumes the element's subtree.
 */
internal fun readImageArtworkUrl(parser: XmlPullParser): String? {
  val attribute =
      parser.getAttributeValue(null, "href")?.takeIf(String::isNotBlank)
          ?: parser.getAttributeValue(null, "url")?.takeIf(String::isNotBlank)
  if (attribute != null) return attribute
  if (parser.isEmptyElementTag) return null
  val depth = parser.depth
  var url: String? = null
  while (parser.next() != XmlPullParser.END_DOCUMENT) {
    if (parser.eventType == XmlPullParser.END_TAG && parser.depth == depth) break
    if (
        parser.eventType == XmlPullParser.START_TAG &&
            parser.depth == depth + 1 &&
            parser.name.equals("url", true)
    ) {
      url = parser.nextText().trim().takeIf(String::isNotEmpty) ?: url
    }
  }
  return url
}
