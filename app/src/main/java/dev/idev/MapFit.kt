package dev.idev

import kotlin.math.*

internal fun Geo.x() = (lon + 180) / 360

internal fun Geo.y() = (1 - asinh(tan(Math.toRadians(lat.coerceIn(-85.0511, 85.0511)))) / PI) / 2

internal fun unproject(x: Double, y: Double) =
    Geo(Math.toDegrees(atan(sinh(PI * (1 - 2 * y.coerceIn(0.0, 1.0))))), (x - floor(x)) * 360 - 180)

internal data class AtlasFit(val center: Geo, val zoom: Double)

/** Follow the route around the longitude seam instead of wrapping all points relative to its start. */
internal fun fitMapRoute(path: List<Geo>, width: Int, height: Int, tilePixels: Double): AtlasFit? {
    if (path.size < 2 || width <= 0 || height <= 0 || tilePixels <= 0 || !tilePixels.isFinite())
        return null
    var prevX = path.first().x()
    var unwrapped = prevX
    var x0 = unwrapped
    var x1 = unwrapped
    var y0 = path.first().y()
    var y1 = y0
    for (i in 1 until path.size) {
        val x = path[i].x()
        val y = path[i].y()
        val step = x - prevX
        unwrapped += step - round(step)
        prevX = x
        x0 = min(x0, unwrapped)
        x1 = max(x1, unwrapped)
        y0 = min(y0, y)
        y1 = max(y1, y)
    }
    val fitPixels = min(width / (x1 - x0), height / (y1 - y0))
    val zoom = log2(.70 * fitPixels / tilePixels).coerceIn(2.0, 19.0)
    return AtlasFit(unproject((x0 + x1) / 2, (y0 + y1) / 2), zoom)
}
