package voice.core.podcast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
private data class ItunesSearchResponse(
  val resultCount: Int = 0,
  val results: List<ItunesPodcastDto> = emptyList(),
)

@Serializable
private data class ItunesPodcastDto(
  val collectionName: String = "",
  val trackName: String = "",
  val artistName: String = "",
  val feedUrl: String = "",
  val artworkUrl600: String = "",
  val artworkUrl100: String = "",
  val primaryGenreName: String = "",
  val trackCount: Int = 0,
)

public class PodcastHttpClient internal constructor(
  private val okHttpClient: OkHttpClient,
  private val itunesSearchBaseUrl: String = ITUNES_SEARCH_URL,
) {

  private val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
  }

  public suspend fun fetchXml(url: String): String = withContext(Dispatchers.IO) {
    if (!PodcastIds.isSupportedHttpUrl(url)) {
      throw PodcastException("订阅源链接必须是 http:// 或 https:// 地址")
    }
    val request = Request.Builder()
      .url(url)
      .header("User-Agent", USER_AGENT)
      .header("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*")
      .build()
    try {
      okHttpClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
          throw PodcastException("请求订阅源失败：HTTP ${response.code}")
        }
        val source = response.body.source()
        source.request(MAX_FEED_BYTES + 1)
        if (source.buffer.size > MAX_FEED_BYTES) {
          throw PodcastException("订阅源内容超过 ${MAX_FEED_BYTES / 1024 / 1024}MB 上限")
        }
        val bytes = source.readByteArray()
        val charset = response.body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        String(bytes, charset)
      }
    } catch (e: PodcastException) {
      throw e
    } catch (e: IOException) {
      throw PodcastException("网络请求失败：${e.message ?: "请检查网络连接"}", e)
    }
  }

  public suspend fun searchDirectory(
    query: String,
    limit: Int = 25,
  ): List<PodcastSearchItem> = withContext(Dispatchers.IO) {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return@withContext emptyList()
    val url = itunesSearchBaseUrl.toHttpUrl().newBuilder()
      .addQueryParameter("media", "podcast")
      .addQueryParameter("entity", "podcast")
      .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
      .addQueryParameter("term", trimmed)
      .build()
    val request = Request.Builder()
      .url(url)
      .header("User-Agent", USER_AGENT)
      .build()
    try {
      okHttpClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
          throw PodcastException("搜索播客目录失败：HTTP ${response.code}")
        }
        val body = response.body.string()
        val decoded = json.decodeFromString(ItunesSearchResponse.serializer(), body)
        decoded.results.mapNotNull { dto ->
          val feedUrl = dto.feedUrl.trim()
          if (!PodcastIds.isSupportedHttpUrl(feedUrl)) return@mapNotNull null
          val title = dto.collectionName.ifBlank { dto.trackName }.trim()
          if (title.isEmpty()) return@mapNotNull null
          PodcastSearchItem(
            title = title,
            author = dto.artistName.trim(),
            feedUrl = PodcastIds.normalizeFeedUrl(feedUrl),
            coverUrl = dto.artworkUrl600.ifBlank { dto.artworkUrl100 }.trim(),
            genre = dto.primaryGenreName.trim(),
            trackCount = dto.trackCount.coerceAtLeast(0),
          )
        }.distinctBy { it.feedId }
      }
    } catch (e: PodcastException) {
      throw e
    } catch (e: IOException) {
      throw PodcastException("搜索请求失败：${e.message ?: "请检查网络连接"}", e)
    }
  }

  public companion object {
    public const val USER_AGENT: String = "Timbre/3.5.0 (Android; Podcast)"
    private const val ITUNES_SEARCH_URL = "https://itunes.apple.com/search"
    private const val MAX_FEED_BYTES = 16L * 1024 * 1024

    public fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .callTimeout(45, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }
}
