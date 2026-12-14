package pl.pogodnik.data.backgrounds

import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.data.net.HttpStatusException
import pl.pogodnik.data.net.doubleOrNull
import pl.pogodnik.data.net.stringOrNull

enum class KieAiErrorReason(val userMessage: String) {
    INVALID_KEY("Klucz API kie.ai został odrzucony — sprawdź klucz w ustawieniach."),
    INSUFFICIENT_CREDITS("Brak wystarczających kredytów na koncie kie.ai."),
    TASK_FAILED("Generator kie.ai nie zdołał utworzyć obrazu."),
    TIMEOUT("Przekroczono czas oczekiwania na wynik z kie.ai."),
    INSECURE_URL("Adres wyniku nie używa szyfrowanego połączenia HTTPS."),
    NETWORK_ERROR("Błąd połączenia z kie.ai."),
}

class KieAiException(
    val reason: KieAiErrorReason,
    val detail: String? = null,
    cause: Throwable? = null,
) : IOException(detail ?: reason.userMessage, cause)

data class KieAiGenerationResult(
    val taskId: String,
    val creditsConsumed: Double?,
    val model: String,
)

/**
 * Klient HTTPS API kie.ai (zad. 4.2): sprawdzanie kredytów, tworzenie zadania generowania obrazu,
 * odpytywanie statusu z backoffem i bezpieczne pobranie wyniku po HTTPS.
 * Klucz użytkownika przekazywany wyłącznie w nagłówku `Authorization: Bearer …` (nigdy w URL ani logach).
 */
