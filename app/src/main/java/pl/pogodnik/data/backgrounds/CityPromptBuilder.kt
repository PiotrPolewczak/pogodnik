package pl.pogodnik.data.backgrounds

import java.text.Normalizer
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherIconCategory

/**
 * Modele generowania obrazów obsługiwane przez API `kie.ai` dla teł konkretnych miast użytkownika (BYOK).
 * Domyślny [NANO_BANANA_2] dobrze rozpoznaje architekturę europejskich/polskich miast; [Z_IMAGE] zostaje
 * jako opcja oszczędna (0,8 kr./obraz).
 */
enum class CityBackgroundModel(
    val id: String,
    val label: String,
    val creditsPerImage: Double,
) {
    NANO_BANANA_2("nano-banana-2", "Nano Banana 2 (dokładne miasta)", 8.0),
    NANO_BANANA_2_LITE("nano-banana-2-lite", "Nano Banana 2 Lite", 4.0),
    Z_IMAGE("z-image", "Z-Image (oszczędny)", 0.8);

    companion object {
        fun fromId(id: String?): CityBackgroundModel =
            entries.firstOrNull { it.id == id } ?: NANO_BANANA_2
    }
}

/**
 * Zamknięty szablon promptu dla teł miejskich (spec `city-custom-backgrounds`):
 * - brak wolnego pola tekstowego użytkownika (zgodność z polityką treści AI Google Play),
 * - nazwa miasta i jego rozpoznawalna architektura trafiają na początek promptu (nie na koniec),
 * - urzędowe prefiksy („Województwo …”) są pomijane, a dla głównych polskich miast dodajemy zamknięte
 *   wskazówki architektoniczne, by model nie podstawiał generycznych wież z innych stolic,
 * - bez frazy „mobile app background” (powodowała zaokrąglone rogi ramki telefonu).
 */
object CityPromptBuilder {

    val DEFAULT_MODEL: String = CityBackgroundModel.NANO_BANANA_2.id

    private const val FRAME =
        "Full-bleed vertical 9:16 composition without border, text or frame. " +
            "The upper two thirds is a calm, smooth, open sky; the city skyline stays low along the bottom third and is slightly darker."

    private val STYLE_LEAD: Map<String, String> = mapOf(
        "painterly" to "Digital painting illustration with soft visible brush strokes, not a photograph.",
        "minimal" to "Minimalist flat vector illustration, not a photograph.",
        "city" to "Atmospheric painterly digital illustration, not a photograph.",
        "photo" to "Realistic wide-angle landscape photograph, natural colours, gentle atmospheric haze.",
    )

    private val STYLE_DETAIL: Map<String, String> = mapOf(
        "photo" to "Authentic real-world architectural details, shallow depth, subtle film grain.",
        "minimal" to "Clean layered silhouettes of the characteristic buildings, smooth colour gradients, geometric simplicity.",
        "city" to "Characteristic roofs, spires and landmarks rendered as soft atmospheric painterly silhouettes.",
        "painterly" to "Soft muted palette, smooth gradients, subtle brush texture and atmospheric perspective.",
    )

    private fun sceneText(category: WeatherIconCategory, isDay: Boolean): String = when (category) {
        WeatherIconCategory.CLEAR -> if (isDay) {
            "Clear deep-blue sky, bright sun low above the horizon at one side, crisp clean daylight."
        } else {
            "Clear starry night sky, thin crescent moon, deep navy and indigo tones."
        }
        WeatherIconCategory.PARTLY_CLOUDY -> if (isDay) {
            "Blue sky with a few scattered soft cumulus clouds, sunlight breaking through."
        } else {
            "Moonlit night with scattered soft clouds lit by the moon, navy tones."
        }
        WeatherIconCategory.OVERCAST, WeatherIconCategory.UNKNOWN -> if (isDay) {
            "Uniform soft grey overcast sky, flat diffuse light, muted colours."
        } else {
            "Dark overcast night, heavy low clouds faintly lit from below, charcoal and slate tones."
        }
        WeatherIconCategory.FOG -> if (isDay) {
            "Dense fog, buildings and trees fading into pale mist, very low contrast."
        } else {
            "Foggy night, dark silhouettes dissolving into grey-blue mist, faint diffuse glow."
        }
        WeatherIconCategory.DRIZZLE -> if (isDay) {
            "Light drizzle, damp air, soft grey sky, very fine rain, wet reflections."
        } else {
            "Night drizzle, fine rain visible in a faint glow, dark blue-grey tones."
        }
        WeatherIconCategory.RAIN -> if (isDay) {
            "Steady rain from dark grey clouds, visible rain streaks, wet reflections."
        } else {
            "Rainy night, dark clouds, rain streaks catching faint warm city lights, wet reflections."
        }
        WeatherIconCategory.FREEZING_PRECIP -> if (isDay) {
            "Freezing rain, ice-glazed trees and roofs, cold blue-grey light."
        } else {
            "Icy night, frozen glazed roofs and branches glinting, cold dark blue tones."
        }
        WeatherIconCategory.SNOW -> if (isDay) {
            "Gentle snowfall, snow-covered roofs and trees, soft white and pale blue tones."
        } else {
            "Snowy night, falling snowflakes, snow-covered skyline under a dark blue sky."
        }
        WeatherIconCategory.THUNDERSTORM -> if (isDay) {
            "Dramatic thunderstorm, towering dark cumulonimbus, a distant lightning bolt, heavy rain curtain."
        } else {
            "Night thunderstorm, dark sky, a bright distant lightning bolt illuminating the clouds."
        }
    }

