package pl.pogodnik.data.teryt

import java.io.InputStream
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.net.arr
import pl.pogodnik.data.net.doubleOrNull
import pl.pogodnik.data.net.obj
import pl.pogodnik.data.net.objects
import pl.pogodnik.data.net.string
import pl.pogodnik.domain.model.GeoPoint

data class PowiatMatch(val teryt: String, val name: String)

/**
 * Offline'owe wyznaczanie kodu TERYT powiatu: uproszczone granice z PRG (GUGiK) w `assets/poland_powiaty_teryt.geojson`,
 * wstępny filtr po prostokącie otaczającym i ray-casting z obsługą dziur (np. Kraków wewnątrz powiatu krakowskiego).
 */
class PowiatLocator(private val source: () -> InputStream) {

    private class Polygon(val rings: List<DoubleArray>) // ring = [lon0, lat0, lon1, lat1, ...]; rings[0] to obrys zewnętrzny

    private class Powiat(
        val match: PowiatMatch,
        val polygons: List<Polygon>,
        val minLon: Double,
        val minLat: Double,
        val maxLon: Double,
        val maxLat: Double,
    )

    private val powiaty: List<Powiat> by lazy { load() }

    /** Pierwsze wywołanie wczytuje ~1,25 MB GeoJSON — wywoływać poza wątkiem UI (zob. [locateAsync]). */
    fun locate(point: GeoPoint): PowiatMatch? {
        val x = point.longitude
        val y = point.latitude
        return powiaty.firstOrNull { p ->
            x >= p.minLon && x <= p.maxLon && y >= p.minLat && y <= p.maxLat &&
                p.polygons.any { poly -> contains(poly, x, y) }
        }?.match
    }

    suspend fun locateAsync(point: GeoPoint): PowiatMatch? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { locate(point) }

    private fun contains(polygon: Polygon, x: Double, y: Double): Boolean {
        if (!inRing(polygon.rings[0], x, y)) return false
        return polygon.rings.drop(1).none { hole -> inRing(hole, x, y) }
    }

    private fun inRing(ring: DoubleArray, x: Double, y: Double): Boolean {
        var inside = false
        val n = ring.size / 2
        var j = n - 1
        for (i in 0 until n) {
            val xi = ring[2 * i]
            val yi = ring[2 * i + 1]
            val xj = ring[2 * j]
            val yj = ring[2 * j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    private fun load(): List<Powiat> {
        val root = source().use { AppJson.parseToJsonElement(it.readBytes().decodeToString()) } as JsonObject
        return root.objects("features").mapNotNull { feature ->
            val props = feature.obj("properties") ?: return@mapNotNull null
            val teryt = props.string("teryt") ?: return@mapNotNull null
            val geometry = feature.obj("geometry") ?: return@mapNotNull null
            val coords = geometry.arr("coordinates") ?: return@mapNotNull null
            val polygons = when (geometry.string("type")) {
                "Polygon" -> listOf(parsePolygon(coords))
                "MultiPolygon" -> coords.mapNotNull { (it as? JsonArray)?.let(::parsePolygon) }
                else -> emptyList()
            }.filter { it.rings.isNotEmpty() }
            if (polygons.isEmpty()) return@mapNotNull null
            var minLon = Double.MAX_VALUE
            var minLat = Double.MAX_VALUE
            var maxLon = -Double.MAX_VALUE
            var maxLat = -Double.MAX_VALUE
            polygons.forEach { poly ->
                val outer = poly.rings[0]
                for (i in outer.indices step 2) {
                    minLon = minOf(minLon, outer[i]); maxLon = maxOf(maxLon, outer[i])
                    minLat = minOf(minLat, outer[i + 1]); maxLat = maxOf(maxLat, outer[i + 1])
                }
            }
            Powiat(PowiatMatch(teryt, props.string("nazwa") ?: teryt), polygons, minLon, minLat, maxLon, maxLat)
        }
    }

    private fun parsePolygon(rings: JsonArray): Polygon = Polygon(
        rings.mapNotNull { ring ->
            val points = (ring as? JsonArray) ?: return@mapNotNull null
            val out = DoubleArray(points.size * 2)
            points.forEachIndexed { i, p ->
                val pair = p as? JsonArray ?: return@mapNotNull null
                out[2 * i] = pair[0].doubleOrNull() ?: return@mapNotNull null
                out[2 * i + 1] = pair[1].doubleOrNull() ?: return@mapNotNull null
            }
            out.takeIf { it.size >= 8 }
        },
    )
}