class KieAiClient(
    private val http: HttpJsonClient,
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL,
    private val allowInsecureForTests: Boolean = false,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val initialPollDelayMs: Long = 3_000L,
    private val maxPollDelayMs: Long = 10_000L,
    private val maxPolls: Int = 45,
) {
    /** Odczytuje bieżące saldo kredytów dla klucza użytkownika. */
    suspend fun credits(apiKey: String): Double {
        val key = apiKey.trim()
        if (key.isEmpty()) throw KieAiException(KieAiErrorReason.INVALID_KEY)
        val url = baseUrl.newBuilder().addPathSegments("chat/credit").build()
        val data = callData { http.get(url, authHeaders(key)) }
        val amount = (data as? JsonPrimitive)?.doubleOrNull
            ?: (data as? JsonObject)?.let { it["credit"].doubleOrNull() ?: it["credits"].doubleOrNull() ?: it["balance"].doubleOrNull() }
        return amount ?: throw KieAiException(KieAiErrorReason.NETWORK_ERROR, "Nieoczekiwana odpowiedź salda kredytów")
    }

    /**
     * Zleca wygenerowanie obrazu (9:16), czeka na zakończenie zadania i pobiera plik do [outputFile].
     * Przy każdym błędzie usuwa częściowo pobrany plik.
     *
     * [resumeTaskId] — zadanie zlecone przed przerwaniem pracy w tle (opłacone kredytami): najpierw czekamy na
     * jego wynik, a nowe zadanie tworzymy dopiero, gdy kie.ai go nie zna lub zgłosi błąd. [onTaskCreated]
     * dostaje identyfikator nowego zadania przed odpytywaniem, by dało się je wznowić po przerwaniu.
     */
    suspend fun generateImage(
        apiKey: String,
        prompt: String,
        outputFile: File,
        model: String = CityPromptBuilder.DEFAULT_MODEL,
        resumeTaskId: String? = null,
        onTaskCreated: suspend (taskId: String) -> Unit = {},
    ): KieAiGenerationResult {
        val key = apiKey.trim()
        if (key.isEmpty()) throw KieAiException(KieAiErrorReason.INVALID_KEY)
        if (!resumeTaskId.isNullOrBlank()) {
            try {
                return awaitResult(key, resumeTaskId, outputFile, model)
            } catch (e: KieAiException) {
                if (e.reason != KieAiErrorReason.TASK_FAILED && e.reason != KieAiErrorReason.TIMEOUT) throw e
            }
        }
        val createUrl = baseUrl.newBuilder().addPathSegments("jobs/createTask").build()
        val body = buildJsonObject {
            put("model", model)
            put("input", buildJsonObject {
                put("prompt", prompt)
                put("aspect_ratio", "9:16")
            })
        }
        val created = callData { http.post(createUrl, body, authHeaders(key)) } as? JsonObject
            ?: throw KieAiException(KieAiErrorReason.TASK_FAILED, "Brak danych zadania")
        val taskId = created["taskId"].stringOrNull()
            ?: throw KieAiException(KieAiErrorReason.TASK_FAILED, "Brak taskId w odpowiedzi kie.ai")
        onTaskCreated(taskId)
        return awaitResult(key, taskId, outputFile, model)
    }

    private suspend fun awaitResult(key: String, taskId: String, outputFile: File, model: String): KieAiGenerationResult {
        var delayMs = initialPollDelayMs
        repeat(maxPolls) {
            if (delayMs > 0) sleep(delayMs)
            val pollUrl = baseUrl.newBuilder()
                .addPathSegments("jobs/recordInfo")
                .addQueryParameter("taskId", taskId)
                .build()
            val info = callData { http.get(pollUrl, authHeaders(key)) } as? JsonObject
                ?: throw KieAiException(KieAiErrorReason.TASK_FAILED, "Brak statusu zadania $taskId")
            when (info["state"].stringOrNull()?.lowercase()) {
                "success" -> {
                    val resultUrl = extractResultUrl(info)
                        ?: throw KieAiException(KieAiErrorReason.TASK_FAILED, "Brak adresu obrazu w wyniku zadania $taskId")
                    if (!resultUrl.isHttps && !allowInsecureForTests) {
                        throw KieAiException(KieAiErrorReason.INSECURE_URL, "Wynik nie jest po HTTPS")
                    }
                    outputFile.parentFile?.mkdirs()
                    try {
                        val finalUrl = http.download(resultUrl, outputFile)
                        if (!finalUrl.isHttps && !allowInsecureForTests) {
                            outputFile.delete()
                            throw KieAiException(KieAiErrorReason.INSECURE_URL, "Przekierowanie poza HTTPS")
                        }
                    } catch (e: KieAiException) {
                        outputFile.delete()
                        throw e
                    } catch (e: Exception) {
                        outputFile.delete()
                        throw KieAiException(KieAiErrorReason.NETWORK_ERROR, e.message, e)
                    }
                    val credits = info["creditsConsumed"].doubleOrNull()
                    return KieAiGenerationResult(taskId = taskId, creditsConsumed = credits, model = model)
                }
                "fail", "failed", "error" -> {
                    val code = info["failCode"].stringOrNull().orEmpty()
                    val msg = info["failMsg"].stringOrNull().orEmpty()
                    val reason = classifyApiError(null, "$code $msg")
                    throw KieAiException(
                        if (reason == KieAiErrorReason.NETWORK_ERROR) KieAiErrorReason.TASK_FAILED else reason,
                        listOf(code, msg).filter { it.isNotBlank() }.joinToString(": ").ifBlank { "Zadanie nieudane" },
                    )
                }
                else -> {
                    delayMs = (delayMs * 1.4).toLong().coerceAtMost(maxPollDelayMs)
                }
            }
        }
        throw KieAiException(KieAiErrorReason.TIMEOUT, "Przekroczono limit oczekiwania dla zadania $taskId")
    }

    private suspend fun callData(block: suspend () -> JsonElement): JsonElement {
        val root = try {
            block()
        } catch (e: HttpStatusException) {
            val reason = when (e.code) {
                401, 403 -> KieAiErrorReason.INVALID_KEY
                402 -> KieAiErrorReason.INSUFFICIENT_CREDITS
                else -> KieAiErrorReason.NETWORK_ERROR
            }
            throw KieAiException(reason, "HTTP ${e.code}", e)
        } catch (e: KieAiException) {
            throw e
        } catch (e: Exception) {
            throw KieAiException(KieAiErrorReason.NETWORK_ERROR, e.message, e)
        }
        val obj = root as? JsonObject ?: throw KieAiException(KieAiErrorReason.NETWORK_ERROR, "Niepoprawny JSON z kie.ai")
        // kie.ai zwraca błędy biznesowe także jako HTTP 200 z innym polem `code`.
        val code = obj["code"]?.jsonPrimitive?.intOrNull
        if (code != 200) {
            val msg = obj["msg"].stringOrNull() ?: obj["message"].stringOrNull().orEmpty()
            throw KieAiException(classifyApiError(code, msg), "kie.ai code=$code $msg".trim())
        }
        return obj["data"] ?: throw KieAiException(KieAiErrorReason.NETWORK_ERROR, "Brak pola data")
    }

    private fun extractResultUrl(info: JsonObject): HttpUrl? {
        val raw = info["resultJson"]?.jsonPrimitive?.contentOrNull ?: return null
        val parsed = runCatching { AppJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val urls = parsed["resultUrls"] as? JsonArray ?: return null
        return urls.firstOrNull()?.jsonPrimitive?.contentOrNull?.toHttpUrlOrNull()
    }

    private fun classifyApiError(code: Int?, message: String): KieAiErrorReason {
        val m = message.lowercase()
        return when {
            code == 401 || code == 403 || "unauthorized" in m || "invalid api key" in m || "api key" in m ->
                KieAiErrorReason.INVALID_KEY
            code == 402 || "credit" in m || "insufficient" in m || "balance" in m ->
                KieAiErrorReason.INSUFFICIENT_CREDITS
            else -> KieAiErrorReason.TASK_FAILED
        }
    }

    private fun authHeaders(apiKey: String): Map<String, String> = mapOf("Authorization" to "Bearer $apiKey")

    companion object {
        val DEFAULT_BASE_URL: HttpUrl = "https://api.kie.ai/api/v1/".toHttpUrl()
    }
}
