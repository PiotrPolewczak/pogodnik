package pl.pogodnik.domain.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Identyfikator modelu odporny na wartości wycofane w nowszych wersjach (np. `ICM_UM`, usunięty przy publikacji):
 * nieznana nazwa w zapisanych ustawieniach, migawce czy pliku importu daje domyślny model [WeatherModelId.ICON_SEAMLESS]
 * zamiast błędu odczytu całego dokumentu.
 */
object WeatherModelIdSerializer : KSerializer<WeatherModelId> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("pl.pogodnik.WeatherModelId", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: WeatherModelId) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): WeatherModelId = byName(decoder.decodeString()) ?: WeatherModelId.ICON_SEAMLESS

    fun byName(name: String): WeatherModelId? = WeatherModelId.entries.firstOrNull { it.name == name }
}

/**
 * Serie modeli migawki: serie modeli nieznanych tej wersji są pomijane (a nie mapowane na ICON — dane innego
 * modelu nie mogą udawać ICON w trybie scalonym i porównaniu modeli).
 */
object KnownModelSeriesListSerializer : KSerializer<List<ModelHourlySeries>> {
    private val delegate = ListSerializer(ModelHourlySeries.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: List<ModelHourlySeries>) = delegate.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<ModelHourlySeries> {
        val json = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val known = (json.decodeJsonElement() as? JsonArray).orEmpty().filter { element ->
            val name = (element as? JsonObject)?.get("model")?.jsonPrimitive?.contentOrNull
            name != null && WeatherModelIdSerializer.byName(name) != null
        }
        return json.json.decodeFromJsonElement(delegate, JsonArray(known))
    }
}
