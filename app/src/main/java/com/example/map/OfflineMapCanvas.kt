package com.example.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.example.ui.theme.IbmPlexArabicFamily
import com.example.ui.theme.LocalNightVision
import kotlin.math.*

data class MapMarker(
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val errorRadiusKm: Double? = null,
    val label: String? = null
)

@Composable
fun OfflineWorldMapCanvas(
    mapData: OfflineWorldMapData?,
    resultMarker: MapMarker?,
    calibrationMarker: MapMarker?,
    initialCenterLat: Double = resultMarker?.latitudeDeg ?: 24.7,
    initialCenterLon: Double = resultMarker?.longitudeDeg ?: 45.0,
    initialZoom: Float = if (resultMarker != null) 6.5f else 2.6f,
    onMapTapped: ((latDeg: Double, lonDeg: Double) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val nightVision = LocalNightVision.current
    val cs = MaterialTheme.colorScheme
    val textMeasurer = rememberTextMeasurer()

    // Map palette adapted cleanly to Light / Dark / Red Night-Vision
    val oceanColor = if (nightVision) Color(0xFF040000) else cs.background
    val landColor = if (nightVision) Color(0xFF140303) else cs.surface
    val borderColor = if (nightVision) Color(0xFF5A110C) else cs.outline
    val gridColor = if (nightVision) Color(0xFF280604) else cs.outline.copy(alpha = 0.45f)
    val countryLabelColor = if (nightVision) Color(0xFF8C1E16) else cs.onSurfaceVariant
    val cityDotColor = if (nightVision) Color(0xFFD63228) else cs.onSurface.copy(alpha = 0.72f)
    val cityTextColor = if (nightVision) Color(0xFFE03A2E) else cs.onSurface
    val accentColor = cs.primary
    val secondaryMarkerColor = if (nightVision) Color(0xFFFF6961) else Color(0xFF2D7D46)

    // Viewport state: Mercator normalized world center (0..1, 0..1) and zoom scale (>= 1f)
    var centerX by remember(initialCenterLon) { mutableFloatStateOf(lonToNormX(initialCenterLon)) }
    var centerY by remember(initialCenterLat) { mutableFloatStateOf(latToNormY(initialCenterLat)) }
    var zoom by remember(initialZoom) { mutableFloatStateOf(initialZoom.coerceIn(1f, 80f)) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }

    Box(
        modifier = modifier
            .background(oceanColor)
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val oldWorldPx = w * zoom
                    val newZoom = (zoom * gestureZoom).coerceIn(1f, 80f)
                    val newWorldPx = w * newZoom

                    // Keep zoom centered around gesture centroid
                    val dxFromCenter = centroid.x - w * 0.5f
                    val dyFromCenter = centroid.y - h * 0.5f
                    val focusNormX = centerX + dxFromCenter / oldWorldPx
                    val focusNormY = centerY + dyFromCenter / oldWorldPx

                    zoom = newZoom
                    centerX = ((focusNormX - dxFromCenter / newWorldPx) - pan.x / newWorldPx).coerceIn(0f, 1f)
                    centerY = ((focusNormY - dyFromCenter / newWorldPx) - pan.y / newWorldPx).coerceIn(0.02f, 0.98f)
                }
            }
            .then(
                if (onMapTapped != null) {
                    Modifier.pointerInput(onMapTapped) {
                        detectTapGestures { offset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val worldPx = w * zoom
                            val normX = centerX + (offset.x - w * 0.5f) / worldPx
                            val normY = centerY + (offset.y - h * 0.5f) / worldPx
                            val lon = normXToLon(normX.toDouble())
                            val lat = normYToLat(normY.toDouble())
                            onMapTapped(lat, lon)
                        }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            canvasSize = IntSize(size.width.toInt(), size.height.toInt())
            val w = size.width
            val h = size.height
            val worldPx = w * zoom

            fun toScreen(lon: Double, lat: Double): Offset {
                val nx = lonToNormX(lon)
                val ny = latToNormY(lat)
                return Offset(
                    x = w * 0.5f + (nx - centerX) * worldPx,
                    y = h * 0.5f + (ny - centerY) * worldPx
                )
            }

            // 1. Graticule (lat/lon grid)
            val stepDeg = when {
                zoom >= 12f -> 5
                zoom >= 4f -> 15
                else -> 30
            }
            for (lon in -180..180 step stepDeg) {
                val sx = toScreen(lon.toDouble(), 0.0).x
                if (sx in -2f..w + 2f) {
                    drawLine(
                        color = gridColor,
                        start = Offset(sx, 0f),
                        end = Offset(sx, h),
                        strokeWidth = 1f
                    )
                }
            }
            for (lat in -75..75 step stepDeg) {
                val sy = toScreen(0.0, lat.toDouble()).y
                if (sy in -2f..h + 2f) {
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, sy),
                        end = Offset(w, sy),
                        strokeWidth = 1f
                    )
                }
            }

            if (mapData != null) {
                val stride = when {
                    zoom >= 10f -> 1
                    zoom >= 4f -> 2
                    else -> 3
                }

                // 2. Country polygons & borders
                val path = Path()
                for (country in mapData.countries) {
                    for (ring in country.rings) {
                        val pts = ring.size / 2
                        if (pts < 3) continue
                        path.reset()
                        var minX = Float.POSITIVE_INFINITY
                        var maxX = Float.NEGATIVE_INFINITY
                        var minY = Float.POSITIVE_INFINITY
                        var maxY = Float.NEGATIVE_INFINITY

                        val p0 = toScreen(ring[0].toDouble(), ring[1].toDouble())
                        path.moveTo(p0.x, p0.y)
                        minX = minOf(minX, p0.x); maxX = maxOf(maxX, p0.x)
                        minY = minOf(minY, p0.y); maxY = maxOf(maxY, p0.y)

                        var i = stride
                        while (i < pts) {
                            val p = toScreen(ring[i * 2].toDouble(), ring[i * 2 + 1].toDouble())
                            path.lineTo(p.x, p.y)
                            if (p.x < minX) minX = p.x; if (p.x > maxX) maxX = p.x
                            if (p.y < minY) minY = p.y; if (p.y > maxY) maxY = p.y
                            i += stride
                        }
                        path.close()

                        if (maxX >= 0f && minX <= w && maxY >= 0f && minY <= h) {
                            drawPath(path = path, color = landColor)
                            drawPath(
                                path = path,
                                color = borderColor,
                                style = Stroke(width = if (zoom >= 6f) 1.6f else 1.1f)
                            )
                        }
                    }
                }

                // 3. Country Arabic labels (NAME_AR)
                if (zoom >= 2.2f) {
                    val countryLabelStyle = TextStyle(
                        fontFamily = IbmPlexArabicFamily,
                        fontSize = 11.sp,
                        color = countryLabelColor
                    )
                    for (country in mapData.countries) {
                        if (country.nameAr.isBlank()) continue
                        val pos = toScreen(country.labelLon, country.labelLat)
                        if (pos.x in 24f..(w - 24f) && pos.y in 24f..(h - 24f)) {
                            drawTextSafe(textMeasurer, country.nameAr, pos, countryLabelStyle, center = true)
                        }
                    }
                }

                // 4. Populated places (cities) with collision culling
                val minPopThreshold = when {
                    zoom >= 16f -> 0L
                    zoom >= 8f -> 100_000L
                    zoom >= 4f -> 400_000L
                    else -> 1_500_000L
                }
                val placedBoxes = ArrayList<Pair<Float, Float>>(64)
                val cityStyle = TextStyle(
                    fontFamily = IbmPlexArabicFamily,
                    fontSize = 11.sp,
                    color = cityTextColor
                )
                for (city in mapData.cities) {
                    if (!city.isCapital && city.popMax < minPopThreshold) continue
                    val pos = toScreen(city.lon, city.lat)
                    if (pos.x < 12f || pos.x > w - 12f || pos.y < 12f || pos.y > h - 12f) continue

                    drawCircle(
                        color = cityDotColor,
                        radius = if (city.isCapital) 4.2f else 2.8f,
                        center = pos
                    )
                    val tooClose = placedBoxes.any { (px, py) ->
                        abs(px - pos.x) < 90f && abs(py - pos.y) < 28f
                    }
                    if (!tooClose && placedBoxes.size < 45) {
                        placedBoxes.add(pos.x to pos.y)
                        drawTextSafe(
                            textMeasurer = textMeasurer,
                            text = city.displayName,
                            anchor = Offset(pos.x, pos.y - 18f),
                            style = cityStyle,
                            center = true
                        )
                    }
                }
            }

            // 5. Calibration marker (if active)
            if (calibrationMarker != null) {
                val cPos = toScreen(calibrationMarker.longitudeDeg, calibrationMarker.latitudeDeg)
                drawCircle(
                    color = secondaryMarkerColor,
                    radius = 9f,
                    center = cPos,
                    style = Stroke(width = 2.5f)
                )
                drawCircle(
                    color = secondaryMarkerColor,
                    radius = 3.5f,
                    center = cPos
                )
            }

            // 6. Observation result marker + geodesic error radius circle
            if (resultMarker != null) {
                val rPos = toScreen(resultMarker.longitudeDeg, resultMarker.latitudeDeg)
                val errKm = resultMarker.errorRadiusKm ?: 0.0
                if (errKm > 0.0) {
                    // Local Mercator scale: meters per pixel = (EarthCirc * cos(lat)) / worldPx
                    val cosLat = cos(Math.toRadians(resultMarker.latitudeDeg)).coerceAtLeast(0.15)
                    val kmPerWorldUnit = 40_075.017 * cosLat
                    val radiusPx = ((errKm / kmPerWorldUnit) * worldPx).toFloat().coerceAtLeast(10f)
                    drawCircle(
                        color = accentColor.copy(alpha = 0.14f),
                        radius = radiusPx,
                        center = rPos
                    )
                    drawCircle(
                        color = accentColor,
                        radius = radiusPx,
                        center = rPos,
                        style = Stroke(width = 2f)
                    )
                }
                // Crisp precision crosshair marker
                drawCircle(color = accentColor, radius = 6f, center = rPos)
                drawLine(accentColor, Offset(rPos.x - 14f, rPos.y), Offset(rPos.x + 14f, rPos.y), strokeWidth = 2f)
                drawLine(accentColor, Offset(rPos.x, rPos.y - 14f), Offset(rPos.x, rPos.y + 14f), strokeWidth = 2f)
            }
        }
    }
}

