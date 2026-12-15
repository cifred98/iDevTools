package dev.idev

import kotlin.math.*

data class Geo(val lat: Double, val lon: Double) {
    init {
        require(lat in -90.0..90.0 && lon in -180.0..180.0)
    }

    override fun toString() = "[$lat,$lon]"

    fun distance(b: Geo): Double {
        val a =
            sin(Math.toRadians(b.lat - lat) / 2).pow(2) +
                cos(Math.toRadians(lat)) *
                    cos(Math.toRadians(b.lat)) *
                    sin(Math.toRadians(b.lon - lon) / 2).pow(2)
        return 12742000 * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    companion object {
        fun parse(s: String) =
            s.removeSurrounding("[", "]").split(",").let { Geo(it[0].toDouble(), it[1].toDouble()) }
    }
}

// Compute only the requested second, even for long tracks or slow walking speeds.
class Journey(val path: List<Geo>, kmh: Double) : AbstractList<String>() {
    private val metres = DoubleArray(path.size)
    private val step = kmh / 3.6

    init {
        require(path.size >= 2 && kmh in 1.0..300.0)
        for (i in 1 until path.size) metres[i] = metres[i - 1] + path[i - 1].distance(path[i])
    }

    val distance = metres.last()
    override val size = ceil(distance / step).toInt().coerceAtMost(Int.MAX_VALUE - 1) + 1

    override fun get(index: Int): String {
        require(index in indices)
        if (index == lastIndex) return path.last().toString()
        val d = index * step
        val at = metres.binarySearch(d)
        if (at >= 0) return path[at].toString()
        val i = -at - 1
        val a = path[i - 1]
        val b = path[i]
        val f = (d - metres[i - 1]) / (metres[i] - metres[i - 1])
        val delta = (b.lon - a.lon + 540) % 360 - 180
        return Geo(a.lat + (b.lat - a.lat) * f, (a.lon + delta * f + 540) % 360 - 180).toString()
    }
}
