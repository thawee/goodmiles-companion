package io.github.thawee.goodmiles.companion

import kotlin.math.*

internal data class AtlasPoint(val x: Double, val y: Double)
internal data class AtlasViewport(val center: AtlasPoint, val zoom: Double)
internal data class AtlasTile(val zoom: Int, val x: Int, val y: Int)
internal data class AtlasPlacement(val tile: AtlasTile, val left: Float, val top: Float, val size: Float)

internal object TripAtlasGeometry {
    const val MAX_LATITUDE = 85.05112878
    fun wrap(value: Double): Double = value - floor(value)
    fun project(latitude: Double, longitude: Double): AtlasPoint {
        val lat = Math.toRadians(latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE))
        return AtlasPoint(wrap((longitude + 180.0) / 360.0), (1 - ln(tan(lat) + 1 / cos(lat)) / PI) / 2)
    }
    fun worldSize(view: AtlasViewport, tilePixels: Double): Double = tilePixels * 2.0.pow(view.zoom)
    fun coordinateAt(x: Double, y: Double, view: AtlasViewport, width: Int, height: Int, tilePixels: Double): Pair<Double, Double> {
        val world = worldSize(view, tilePixels)
        val pointX = wrap(view.center.x + (x - width / 2.0) / world)
        val pointY = (view.center.y + (y - height / 2.0) / world).coerceIn(0.0, 1.0)
        return Math.toDegrees(atan(sinh(PI * (1 - 2 * pointY)))) to (pointX * 360 - 180)
    }
    fun screen(point: AtlasPoint, view: AtlasViewport, width: Int, height: Int, tilePixels: Double): AtlasPoint {
        val world = worldSize(view, tilePixels)
        val dx = wrap(point.x - view.center.x + .5) - .5
        return AtlasPoint(width / 2.0 + dx * world, height / 2.0 + (point.y - view.center.y) * world)
    }
    fun fit(points: List<AtlasPoint>, width: Int, height: Int, tilePixels: Double, padding: Double): AtlasViewport {
        if (points.isEmpty()) return AtlasViewport(project(13.75, 100.5), 5.0)
        val xs = points.map { it.x }.sorted()
        val gap = xs.indices.maxBy { index -> (if (index == xs.lastIndex) xs.first() + 1 else xs[index + 1]) - xs[index] }
        val start = xs[(gap + 1) % xs.size]
        val unwrapped = points.map { start + wrap(it.x - start) }
        val minX = unwrapped.min()
        val maxX = unwrapped.max()
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val scaleX = max(1.0, width - padding * 2) / max(1e-10, maxX - minX)
        val scaleY = max(1.0, height - padding * 2) / max(1e-10, maxY - minY)
        val zoom = log2(min(scaleX, scaleY) / tilePixels).coerceIn(1.0, 16.0)
        return AtlasViewport(AtlasPoint(wrap((minX + maxX) / 2), ((minY + maxY) / 2).coerceIn(0.0, 1.0)), zoom)
    }
    fun transform(view: AtlasViewport, width: Int, height: Int, tilePixels: Double,
                  focusX: Double, focusY: Double, panX: Double, panY: Double, zoomFactor: Double): AtlasViewport {
        val oldSize = worldSize(view, tilePixels)
        val zoom = (view.zoom + log2(zoomFactor.coerceAtLeast(.01))).coerceIn(1.0, 18.0)
        val newSize = tilePixels * 2.0.pow(zoom)
        val dx = focusX - width / 2.0
        val dy = focusY - height / 2.0
        return AtlasViewport(AtlasPoint(wrap(view.center.x + dx / oldSize - (dx + panX) / newSize),
            (view.center.y + dy / oldSize - (dy + panY) / newSize).coerceIn(0.0, 1.0)), zoom)
    }
    fun tiles(view: AtlasViewport, width: Int, height: Int, tilePixels: Double): List<AtlasPlacement> {
        if (width <= 0 || height <= 0) return emptyList()
        val zoom = floor(view.zoom).toInt().coerceIn(1, 18)
        val count = 1 shl zoom
        val size = tilePixels * 2.0.pow(view.zoom - zoom)
        val left = view.center.x * count - width / (2 * size)
        val top = view.center.y * count - height / (2 * size)
        val result = mutableListOf<AtlasPlacement>()
        for (y in floor(top).toInt()..floor(top + height / size).toInt()) {
            if (y !in 0 until count) continue
            for (x in floor(left).toInt()..floor(left + width / size).toInt()) {
                result += AtlasPlacement(AtlasTile(zoom, Math.floorMod(x, count), y),
                    ((x - left) * size).toFloat(), ((y - top) * size).toFloat(), size.toFloat())
            }
        }
        return result
    }
    fun mbtilesRow(tile: AtlasTile, xyz: Boolean): Int = if (xyz) tile.y else (1 shl tile.zoom) - 1 - tile.y
    // Cache policy fallback: retain ordinary viewport requests for at least seven days.
    fun cacheFresh(savedAt: Long, now: Long): Boolean = savedAt > 0 && now - savedAt < 7 * 24 * 60 * 60 * 1000L
}