private fun DrawScope.drawTextSafe(
    textMeasurer: TextMeasurer,
    text: String,
    anchor: Offset,
    style: TextStyle,
    center: Boolean
) {
    val result = textMeasurer.measure(text = text, style = style, maxLines = 1)
    val topLeft = if (center) {
        Offset(
            x = (anchor.x - result.size.width * 0.5f).coerceIn(4f, (size.width - result.size.width - 4f).coerceAtLeast(4f)),
            y = (anchor.y - result.size.height * 0.5f).coerceIn(4f, (size.height - result.size.height - 4f).coerceAtLeast(4f))
        )
    } else {
        anchor
    }
    drawText(textLayoutResult = result, topLeft = topLeft)
}

private fun lonToNormX(lonDeg: Double): Float =
    ((lonDeg + 180.0) / 360.0).toFloat().coerceIn(0f, 1f)

private fun latToNormY(latDeg: Double): Float {
    val clamped = latDeg.coerceIn(-85.0, 85.0)
    val sinLat = sin(Math.toRadians(clamped))
    val y = 0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * Math.PI)
    return y.toFloat().coerceIn(0.01f, 0.99f)
}

private fun normXToLon(normX: Double): Double =
    ((normX.coerceIn(0.0, 1.0) * 360.0) - 180.0)

private fun normYToLat(normY: Double): Double {
    val y = (0.5 - normY.coerceIn(0.01, 0.99)) * 2.0 * Math.PI
    return Math.toDegrees(2.0 * atan(exp(y)) - Math.PI / 2.0).coerceIn(-85.0, 85.0)
}
