package app.xpod.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.xpod.util.await
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private val Context.webDavStore by preferencesDataStore("webdav_sync")

const val DEFAULT_WEBDAV_REMOTE_FOLDER = "XPOD"
const val WEBDAV_SUBSCRIPTIONS_FILE = "subscriptions.opml"

data class WebDavConnection(
    val serverUrl: String = "",
    val username: String = "",
    val remoteFolder: String = DEFAULT_WEBDAV_REMOTE_FOLDER,
    val isConfigured: Boolean = false,
)

data class WebDavSyncReport(
    val pulledNew: Int,
    val pullFailures: Int,
    val uploadedTotal: Int,
)

class InvalidWebDavUrlException : IllegalArgumentException("WebDAV requires an HTTPS server URL")

class InvalidWebDavCredentialsException :
    IllegalArgumentException("WebDAV username and password are required")

class InvalidWebDavPathException : IllegalArgumentException("WebDAV remote folder is invalid")

class WebDavNotConfiguredException : IllegalStateException("WebDAV sync has not been configured")

class WebDavCredentialsDecryptionException(cause: Throwable) :
    IllegalStateException("Stored WebDAV password could not be decrypted", cause)

class WebDavHttpException(val statusCode: Int) :
    IOException("WebDAV request failed: HTTP $statusCode")

class WebDavRemoteFileNotFoundException : IOException("Remote OPML file not found on WebDAV server")

internal fun normalizeWebDavServerUrl(value: String): HttpUrl {
  val parsed = value.trim().toHttpUrlOrNull() ?: throw InvalidWebDavUrlException()
  if (
      parsed.scheme != "https" ||
          parsed.username.isNotEmpty() ||
          parsed.password.isNotEmpty() ||
          parsed.query != null ||
          parsed.fragment != null
  ) {
    throw InvalidWebDavUrlException()
  }
  val path = parsed.encodedPath.trimEnd('/')
  return parsed.newBuilder().encodedPath(if (path.isEmpty()) "/" else "$path/").build()
}

internal fun normalizeWebDavRemoteFolder(value: String): String {
  val trimmed = value.trim().replace('\\', '/').trim('/')
  if (trimmed.isEmpty()) return ""
  val segments = trimmed.split('/').filter(String::isNotEmpty)
  if (segments.any { it == "." || it == ".." }) {
    throw InvalidWebDavPathException()
  }
  return segments.joinToString("/")
}

internal fun resolveWebDavFileUrl(
    serverUrl: HttpUrl,
    remoteFolder: String,
    fileName: String,
): HttpUrl {
  val normalizedFolder = normalizeWebDavRemoteFolder(remoteFolder)
  val builder = serverUrl.newBuilder()
  if (normalizedFolder.isNotEmpty()) {
    normalizedFolder.split('/').forEach(builder::addPathSegment)
  }
  builder.addPathSegment(fileName)
  return builder.build()
}

@Singleton
class WebDavClient @Inject constructor(client: OkHttpClient) {
  private val apiClient =
      client.newBuilder().callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()

