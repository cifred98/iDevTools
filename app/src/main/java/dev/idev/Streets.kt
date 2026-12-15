package dev.idev

import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.*
import org.json.*

data class SavedTrip(
    val stops: List<Geo>,
    val speed: Int,
    val roads: Boolean,
    val line: List<Geo>,
) {
    fun encode() =
        JSONObject()
            .put("stops", JSONArray(stops.toString()))
            .put("speed", speed)
            .put("roads", roads)
            .put("line", JSONArray(line.toString()))
            .toString()

    companion object {
        fun decode(text: String): SavedTrip {
            val d = JSONObject(text)
            return SavedTrip(
                coords(d.getJSONArray("stops")),
                d.getInt("speed"),
                d.getBoolean("roads"),
                coords(d.getJSONArray("line")),
            )
        }
    }
}

private fun coords(data: JSONArray, reverse: Boolean = false): List<Geo> {
    require(data.length() <= 100000)
    return List(data.length()) { i ->
        val p = data.getJSONArray(i)
        if (reverse) Geo(p.getDouble(1), p.getDouble(0)) else Geo(p.getDouble(0), p.getDouble(1))
    }
}

fun roadGeometry(body: String): List<Geo> {
    val obj = JSONObject(body)
    require(obj.optString("code") == "Ok")
    val geometry = obj.getJSONArray("routes").getJSONObject(0).getJSONObject("geometry")
    return coords(geometry.getJSONArray("coordinates"), true).also { require(it.size >= 2) }
}

fun roadUrl(stops: List<Geo>): String {
    require(stops.size in 2..80)
    val points = stops.joinToString(";") { "%.6f,%.6f".format(Locale.US, it.lon, it.lat) }
    return "https://router.project-osrm.org/route/v1/driving/$points?overview=full&geometries=geojson&steps=false"
}

suspend fun roadsFor(stops: List<Geo>) =
    withContext(Dispatchers.IO) {
        val c = URL(roadUrl(stops)).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6000
            c.readTimeout = 10000
            c.useCaches = false
            c.setRequestProperty("User-Agent", "iDevTools/2.0 (com.idevice.location Android)")
            require(c.responseCode == 200)
            c.inputStream.use {
                val data = it.readNBytes(4194305)
                require(data.size <= 4194304)
                roadGeometry(data.toString(Charsets.UTF_8))
            }
        } finally {
            c.disconnect()
        }
    }
