package pl.pogodnik.data.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Adresy serwerów wpisywane przez użytkownika (Nominatim, własny OSRM): wyłącznie HTTPS, z końcowym „/”. */
object HttpsEndpoint {

    /** Komunikat błędu albo `null`, gdy adres jest poprawny. Pusty tekst = adres domyślny (poprawny). */
    fun error(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val url = trimmed.toHttpUrlOrNull() ?: return "To nie jest poprawny adres (np. https://serwer.example/)."
        if (!url.isHttps) return "Dozwolone są tylko adresy HTTPS."
        if (url.query != null || url.fragment != null) return "Adres serwera nie może zawierać parametrów ani „#”."
        return null
    }

    /** Adres gotowy do budowania ścieżek (`…/` na końcu) albo [default], gdy tekst pusty lub niepoprawny. */
    fun parseOr(text: String, default: HttpUrl): HttpUrl {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || error(trimmed) != null) return default
        val url = trimmed.toHttpUrlOrNull() ?: return default
        return if (url.encodedPath.endsWith("/")) url else url.newBuilder().addPathSegment("").build()
    }
}