  suspend fun verify(serverUrl: HttpUrl, username: String, password: String) {
    val auth = Credentials.basic(username, password, StandardCharsets.UTF_8)
    val propfind =
        Request.Builder()
            .url(serverUrl)
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE))
            .header("Authorization", auth)
            .header("Depth", "0")
            .build()
    apiClient.newCall(propfind).await().use { response ->
      if (response.code in VERIFY_SUCCESS_CODES) return
      if (response.code != 405) throw WebDavHttpException(response.code)
    }

    val options =
        Request.Builder()
            .url(serverUrl)
            .method("OPTIONS", null)
            .header("Authorization", auth)
            .build()
    apiClient.newCall(options).await().use { response ->
      if (!response.isSuccessful) throw WebDavHttpException(response.code)
    }
  }

  suspend fun download(
      serverUrl: HttpUrl,
      remoteFolder: String,
      fileName: String,
      username: String,
      password: String,
  ): ByteArray? {
    val targetUrl = resolveWebDavFileUrl(serverUrl, remoteFolder, fileName)
    val auth = Credentials.basic(username, password, StandardCharsets.UTF_8)
    val request = Request.Builder().url(targetUrl).get().header("Authorization", auth).build()
    return apiClient.newCall(request).await().use { response ->
      when {
        response.code == 404 -> null
        !response.isSuccessful -> throw WebDavHttpException(response.code)
        else -> response.body.byteStream().use { readBytesAtMost(it, MAX_REMOTE_OPML_BYTES) }
      }
    }
  }

  suspend fun upload(
      serverUrl: HttpUrl,
      remoteFolder: String,
      fileName: String,
      username: String,
      password: String,
      bytes: ByteArray,
  ) {
    val normalizedFolder = normalizeWebDavRemoteFolder(remoteFolder)
    val auth = Credentials.basic(username, password, StandardCharsets.UTF_8)
    if (normalizedFolder.isNotEmpty()) {
      ensureCollections(serverUrl, normalizedFolder.split('/'), auth)
    }
    val targetUrl = resolveWebDavFileUrl(serverUrl, normalizedFolder, fileName)
    val request =
        Request.Builder()
            .url(targetUrl)
            .put(bytes.toRequestBody(OPML_MEDIA_TYPE))
            .header("Authorization", auth)
            .build()
    apiClient.newCall(request).await().use { response ->
      if (response.code !in UPLOAD_SUCCESS_CODES) throw WebDavHttpException(response.code)
    }
  }

  private suspend fun ensureCollections(
      serverUrl: HttpUrl,
      directorySegments: List<String>,
      auth: String,
  ) {
    val builder = serverUrl.newBuilder()
    for (segment in directorySegments) {
      builder.addPathSegment(segment)
      val dirUrl = builder.build()
      val request =
          Request.Builder()
              .url(dirUrl)
              .method("MKCOL", ByteArray(0).toRequestBody(null))
              .header("Authorization", auth)
              .build()
      apiClient.newCall(request).await().use { response ->
        // 201 Created, 405 Method Not Allowed (already exists), 301/200/204.
        if (response.code !in MKCOL_ALLOWED_CODES) {
          throw WebDavHttpException(response.code)
        }
      }
    }
  }

  private companion object {
    const val CALL_TIMEOUT_SECONDS = 30L
    const val MAX_REMOTE_OPML_BYTES = 10 * 1024 * 1024
    val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
    val OPML_MEDIA_TYPE = "text/x-opml; charset=utf-8".toMediaType()
    val VERIFY_SUCCESS_CODES = setOf(200, 204, 207)
    val UPLOAD_SUCCESS_CODES = setOf(200, 201, 204)
    val MKCOL_ALLOWED_CODES = setOf(200, 201, 204, 301, 405)
    const val PROPFIND_BODY =
        """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
  }
}

@Singleton
class WebDavSyncRepository
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val client: WebDavClient,
    private val subscriptions: SubscriptionRepository,
) {
  private val cipher = WebDavCredentialCipher()

  val connection: Flow<WebDavConnection> =
      context.webDavStore.data.map { prefs ->
        val serverUrl = prefs[SERVER_URL].orEmpty()
        val username = prefs[USERNAME].orEmpty()
        val remoteFolder = prefs[REMOTE_FOLDER] ?: DEFAULT_WEBDAV_REMOTE_FOLDER
        val hasPassword = !prefs[ENCRYPTED_PASSWORD].isNullOrBlank()
        WebDavConnection(
            serverUrl = serverUrl,
            username = username,
            remoteFolder = remoteFolder,
            isConfigured = serverUrl.isNotBlank() && username.isNotBlank() && hasPassword,
        )
      }

  suspend fun connect(
      serverUrl: String,
      username: String,
      password: String,
      remoteFolder: String,
  ) =
      withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeWebDavServerUrl(serverUrl)
        val normalizedUser = username.trim()
        val normalizedFolder = normalizeWebDavRemoteFolder(remoteFolder)
        val effectivePassword = password.ifEmpty {
          val stored = context.webDavStore.data.first()[ENCRYPTED_PASSWORD]
          if (stored.isNullOrBlank()) throw InvalidWebDavCredentialsException()
          decryptPassword(stored)
        }
        if (normalizedUser.isEmpty() || effectivePassword.isEmpty()) {
          throw InvalidWebDavCredentialsException()
        }
        client.verify(normalizedUrl, normalizedUser, effectivePassword)
        val encrypted = cipher.encrypt(effectivePassword)
        context.webDavStore.edit { prefs ->
          prefs[SERVER_URL] = normalizedUrl.toString()
          prefs[USERNAME] = normalizedUser
          prefs[REMOTE_FOLDER] = normalizedFolder
          prefs[ENCRYPTED_PASSWORD] = encrypted
        }
      }

  suspend fun disconnect() =
      withContext(Dispatchers.IO) {
        context.webDavStore.edit { it.clear() }
        runCatching { cipher.deleteKey() }
      }

  suspend fun uploadSubscriptions(): Int =
      withContext(Dispatchers.IO) {
        val creds = requireCredentials()
        val (bytes, count) = subscriptions.exportOpmlBytes()
        client.upload(
            creds.serverUrl,
            creds.remoteFolder,
            WEBDAV_SUBSCRIPTIONS_FILE,
            creds.username,
            creds.password,
            bytes,
        )
        count
      }

  suspend fun downloadAndMergeSubscriptions(): OpmlImportReport =
      withContext(Dispatchers.IO) {
        val creds = requireCredentials()
        val remoteBytes =
            client.download(
                creds.serverUrl,
                creds.remoteFolder,
                WEBDAV_SUBSCRIPTIONS_FILE,
                creds.username,
                creds.password,
            ) ?: throw WebDavRemoteFileNotFoundException()
        subscriptions.importMissingOpml(ByteArrayInputStream(remoteBytes)).getOrThrow()
      }

  suspend fun syncSubscriptions(): WebDavSyncReport =
      withContext(Dispatchers.IO) {
        val creds = requireCredentials()
        val remoteBytes =
            client.download(
                creds.serverUrl,
                creds.remoteFolder,
                WEBDAV_SUBSCRIPTIONS_FILE,
                creds.username,
                creds.password,
            )
        val importReport =
            if (remoteBytes != null && remoteBytes.isNotEmpty()) {
              subscriptions.importMissingOpml(ByteArrayInputStream(remoteBytes)).getOrThrow()
            } else {
              OpmlImportReport(attempted = 0, imported = 0, failures = emptyList())
            }
        val (mergedBytes, totalCount) = subscriptions.exportOpmlBytes()
        client.upload(
            creds.serverUrl,
            creds.remoteFolder,
            WEBDAV_SUBSCRIPTIONS_FILE,
            creds.username,
            creds.password,
            mergedBytes,
        )
        WebDavSyncReport(
            pulledNew = importReport.imported,
            pullFailures = importReport.failures.size,
            uploadedTotal = totalCount,
        )
      }

  private suspend fun requireCredentials(): StoredWebDavCredentials {
    val prefs = context.webDavStore.data.first()
    val rawUrl = prefs[SERVER_URL]?.takeIf(String::isNotBlank)
    val username = prefs[USERNAME]?.takeIf(String::isNotBlank)
    val encryptedPassword = prefs[ENCRYPTED_PASSWORD]?.takeIf(String::isNotBlank)
    if (rawUrl == null || username == null || encryptedPassword == null) {
      throw WebDavNotConfiguredException()
    }
    val remoteFolder =
        normalizeWebDavRemoteFolder(prefs[REMOTE_FOLDER] ?: DEFAULT_WEBDAV_REMOTE_FOLDER)
    return StoredWebDavCredentials(
        serverUrl = normalizeWebDavServerUrl(rawUrl),
        username = username,
        password = decryptPassword(encryptedPassword),
        remoteFolder = remoteFolder,
    )
  }

  private fun decryptPassword(encrypted: String): String =
      try {
        cipher.decrypt(encrypted)
      } catch (error: Throwable) {
        throw WebDavCredentialsDecryptionException(error)
      }

  private data class StoredWebDavCredentials(
      val serverUrl: HttpUrl,
      val username: String,
      val password: String,
      val remoteFolder: String,
  )

  private companion object {
    val SERVER_URL = stringPreferencesKey("server_url")
    val USERNAME = stringPreferencesKey("username")
    val REMOTE_FOLDER = stringPreferencesKey("remote_folder")
    val ENCRYPTED_PASSWORD = stringPreferencesKey("encrypted_password")
  }
}

private class WebDavCredentialCipher {
  fun encrypt(value: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key())
    val encoder = Base64.getUrlEncoder().withoutPadding()
    return listOf(
            FORMAT_VERSION,
            encoder.encodeToString(cipher.iv),
            encoder.encodeToString(cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))),
        )
        .joinToString(":")
  }

  fun decrypt(value: String): String {
    val parts = value.split(':')
    require(parts.size == 3 && parts[0] == FORMAT_VERSION) { "Unsupported credential format" }
    val decoder = Base64.getUrlDecoder()
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(
        Cipher.DECRYPT_MODE,
        key(),
        GCMParameterSpec(GCM_TAG_LENGTH_BITS, decoder.decode(parts[1])),
    )
    return String(cipher.doFinal(decoder.decode(parts[2])), StandardCharsets.UTF_8)
  }

  @Synchronized
  private fun key(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
    (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let {
      return it
    }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE).run {
      init(
          KeyGenParameterSpec.Builder(
                  KEY_ALIAS,
                  KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
              )
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
              .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
              .build()
      )
      generateKey()
    }
  }

  @Synchronized
  fun deleteKey() {
    KeyStore.getInstance(ANDROID_KEY_STORE).apply {
      load(null)
      if (containsAlias(KEY_ALIAS)) deleteEntry(KEY_ALIAS)
    }
  }

  private companion object {
    const val ANDROID_KEY_STORE = "AndroidKeyStore"
    const val KEY_ALIAS = "app.xpod.webdav.password.v1"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val GCM_TAG_LENGTH_BITS = 128
    const val FORMAT_VERSION = "v1"
  }
}
