package app.xpod.data

import android.content.Context
import android.net.Uri
import app.xpod.util.runCatchingCancellable
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser

sealed interface ParsedSubscription {
  data class Podcast(val feed: ParsedFeed) : ParsedSubscription

  data class Articles(val feed: ParsedArticleFeed) : ParsedSubscription
}

class SubscriptionFeedParser
@Inject
constructor(
    private val podcastParser: FeedParser,
    private val articleParser: ArticleFeedParser,
) {
  fun parse(bytes: ByteArray, sourceUrl: String): ParsedSubscription {
    if (rootElementName(bytes) == "feed") {
      return ParsedSubscription.Articles(articleParser.parse(bytes, sourceUrl))
    }
    val podcast = runCatching { podcastParser.parse(bytes) }
    podcast
        .getOrNull()
        ?.takeIf { it.episodes.isNotEmpty() }
        ?.let {
          return ParsedSubscription.Podcast(it)
        }

    val articles = runCatching { articleParser.parse(bytes, sourceUrl) }
    articles
        .getOrNull()
        ?.takeIf { it.articles.isNotEmpty() }
        ?.let {
          return ParsedSubscription.Articles(it)
        }

    // Preserve support for valid podcast feeds that have not published an episode yet.
    podcast.getOrNull()?.let {
      return ParsedSubscription.Podcast(it)
    }
    articles.getOrNull()?.let {
      return ParsedSubscription.Articles(it)
    }

    throw unsupportedFeed(podcast.exceptionOrNull(), articles.exceptionOrNull())
  }

  private fun rootElementName(bytes: ByteArray): String? =
      runCatching {
            val parser = newHardenedXmlPullParser(bytes)
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
              if (parser.eventType == XmlPullParser.START_TAG)
                  return@runCatching parser.name.lowercase()
              parser.next()
            }
            null
          }
          .getOrNull()

  private fun unsupportedFeed(podcastError: Throwable?, articleError: Throwable?): Throwable {
    val error = IllegalArgumentException("Unsupported podcast or article feed", podcastError)
    if (articleError != null && articleError !== podcastError) error.addSuppressed(articleError)
    return error
  }
}

data class OpmlImportFailure(val url: String, val error: Throwable)

data class OpmlImportReport(
    val attempted: Int,
    val imported: Int,
    val failures: List<OpmlImportFailure>,
)

@Singleton
class SubscriptionRepository
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val feedFetcher: FeedFetcher,
    private val parser: SubscriptionFeedParser,
    private val podcasts: PodcastRepository,
    private val reader: ReaderRepository,
) {
  suspend fun addOrRefresh(url: String): Result<Unit> =
      withContext(Dispatchers.IO) {
        runCatchingCancellable {
          when (
              val parsed = parser.parse(feedFetcher.fetch(url, FeedRequestType.Subscription), url)
          ) {
            is ParsedSubscription.Podcast -> podcasts.save(url, parsed.feed)
            is ParsedSubscription.Articles -> {
              reader.save(url, parsed.feed)
              podcasts.removeEmptySubscription(url)
            }
          }
        }
      }

  suspend fun importOpml(uri: Uri): Result<OpmlImportReport> =
      withContext(Dispatchers.IO) {
        runCatchingCancellable {
          requireNotNull(context.contentResolver.openInputStream(uri)) {
                "Unable to open the selected OPML file"
              }
              .use { importOpml(it).getOrThrow() }
        }
      }

  suspend fun exportOpml(uri: Uri): Result<Unit> =
      withContext(Dispatchers.IO) {
        runCatchingCancellable {
          requireNotNull(context.contentResolver.openOutputStream(uri)) {
                "Unable to open the selected OPML file"
              }
              .use { podcasts.exportOpml(it, reader.allFeeds()) }
        }
      }

  suspend fun importOpml(input: InputStream): Result<OpmlImportReport> =
      importOpml(input, skipExisting = false)

  suspend fun importMissingOpml(input: InputStream): Result<OpmlImportReport> =
      importOpml(input, skipExisting = true)

  suspend fun exportOpmlBytes(): Pair<ByteArray, Int> =
      withContext(Dispatchers.IO) {
        val allPodcasts = podcasts.allPodcasts()
        val allArticleFeeds = reader.allFeeds()
        val output = java.io.ByteArrayOutputStream()
        OpmlCodec.write(output, allPodcasts, allArticleFeeds)
        output.toByteArray() to (allPodcasts.size + allArticleFeeds.size)
      }

  private suspend fun importOpml(
      input: InputStream,
      skipExisting: Boolean,
  ): Result<OpmlImportReport> =
      withContext(Dispatchers.IO) {
        runCatchingCancellable {
          val urls = OpmlCodec.read(input)
          val targetUrls =
              if (skipExisting) {
                val existingUrls =
                    podcasts.allPodcasts().mapTo(mutableSetOf()) { it.feedUrl } +
                        reader.allFeeds().mapTo(mutableSetOf()) { it.feedUrl }
                urls.filterNot(existingUrls::contains)
              } else {
                urls
              }
          val concurrency = Semaphore(MAX_CONCURRENT_IMPORTS)
          val results = coroutineScope {
            targetUrls
                .map { url ->
                  async {
                    val result = concurrency.withPermit { addOrRefresh(url) }
                    url to result
                  }
                }
                .awaitAll()
          }
          val failures = results.mapNotNull { (url, result) ->
            result.exceptionOrNull()?.let { OpmlImportFailure(url, it) }
          }
          OpmlImportReport(
              attempted = targetUrls.size,
              imported = targetUrls.size - failures.size,
              failures = failures,
          )
        }
      }

  private companion object {
    const val MAX_CONCURRENT_IMPORTS = 4
  }
}
