package io.nekohasekai.sagernet.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import org.json.JSONArray
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.tan

class WorldMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class CountryGeometry(
        val iso: String,
        val polygons: List<FloatArray> // pairs of normalized Mercator [nx0, ny0, nx1, ny1, ...]
    )

    companion object {
        @Volatile
        private var cachedCountries: List<CountryGeometry>? = null

        fun lonToMercatorX(lon: Double): Float {
            return ((lon + 180.0) / 360.0).toFloat()
        }

        fun latToMercatorY(lat: Double): Float {
            val clamped = lat.coerceIn(-60.0, 83.0)
            val rad = Math.toRadians(clamped)
            return ((1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0).toFloat()
        }

        private fun loadCountriesSync(context: Context): List<CountryGeometry> {
            cachedCountries?.let { return it }
            val result = ArrayList<CountryGeometry>(180)
            try {
                val text = context.assets.open("world_map.json").bufferedReader().use { it.readText() }
                val root = JSONArray(text)
                for (i in 0 until root.length()) {
                    val obj = root.getJSONObject(i)
                    val iso = obj.optString("c", "").uppercase()
                    val polysArr = obj.getJSONArray("p")
                    val polys = ArrayList<FloatArray>(polysArr.length())
                    for (j in 0 until polysArr.length()) {
                        val pts = polysArr.getJSONArray(j)
                        val count = pts.length()
                        if (count < 6) continue
                        val arr = FloatArray(count)
                        var k = 0
                        while (k + 1 < count) {
                            arr[k] = lonToMercatorX(pts.getDouble(k))
                            arr[k + 1] = latToMercatorY(pts.getDouble(k + 1))
                            k += 2
                        }
                        polys.add(arr)
                    }
                    if (polys.isNotEmpty()) {
                        result.add(CountryGeometry(iso, polys))
                    }
                }
            } catch (_: Exception) {
            }
            cachedCountries = result
            return result
        }
    }

    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    private var countries: List<CountryGeometry> = emptyList()

    // Camera state in normalized Mercator [0..1]
    private var focusX = lonToMercatorX(15.0)
    private var focusY = latToMercatorY(28.0)
    private var mapZoom = 1.65f

    // Current IP location
    private var hasLocation = false
    private var pinX = focusX
    private var pinY = focusY
    private var activeCountryIso: String = ""
    private var locationLabel: String = ""
    private var isProtected = false

    // Previous direct ISP location for connection flight arc
    private var hasOrigin = false
    private var originX = 0f
    private var originY = 0f

    // Animations
    private var pulseFraction = 0f
    private var pulseAnimator: ValueAnimator? = null
    private var cameraAnimator: ValueAnimator? = null

    private val workPath = Path()
    private val arcPath = Path()
    private val labelRect = RectF()

    private val primaryColor = context.getColorAttr(R.attr.colorPrimary)
    private val textPrimaryColor = context.getColorAttr(android.R.attr.textColorPrimary)
    private val surfaceBgColor = context.getColorAttr(R.attr.colorSurface)

    private val oceanTintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(primaryColor, 16)
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.7f * dp
        color = ColorUtils.setAlphaComponent(primaryColor, 24)
    }

    private val landFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(primaryColor, 38)
    }

    private val landStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.75f * dp
        strokeJoin = Paint.Join.ROUND
        color = ColorUtils.setAlphaComponent(primaryColor, 72)
    }

    private val activeLandFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(primaryColor, 96)
    }

    private val activeLandStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * dp
        strokeJoin = Paint.Join.ROUND
        color = ColorUtils.setAlphaComponent(primaryColor, 195)
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * dp
        color = ColorUtils.setAlphaComponent(primaryColor, 160)
        pathEffect = DashPathEffect(floatArrayOf(6f * dp, 5f * dp), 0f)
    }

    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = primaryColor
    }

    private val pinHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val pinCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = primaryColor
    }

    private val originDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(primaryColor, 130)
    }

    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(surfaceBgColor, 220)
    }

    private val labelStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * dp
        color = ColorUtils.setAlphaComponent(primaryColor, 90)
    }

    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11.5f * sp
        color = textPrimaryColor
        textAlign = Paint.Align.CENTER
    }

    init {
        val cached = cachedCountries
        if (cached != null) {
            countries = cached
        } else {
            val appCtx = context.applicationContext
            runOnDefaultDispatcher {
                val loaded = loadCountriesSync(appCtx)
                post {
                    countries = loaded
                    invalidate()
                }
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startPulseAnimator()
    }

    override fun onDetachedFromWindow() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        cameraAnimator?.cancel()
        cameraAnimator = null
        super.onDetachedFromWindow()
    }

    private fun startPulseAnimator() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1900L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                pulseFraction = it.animatedValue as Float
                if (hasLocation) invalidate()
            }
            start()
        }
    }

    fun setProtectedState(protectedNow: Boolean) {
        if (isProtected != protectedNow) {
            isProtected = protectedNow
            invalidate()
        }
    }

    fun updateLocation(
        lat: Double,
        lon: Double,
        countryIso: String,
        label: String,
        connected: Boolean
    ) {
        val newX = lonToMercatorX(lon)
        val newY = latToMercatorY(lat)

        if (!connected) {
            hasOrigin = true
            originX = newX
            originY = newY
        }

        hasLocation = true
        pinX = newX
        pinY = newY
        activeCountryIso = countryIso.uppercase()
        locationLabel = label
        isProtected = connected

        animateCameraTo(newX, newY, if (connected) 3.1f else 2.5f)
    }

    private fun animateCameraTo(targetX: Float, targetY: Float, targetZoom: Float) {
        cameraAnimator?.cancel()
        val startX = focusX
        val startY = focusY
        val startZoom = mapZoom

        // Shortest horizontal wrap delta across dateline
        var dx = targetX - startX
        if (dx > 0.5f) dx -= 1f
        if (dx < -0.5f) dx += 1f

        cameraAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 950L
            interpolator = DecelerateInterpolator(2.2f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                var nx = startX + dx * t
                if (nx < 0f) nx += 1f
                if (nx > 1f) nx -= 1f
                focusX = nx
                focusY = startY + (targetY - startY) * t
                mapZoom = startZoom + (targetZoom - startZoom) * t
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Subtle tinted ocean backdrop
        canvas.drawRect(0f, 0f, w, h, oceanTintPaint)

        // Anchor the focused IP location in the open upper viewport above the lowered cards
        val anchorX = w * 0.5f
        val anchorY = h * 0.28f
        val worldSize = max(w, h) * mapZoom

        fun toScreenX(nx: Float, wrapShift: Int): Float {
            return anchorX + ((nx - focusX) + wrapShift) * worldSize
        }

        fun toScreenY(ny: Float): Float {
            return anchorY + (ny - focusY) * worldSize
        }

        // Draw subtle graticule grid (every 30 deg)
        for (lat in -60..60 step 30) {
            val sy = toScreenY(latToMercatorY(lat.toDouble()))
            if (sy in -4f..(h + 4f)) {
                canvas.drawLine(0f, sy, w, sy, gridPaint)
            }
        }
        for (wrap in -1..1) {
            for (lon in -150..180 step 30) {
                val sx = toScreenX(lonToMercatorX(lon.toDouble()), wrap)
                if (sx in -4f..(w + 4f)) {
                    canvas.drawLine(sx, 0f, sx, h, gridPaint)
                }
            }
        }

        // Draw all 176 real countries (wrapped across -1, 0, +1 so edges never clip)
        if (countries.isNotEmpty()) {
            for (wrap in -1..1) {
                val offsetX = anchorX + (wrap - focusX) * worldSize
                if (offsetX + worldSize < -20f || offsetX > w + 20f) continue

                for (country in countries) {
                    val isActive = activeCountryIso.isNotEmpty() && country.iso == activeCountryIso
                    val fillPaint = if (isActive) activeLandFillPaint else landFillPaint
                    val strokePaint = if (isActive) activeLandStrokePaint else landStrokePaint

                    for (pts in country.polygons) {
                        workPath.reset()
                        var first = true
                        var i = 0
                        while (i + 1 < pts.size) {
                            val sx = offsetX + pts[i] * worldSize
                            val sy = anchorY + (pts[i + 1] - focusY) * worldSize
                            if (first) {
                                workPath.moveTo(sx, sy)
                                first = false
                            } else {
                                workPath.lineTo(sx, sy)
                            }
                            i += 2
                        }
                        workPath.close()
                        canvas.drawPath(workPath, fillPaint)
                        canvas.drawPath(workPath, strokePaint)
                    }
                }
            }
        }

        if (!hasLocation) return

        // Draw curved connection arc from origin (direct ISP) to VPN location when protected
        val pinSx = toScreenX(pinX, 0)
        val pinSy = toScreenY(pinY)

        if (isProtected && hasOrigin) {
            var ox = toScreenX(originX, 0)
            if (ox - pinSx > worldSize * 0.5f) ox -= worldSize
            if (ox - pinSx < -worldSize * 0.5f) ox += worldSize
            val oy = toScreenY(originY)

            val dist = kotlin.math.hypot((pinSx - ox).toDouble(), (pinSy - oy).toDouble()).toFloat()
            if (dist > 14f * dp) {
                val midX = (ox + pinSx) * 0.5f
                val midY = (oy + pinSy) * 0.5f - (dist * 0.22f).coerceAtMost(90f * dp)
                arcPath.reset()
                arcPath.moveTo(ox, oy)
                arcPath.quadTo(midX, midY, pinSx, pinSy)
                canvas.drawPath(arcPath, arcPaint)
                canvas.drawCircle(ox, oy, 4f * dp, originDotPaint)
            }
        }

        // Animated radar pulse at current IP GPS location
        val pulseColor = if (isProtected) Color.parseColor("#2EBD85") else primaryColor
        val maxRadius = 28f * dp
        val r = 6f * dp + pulseFraction * maxRadius
        val alpha = ((1f - pulseFraction) * 125f).toInt().coerceIn(0, 255)
        pulsePaint.color = ColorUtils.setAlphaComponent(pulseColor, alpha)
        canvas.drawCircle(pinSx, pinSy, r, pulsePaint)

        // Pin halo + core dot
        canvas.drawCircle(pinSx, pinSy, 7.5f * dp, pinHaloPaint)
        pinCorePaint.color = pulseColor
        canvas.drawCircle(pinSx, pinSy, 5f * dp, pinCorePaint)

        // Floating city/country label under the pin
        if (locationLabel.isNotBlank()) {
            val textW = labelTextPaint.measureText(locationLabel)
            val padH = 9f * dp
            val padV = 4.5f * dp
            val fm = labelTextPaint.fontMetrics
            val textH = fm.descent - fm.ascent
            val top = pinSy + 13f * dp
            labelRect.set(
                pinSx - textW * 0.5f - padH,
                top,
                pinSx + textW * 0.5f + padH,
                top + textH + padV * 2f
            )
            val corner = 4f * dp
            canvas.drawRoundRect(labelRect, corner, corner, labelBgPaint)
            canvas.drawRoundRect(labelRect, corner, corner, labelStrokePaint)
            val baseline = top + padV - fm.ascent
            canvas.drawText(locationLabel, pinSx, baseline, labelTextPaint)
        }
    }
}