    /** Buduje deterministyczny prompt wyłącznie ze zweryfikowanych metadanych zapisanego miasta. */
    fun build(
        city: SavedCity,
        style: String,
        scene: BackgroundScene,
        model: String = DEFAULT_MODEL,
    ): String = build(city.name, city.region, city.countryCode, style, scene, model)

    fun build(
        cityName: String,
        region: String?,
        countryCode: String?,
        style: String,
        scene: BackgroundScene,
        model: String = DEFAULT_MODEL,
    ): String {
        val place = formatPlace(cityName, region, countryCode)
        val landmarks = landmarksFor(cityName, countryCode)
        val normalizedStyle = style.takeIf { it in STYLE_LEAD } ?: "city"
        val lead = STYLE_LEAD.getValue(normalizedStyle)
        val detail = STYLE_DETAIL.getValue(normalizedStyle)
        val time = if (scene.isDay) "Daytime." else "Night time, dark sky, low light."
        val citySubject = if (landmarks != null) {
            "Distant panoramic skyline of $place featuring $landmarks along the bottom third."
        } else {
            "Authentic distant panoramic skyline and local architecture of $place along the bottom third, " +
                "characteristic historic roofs, church towers and low-rise urban buildings."
        }
        // Z-Image wrażliwiej reaguje na porę dnia i pogodę tuż po stylu; oba warianty stawiają miasto przed kadrowaniem.
        return if (model == CityBackgroundModel.Z_IMAGE.id) {
            "$lead $time ${sceneText(scene.category, scene.isDay)} $citySubject $FRAME $detail"
        } else {
            "$lead $time $citySubject ${sceneText(scene.category, scene.isDay)} $FRAME $detail"
        }
    }

    internal fun formatPlace(cityName: String, region: String?, countryCode: String?): String {
        val name = sanitizeText(cityName, 60).ifBlank { "Central European city" }
        val reg = region
            ?.let { sanitizeText(it, 40) }
            ?.takeIf {
                it.isNotBlank() &&
                    !it.equals(name, ignoreCase = true) &&
                    !it.lowercase().startsWith("województwo") &&
                    !it.lowercase().startsWith("wojewodztwo")
            }
        val country = countryCode?.trim()?.uppercase()?.let { COUNTRY_NAMES[it] ?: it.takeIf { c -> c.length == 2 } }
        return listOfNotNull(name, reg, country).joinToString(", ")
    }

    internal fun landmarksFor(cityName: String, countryCode: String?): String? {
        val cc = countryCode?.trim()?.uppercase()
        if (cc != null && cc != "PL") return null
        return POLISH_CITY_LANDMARKS[normalizeKey(cityName)]
    }

    internal fun normalizeKey(raw: String): String {
        val replaced = raw.lowercase()
            .replace('ł', 'l')
            .replace('ą', 'a')
            .replace('ć', 'c')
            .replace('ę', 'e')
            .replace('ń', 'n')
            .replace('ó', 'o')
            .replace('ś', 's')
            .replace('ź', 'z')
            .replace('ż', 'z')
        val decomposed = Normalizer.normalize(replaced, Normalizer.Form.NFD).replace(DIACRITICS, "")
        return decomposed.replace(NON_ALNUM, " ").trim()
    }

    private fun sanitizeText(raw: String, maxLen: Int): String =
        raw.replace(CONTROL_OR_SYNTAX, " ").replace(MULTI_SPACE, " ").trim().take(maxLen)

