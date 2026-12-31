package com.example.map

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import com.example.astronomy.AstronomyMath
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

data class CountryPolygon(
    val nameAr: String,
    val nameEn: String,
    val labelLon: Double,
    val labelLat: Double,
    val rings: List<FloatArray> // Each ring: [lon0, lat0, lon1, lat1, ...]
)

data class CityPlace(
    val name: String,
    val nameAr: String?,
    val countryName: String,
    val lat: Double,
    val lon: Double,
    val popMax: Long,
    val minZoom: Float,
    val isCapital: Boolean
) {
    val displayName: String get() = nameAr?.takeIf { it.isNotBlank() } ?: name
}

data class NearestCityInfo(
    val city: CityPlace,
    val distanceKm: Double,
    val bearingDeg: Double,
    val directionArabic: String
)

data class OfflineWorldMapData(
    val countries: List<CountryPolygon>,
    val cities: List<CityPlace>
) {
    fun findNearestCity(latDeg: Double, lonDeg: Double): NearestCityInfo? {
        var bestCity: CityPlace? = null
        var bestDist = Double.MAX_VALUE
        for (c in cities) {
            val d = AstronomyMath.haversineKm(latDeg, lonDeg, c.lat, c.lon)
            if (d < bestDist) {
                bestDist = d
                bestCity = c
            }
        }
        val chosen = bestCity ?: return null
        val bearing = AstronomyMath.initialBearingDeg(chosen.lat, chosen.lon, latDeg, lonDeg)
        return NearestCityInfo(
            city = chosen,
            distanceKm = bestDist,
            bearingDeg = bearing,
            directionArabic = AstronomyMath.bearingToArabicCompass(bearing)
        )
    }
}

object GeoJsonMapLoader {

    @Volatile
    private var cached: OfflineWorldMapData? = null

