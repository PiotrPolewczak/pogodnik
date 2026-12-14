package pl.pogodnik.data.net

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Wspólna, tolerancyjna konfiguracja JSON dla wszystkich publicznych API i plików cache. */
val AppJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
    encodeDefaults = true
}

class HttpStatusException(val code: Int, url: HttpUrl) : IOException("HTTP $code dla ${url.redact()}")

/** Tworzy klienta z krótkimi timeoutami i identyfikującym nagłówkiem `User-Agent` (wymagany przez MET Norway i Nominatim). */
fun createHttpClient(userAgent: String): OkHttpClient =
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
        }
        .build()

/** Minimalny klient GET → [JsonElement]; parsowanie odpowiedzi należy do klientów poszczególnych źródeł. */
class HttpJsonClient(
    private val client: OkHttpClient,
    private val json: Json = AppJson,
) {
    suspend fun get(url: HttpUrl, headers: Map<String, String> = emptyMap()): JsonElement =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).apply {
                headers.forEach { (name, value) -> header(name, value) }
            }.build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code, url)
                json.parseToJsonElement(response.body.string())
            }
        }

    /**
     * GET warunkowy (MET Norway): wysyła `If-Modified-Since`, zwraca treść albo [ConditionalResponse.notModified]
     * przy 304 oraz nagłówki `Expires`/`Last-Modified` do zaplanowania następnego zapytania.
     */
    suspend fun getConditional(url: HttpUrl, ifModifiedSince: String?): ConditionalResponse =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).apply { ifModifiedSince?.let { header("If-Modified-Since", it) } }.build()
            client.newCall(request).execute().use { response ->
                val expires = response.headers.getDate("Expires")?.time
                val lastModified = response.header("Last-Modified")
                when {
                    response.code == 304 -> ConditionalResponse(null, expires, lastModified ?: ifModifiedSince)
                    !response.isSuccessful -> throw HttpStatusException(response.code, url)
                    else -> ConditionalResponse(json.parseToJsonElement(response.body.string()), expires, lastModified)
                }
            }
        }

    /**
     * Pobranie pliku (APK aktualizacji) strumieniowo do [target]. Review 🔴4: wspólny klient ma `callTimeout` 25 s —
     * za mało na kilkadziesiąt MB przez LTE, więc pochodny klient z dłuższymi limitami; przekierowania bez zmiany
     * schematu (HTTPS → HTTP zablokowane). @return adres końcowy po przekierowaniach (do sprawdzenia HTTPS).
     */
    suspend fun download(url: HttpUrl, target: java.io.File): HttpUrl =
        withContext(Dispatchers.IO) {
            val downloader = client.newBuilder()
                .callTimeout(5, java.util.concurrent.TimeUnit.MINUTES)
                .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                .followSslRedirects(false)
                .build()
            downloader.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code, url)
                target.outputStream().use { out -> response.body.byteStream().copyTo(out) }
                response.request.url
            }
        }

    /** Adres docelowy po przekierowaniach (skrócone linki `maps.app.goo.gl`); treść odpowiedzi jest pomijana. */
    suspend fun resolveRedirects(url: HttpUrl): HttpUrl =
        withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url(url).build()).execute().use { it.request.url }
        }

    /** POST z treścią JSON (np. OpenRouteService — zad. 2.3). */
    suspend fun post(url: HttpUrl, body: JsonElement, headers: Map<String, String> = emptyMap()): JsonElement =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url)
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw HttpStatusException(response.code, url)
                json.parseToJsonElement(response.body.string())
            }
        }
}

/** Wynik [HttpJsonClient.getConditional]: `body == null` oznacza 304 (dane bez zmian). */
data class ConditionalResponse(
    val body: JsonElement?,
    val expiresEpochMillis: Long?,
    val lastModified: String?,
) {
    val notModified: Boolean get() = body == null
}