    private val CONTROL_OR_SYNTAX = Regex("[\\p{Cntrl}\"'`{}\\[\\]<>\\\\]+")
    private val MULTI_SPACE = Regex("\\s+")
    private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    /**
     * Zamknięty słownik rozpoznawalnych motywów architektonicznych dla dużych polskich miast —
     * zapobiega podstawianiu przez model obcych ikon (np. berlińskiej wieży TV dla Łodzi).
     */
    private val POLISH_CITY_LANDMARKS: Map<String, String> = mapOf(
        "lodz" to "19th-century red-brick textile factories of Manufaktura and Księży Młyn, " +
            "the slender neo-Gothic spire of the Archcathedral of St. Stanislaus Kostka, " +
            "eclectic tenement roofs along Piotrkowska Street, and the red-brick chimneys of EC1 power plant, " +
            "low flat industrial-historic skyline",
        "krakow" to "Wawel Royal Castle and Cathedral on the hill, St. Mary's Basilica twin unequal Gothic towers, " +
            "red-tiled Old Town roofs and Cloth Hall along the Vistula river",
        "warszawa" to "the Palace of Culture and Science, modern glass skyscrapers of Śródmieście and Varso Tower, " +
            "and the red-tiled Old Town roofs along the Vistula river",
        "warsaw" to "the Palace of Culture and Science, modern glass skyscrapers of Śródmieście and Varso Tower, " +
            "and the red-tiled Old Town roofs along the Vistula river",
        "gdansk" to "massive red-brick St. Mary's Basilica, the medieval Crane (Żuraw) and narrow colourful " +
            "tenement gables along the Motława waterfront with distant shipyard cranes",
        "wroclaw" to "the twin Gothic spires of Wrocław Cathedral on Ostrów Tumski, bridges over the Odra river, " +
            "colourful Old Town gables and Sky Tower in the distance",
        "poznan" to "the Renaissance Town Hall tower, Cathedral spires on Ostrów Tumski, " +
            "colourful Old Market tenement roofs and the Imperial Castle tower",
        "szczecin" to "Wały Chrobrego embankment terraces, the Pomeranian Dukes' Castle and St. James Cathedral spire along the Odra river",
        "katowice" to "the saucer-shaped Spodek arena, modern Silesian skyline towers, and historic red-brick Nikiszowiec roofs",
        "lublin" to "Lublin Castle with its round donjon on the hill, the Trinitarian Tower and Renaissance Old Town roofs",
        "torun" to "medieval red-brick Gothic churches, Leaning Tower and Old Town defensive walls overlooking the Vistula river",
        "bydgoszcz" to "historic timber-framed granaries (Spichrze) and Mill Island along the Brda river",
        "bialystok" to "Branicki Palace silhouette and the neo-Gothic twin towers of Białystok Cathedral",
        "gdynia" to "Sea Towers modernist waterfront skyline, harbour cranes and Baltic Sea coastline",
        "sopot" to "wooden Baltic Sea pier, historic Grand Hotel and forested Tri-City hills",
        "zakopane" to "wooden Zakopane-style highland roofs framed by the dramatic silhouette of Giewont and the Tatra Mountains",
        "rzeszow" to "Rzeszów Castle, Old Town roofs and the modern Tadeusz Mazowiecki cable-stayed bridge",
        "olsztyn" to "Gothic red-brick Warmian Chapter Castle and St. James Cathedral surrounded by forests and lakes",
        "kielce" to "Baroque Palace of the Kraków Bishops on Castle Hill and the wooded Świętokrzyskie Hills",
        "opole" to "Piast Tower, Cathedral twin spires and colourful tenement houses along the Odra river",
        "czestochowa" to "the tall slender bell tower of Jasna Góra Monastery rising above the city roofs",
    )

    private val COUNTRY_NAMES = mapOf(
        "PL" to "Poland",
        "DE" to "Germany",
        "CZ" to "Czechia",
        "SK" to "Slovakia",
        "AT" to "Austria",
        "FR" to "France",
        "IT" to "Italy",
        "ES" to "Spain",
        "GB" to "United Kingdom",
        "UK" to "United Kingdom",
        "NL" to "Netherlands",
        "BE" to "Belgium",
        "CH" to "Switzerland",
        "SE" to "Sweden",
        "NO" to "Norway",
        "DK" to "Denmark",
        "HR" to "Croatia",
        "GR" to "Greece",
        "PT" to "Portugal",
        "US" to "United States",
    )
}
