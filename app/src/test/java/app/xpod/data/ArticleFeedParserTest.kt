package app.xpod.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleFeedParserTest {
  private val parser = ArticleFeedParser()

  @Test
  fun parsesRssArticleContentAndPublicationDate() {
    val feed =
        """<rss><channel><title>News</title><item><guid>a</guid><title>Hello</title><description><![CDATA[<p>Body</p>]]></description><link>https://example.com/a</link><pubDate>Tue, 14 Jul 2026 12:30:00 GMT</pubDate></item></channel></rss>"""
    val result = parser.parse(feed.toByteArray())
    assertEquals("News", result.title)
    assertEquals(1, result.articles.size)
    assertEquals("a", result.articles.single().stableKey)
    assertEquals("<p>Body</p>", result.articles.single().content)
    assertEquals(1_784_032_200_000L, result.articles.single().publishedEpochMs)
  }

  @Test
  fun parsesAtomEntriesAndUsesLinkAsFallbackKey() {
    val feed =
        """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atoms</title><entry><title>One</title><link href="https://example.com/one"/><summary>Summary</summary><updated>2026-07-14T12:30:00Z</updated></entry></feed>"""
    val result = parser.parse(feed.toByteArray())
    assertEquals("Atoms", result.title)
    assertEquals("https://example.com/one", result.articles.single().stableKey)
    assertTrue(result.articles.single().content.contains("Summary"))
  }

  @Test
  fun prefersRssFullContentOverEarlierDescription() {
    val feed =
        """<rss xmlns:content="http://purl.org/rss/1.0/modules/content/"><channel><title>News</title><item><guid>a</guid><title>Hello</title><description>Short summary</description><content:encoded><![CDATA[<p>The complete article body.</p>]]></content:encoded></item></channel></rss>"""

    val article = parser.parse(feed.toByteArray()).articles.single()

    assertEquals("<p>The complete article body.</p>", article.content)
  }

  @Test
  fun prefersAtomContentOverEarlierSummary() {
    val feed =
        """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atoms</title><entry><id>a</id><title>One</title><summary>Short summary</summary><content type="html"><![CDATA[<p>The first part.</p>]]><![CDATA[<p>The second part.</p>]]></content></entry></feed>"""

    val article = parser.parse(feed.toByteArray()).articles.single()

    assertEquals("<p>The first part.</p><p>The second part.</p>", article.content)
  }

  @Test
  fun upgradesSameHostArticleLinksForHttpsFeeds() {
    val feed =
        """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atoms</title><entry><id>a</id><title>One</title><link rel="alternate" href="http://www.example.com/posts/one"/><content>Body</content></entry></feed>"""

    val article =
        parser.parse(feed.toByteArray(), "https://www.example.com/feed.xml").articles.single()

    assertEquals("https://www.example.com/posts/one", article.url)
  }

  @Test
  fun escapesAtomTextContentInsteadOfTreatingItAsHtml() {
    val feed =
        """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atoms</title><entry><id>a</id><title>One</title><content type="text">Use &lt;strong&gt;literally&lt;/strong&gt;</content></entry></feed>"""

    val article = parser.parse(feed.toByteArray()).articles.single()

    assertEquals("Use &lt;strong&gt;literally&lt;/strong&gt;", article.content)
  }

  @Test
  fun preservesAtomXhtmlContentStructure() {
    val feed =
        """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atoms</title><entry><id>a</id><title>One</title><content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml"><p>Hello <strong>reader</strong>.</p></div></content></entry></feed>"""

    val article = parser.parse(feed.toByteArray()).articles.single()

    assertTrue(article.content.contains("<p>Hello <strong>reader</strong>.</p>"))
  }

  @Test
  fun atomSourceIdDoesNotClobberEntryIds() {
    val feed =
        """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atoms</title>
        <entry><id>entry-one</id><title>One</title><source><id>shared-source</id><title>Origin</title></source><content>A</content></entry>
        <entry><id>entry-two</id><title>Two</title><source><id>shared-source</id><title>Origin</title></source><content>B</content></entry>
        </feed>"""

    val result = parser.parse(feed.toByteArray())

    assertEquals(listOf("entry-one", "entry-two"), result.articles.map { it.stableKey })
  }

  @Test
  fun readsRssArtworkFromImageUrlChildElement() {
    val feed =
        """<rss><channel><title>News</title><image><title>News Artwork</title><url>https://example.com/artwork.png</url></image><item><guid>a</guid><title>Hello</title></item></channel></rss>"""

    val result = parser.parse(feed.toByteArray())

    assertEquals("News", result.title)
    assertEquals("https://example.com/artwork.png", result.artworkUrl)
  }

  @Test
  fun rejectsFeedsWithInternalDtdEntityDeclarations() {
    val feed =
        """<?xml version="1.0"?><!DOCTYPE feed [<!ENTITY bomb "boom">]><feed xmlns="http://www.w3.org/2005/Atom"><title>&bomb;</title></feed>"""

    assertThrows(IllegalArgumentException::class.java) { parser.parse(feed.toByteArray()) }
  }

  @Test
  fun rejectsDoctypeFollowingProcessingInstructionWithEmbeddedAngleBracket() {
    val feed =
        """<?xml version="1.0"?><?pi data="a>b"?><!DOCTYPE feed [<!ENTITY bomb "boom">]><feed xmlns="http://www.w3.org/2005/Atom"><title>&bomb;</title></feed>"""

    assertThrows(IllegalArgumentException::class.java) { parser.parse(feed.toByteArray()) }
  }

  @Test
  fun rejectsNonHttpAndMalformedArticleUrls() {
    val feed =
        """<rss><channel><title>News</title>
        <item><guid>1</guid><title>Js</title><link>javascript:alert(1)</link></item>
        <item><guid>2</guid><title>Data</title><link>data:text/html,hi</link></item>
        <item><guid>3</guid><title>File</title><link>file:///etc/passwd</link></item>
        <item><guid>4</guid><title>Content</title><link>content://app/secret</link></item>
        <item><guid>5</guid><title>Intent</title><link>intent://scan/#Intent;end</link></item>
        <item><guid>6</guid><title>Tel</title><link>tel:+15551234567</link></item>
        <item><guid>7</guid><title>Malformed</title><link>https://[invalid</link></item>
        <item><guid>8</guid><title>NoHost</title><link>https:///missing-host</link></item>
        </channel></rss>"""

    val articles = parser.parse(feed.toByteArray(), "https://example.com/feed.xml").articles

    assertEquals(8, articles.size)
    articles.forEach { article -> assertNull(article.url) }
  }

  @Test
  fun atomPrefersAlternateLinkOverRepliesAndEnclosures() {
    val feed =
        """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atoms</title>
        <entry>
          <id>a</id>
          <title>Alternate First</title>
          <link rel="alternate" href="https://example.com/posts/a"/>
          <link rel="replies" href="https://example.com/posts/a/comments"/>
          <link rel="enclosure" href="https://example.com/posts/a.mp3"/>
        </entry>
        <entry>
          <id>b</id>
          <title>Enclosure First</title>
          <link rel="enclosure" href="https://example.com/posts/b.mp3"/>
          <link rel="alternate" href="https://example.com/posts/b"/>
        </entry>
        <entry>
          <id>c</id>
          <title>Fallback Only</title>
          <link rel="self" href="https://example.com/posts/c/self"/>
          <link rel="related" href="https://example.com/posts/c/related"/>
          <link rel="replies" href="https://example.com/posts/c/comments"/>
        </entry>
        </feed>"""

    val articles = parser.parse(feed.toByteArray()).articles

    assertEquals(
        listOf(
            "https://example.com/posts/a",
            "https://example.com/posts/b",
            "https://example.com/posts/c/related",
        ),
        articles.map { it.url },
    )
  }

  @Test
  fun preservesValidPublicationDatesOverMalformedSecondaryTagsAndAtomUpdated() {
    val rss =
        """<rss xmlns:dc="http://purl.org/dc/elements/1.1/"><channel><title>News</title>
        <item><guid>a</guid><title>Hello</title><pubDate>Tue, 14 Jul 2026 12:30:00 GMT</pubDate><dc:date>not-a-date</dc:date></item>
        </channel></rss>"""
    val atom =
        """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atoms</title>
        <entry><id>a</id><title>Published First</title><published>2026-07-14T12:30:00Z</published><updated>2026-07-15T12:30:00Z</updated></entry>
        <entry><id>b</id><title>Updated First</title><updated>2026-07-15T12:30:00Z</updated><published>2026-07-14T12:30:00Z</published></entry>
        <entry><id>c</id><title>Malformed Published</title><published>invalid</published><updated>2026-07-15T12:30:00Z</updated></entry>
        </feed>"""

    assertEquals(
        1_784_032_200_000L,
        parser.parse(rss.toByteArray()).articles.single().publishedEpochMs,
    )
    assertEquals(
        listOf(1_784_032_200_000L, 1_784_032_200_000L, 1_784_118_600_000L),
        parser.parse(atom.toByteArray()).articles.map { it.publishedEpochMs },
    )
  }
}