    fun loadFromAssets(context: Context): OfflineWorldMapData {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val countries = context.assets.open("ne_50m_admin_0_countries.geojson").use { stream ->
                parseCountries(JsonReader(InputStreamReader(stream, StandardCharsets.UTF_8)))
            }
            val cities = context.assets.open("ne_50m_populated_places_simple.geojson").use { stream ->
                parsePlaces(JsonReader(InputStreamReader(stream, StandardCharsets.UTF_8)))
            }
            val data = OfflineWorldMapData(countries, cities)
            cached = data
            return data
        }
    }

    private fun parseCountries(reader: JsonReader): List<CountryPolygon> {
        val countries = ArrayList<CountryPolygon>(260)
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            if (name == "features") {
                reader.beginArray()
                while (reader.hasNext()) {
                    parseCountryFeature(reader)?.let { countries.add(it) }
                }
                reader.endArray()
            } else {
                reader.skipValue()
            }
        }
        reader.endObject()
        return countries
    }

    private fun parseCountryFeature(reader: JsonReader): CountryPolygon? {
        var nameAr = ""
        var nameEn = ""
        var labelLon = 0.0
        var labelLat = 0.0
        val rings = ArrayList<FloatArray>()

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "properties" -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "NAME_AR" -> nameAr = nextStringOrNull(reader).orEmpty()
                            "NAME_EN", "NAME" -> {
                                val v = nextStringOrNull(reader).orEmpty()
                                if (nameEn.isEmpty()) nameEn = v
                            }
                            "LABEL_X" -> labelLon = nextDoubleOrDefault(reader, 0.0)
                            "LABEL_Y" -> labelLat = nextDoubleOrDefault(reader, 0.0)
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                }
                "geometry" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                    } else {
                        parseCountryGeometry(reader, rings)
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (rings.isEmpty()) return null
        return CountryPolygon(
            nameAr = nameAr.ifBlank { nameEn },
            nameEn = nameEn,
            labelLon = labelLon,
            labelLat = labelLat,
            rings = rings
        )
    }

    private fun parseCountryGeometry(reader: JsonReader, outRings: MutableList<FloatArray>) {
        var geomType = ""
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "type" -> geomType = nextStringOrNull(reader).orEmpty()
                "coordinates" -> {
                    when (geomType) {
                        "Polygon" -> readPolygonRings(reader, outRings)
                        "MultiPolygon" -> {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                readPolygonRings(reader, outRings)
                            }
                            reader.endArray()
                        }
                        else -> reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
    }

    private fun readPolygonRings(reader: JsonReader, outRings: MutableList<FloatArray>) {
        reader.beginArray()
        var ringIndex = 0
        while (reader.hasNext()) {
            if (ringIndex == 0) {
                // Outer boundary ring
                val coords = ArrayList<Float>(128)
                reader.beginArray()
                while (reader.hasNext()) {
                    reader.beginArray()
                    val lon = reader.nextDouble().toFloat()
                    val lat = reader.nextDouble().toFloat()
                    while (reader.hasNext()) reader.skipValue()
                    reader.endArray()
                    coords.add(lon)
                    coords.add(lat)
                }
                reader.endArray()
                if (coords.size >= 6) {
                    outRings.add(coords.toFloatArray())
                }
            } else {
                reader.skipValue()
            }
            ringIndex++
        }
        reader.endArray()
    }

    private fun parsePlaces(reader: JsonReader): List<CityPlace> {
        val places = ArrayList<CityPlace>(1500)
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "features" -> {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        parsePlaceFeature(reader)?.let { places.add(it) }
                    }
                    reader.endArray()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        places.sortByDescending { it.popMax }
        return places
    }

    private fun parsePlaceFeature(reader: JsonReader): CityPlace? {
        var name = ""
        var nameAr: String? = null
        var country = ""
        var lat = Double.NaN
        var lon = Double.NaN
        var popMax = 0L
        var minZoom = 6.0f
        var isCap = false

        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "properties" -> {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "name" -> name = nextStringOrNull(reader).orEmpty()
                            "name_ar" -> nameAr = nextStringOrNull(reader)
                            "adm0name" -> country = nextStringOrNull(reader).orEmpty()
                            "latitude" -> lat = nextDoubleOrDefault(reader, Double.NaN)
                            "longitude" -> lon = nextDoubleOrDefault(reader, Double.NaN)
                            "pop_max" -> popMax = nextDoubleOrDefault(reader, 0.0).toLong()
                            "min_zoom" -> minZoom = nextDoubleOrDefault(reader, 6.0).toFloat()
                            "adm0cap" -> isCap = nextDoubleOrDefault(reader, 0.0) >= 0.5
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                }
                "geometry" -> {
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull()
                    } else {
                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "coordinates" -> {
                                    if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                        reader.beginArray()
                                        if (reader.hasNext()) lon = nextDoubleOrDefault(reader, lon)
                                        if (reader.hasNext()) lat = nextDoubleOrDefault(reader, lat)
                                        while (reader.hasNext()) reader.skipValue()
                                        reader.endArray()
                                    } else {
                                        reader.skipValue()
                                    }
                                }
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (name.isBlank() || lat.isNaN() || lon.isNaN()) return null
        return CityPlace(
            name = name,
            nameAr = nameAr,
            countryName = country,
            lat = lat,
            lon = lon,
            popMax = popMax,
            minZoom = minZoom,
            isCapital = isCap
        )
    }

    private fun nextStringOrNull(reader: JsonReader): String? {
        return if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            null
        } else {
            reader.nextString()
        }
    }

    private fun nextDoubleOrDefault(reader: JsonReader, default: Double): Double {
        return when (reader.peek()) {
            JsonToken.NULL -> {
                reader.nextNull()
                default
            }
            JsonToken.NUMBER -> reader.nextDouble()
            JsonToken.STRING -> reader.nextString().toDoubleOrNull() ?: default
            else -> {
                reader.skipValue()
                default
            }
        }
    }
}
