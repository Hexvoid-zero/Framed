package app.framed.camera.coaching

import app.framed.camera.camera.PreviewLumaFrame
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

enum class GuidanceArrow {
    NONE,
    LEFT,
    RIGHT,
    UP,
    DOWN,
    UP_LEFT,
    UP_RIGHT,
    DOWN_LEFT,
    DOWN_RIGHT,
    ZOOM_IN,
    ZOOM_OUT,
    TILT_LEFT,
    TILT_RIGHT,
    LOCKED,
}

data class LiveTrackingState(
    val isActive: Boolean = false,
    val isCustomYourFrame: Boolean = false,
    val subjectLabel: String = "",
    val tip: String = "",
    val trackedBox: NormalizedBox? = null,
    val idealAnchorBox: NormalizedBox? = null,
    val targetZoom: Float = 1f,
    val evOffset: Float = 0f,
    val targetRollDeg: Float = 0f,
    val cue: String = "",
    val arrow: GuidanceArrow = GuidanceArrow.NONE,
    val alignmentScore: Float = 0f,
    val shotScore: Int = 0,
    val isAligned: Boolean = false,
    val isBestShot: Boolean = false,
    val isAutoFitted: Boolean = false,
    val hasMatch: Boolean = false,
    val suggestedLookId: String = "clean",
    val liveStatus: LiveConnectionStatus = LiveConnectionStatus.IDLE,
)

/** Match the original patch locally. Never re-seed on an unrelated frame after a miss. */
class LiveSubjectTracker {
    private val gridW = 96
    private val gridH = 128
    private val side = 18
    private val template = FloatArray(side * side)
    private val sample = FloatArray(template.size)
    private var state = LiveTrackingState()
    private var previousZoom = 1f
    private var maxZoom = 3f
    private var neededZoom = 1f
    private var misses = 0

    @Synchronized
    fun lockTarget(
        subjectLabel: String,
        tip: String,
        subjectBox: NormalizedBox,
        idealAnchorBox: NormalizedBox,
        targetZoom: Float,
        evOffset: Float,
        targetRollDeg: Float,
        shotScore: Int,
        isBestShot: Boolean,
        suggestedLookId: String,
        liveStatus: LiveConnectionStatus,
        isCustomYourFrame: Boolean,
        seedFrame: PreviewLumaFrame?,
        seedZoom: Float = 1f,
        zoomLimit: Float = 3f,
    ) {
        previousZoom = seedZoom
        maxZoom = maxOf(seedZoom, minOf(3f, zoomLimit))
        neededZoom = targetZoom
        misses = 0
        state = LiveTrackingState(
            isActive = true, isCustomYourFrame = isCustomYourFrame, subjectLabel = subjectLabel,
            tip = tip, trackedBox = subjectBox, idealAnchorBox = idealAnchorBox,
            targetZoom = minOf(targetZoom, maxZoom), evOffset = evOffset, targetRollDeg = targetRollDeg,
            shotScore = shotScore, suggestedLookId = suggestedLookId, liveStatus = liveStatus,
        )
        template.fill(0f)
        if (seedFrame != null) {
            val grid = CompositionAnalyzer.orientLumaToPortrait(seedFrame, gridW, gridH)
            normalize(grid, subjectBox.centerX, subjectBox.centerY, subjectBox.width, subjectBox.height, template)
        }
    }

    @Synchronized
    fun markAutoFitted() {
        state = state.copy(isAutoFitted = true, isAligned = false, isBestShot = false)
    }

    @Synchronized
    fun clear() {
        state = LiveTrackingState()
    }

    // Sample the inner 84% so a near-full-frame target can still move across the viewfinder.
    private fun normalize(grid: FloatArray, cx: Float, cy: Float, w: Float, h: Float, out: FloatArray) {
        var sum = 0f
        var i = 0
        for (row in 0 until side) {
            val y = ((cy + (row.toFloat() / (side - 1) - 0.5f) * h * 0.84f) * (gridH - 1)).coerceIn(0f, gridH - 1.001f)
            val iy = y.toInt()
            val fy = y - iy
            for (col in 0 until side) {
                val x = ((cx + (col.toFloat() / (side - 1) - 0.5f) * w * 0.84f) * (gridW - 1)).coerceIn(0f, gridW - 1.001f)
                val j = iy * gridW + x.toInt()
                val fx = x - x.toInt()
                val a = grid[j] + fx * (grid[j + 1] - grid[j])
                val b = grid[j + gridW] + fx * (grid[j + gridW + 1] - grid[j + gridW])
                val v = a + fy * (b - a)
                out[i++] = v
                sum += v
            }
        }
        val mean = sum / out.size
        var ss = 0f
        for (k in out.indices) {
            out[k] -= mean
            ss += out[k] * out[k]
        }
        val norm = sqrt(ss).coerceAtLeast(0.18f)
        for (k in out.indices) out[k] /= norm
    }

    @Synchronized
    fun update(frame: PreviewLumaFrame, currentZoom: Float, currentRollDeg: Float): LiveTrackingState {
        val box = state.trackedBox ?: return state
        val grid = CompositionAnalyzer.orientLumaToPortrait(frame, gridW, gridH)
        val gain = currentZoom / previousZoom
        val px = 0.5f + (box.centerX - 0.5f) * gain
        val py = 0.5f + (box.centerY - 0.5f) * gain
        var best = -1f
        var bx = px
        var by = py
        var scale = 1f
        fun tryMatch(cx: Float, cy: Float, factor: Float) {
            if (cx !in 0f..1f || cy !in 0f..1f) return
            normalize(grid, cx, cy, box.width * gain * factor, box.height * gain * factor, sample)
            var dot = 0f
            for (k in sample.indices) dot += sample[k] * template[k]
            val score = dot - 0.12f * (abs(cx - px) + abs(cy - py)) - 0.1f * abs(factor - 1f)
            if (score > best) {
                best = score
                bx = cx
                by = cy
                scale = factor
            }
        }
        tryMatch(px, py, 1f)
        if (best < 0.98f) {
            val step = if (misses >= 4) 0.06f else 0.02f
            for (y in -5..5) for (x in -5..5) tryMatch(px + x * step, py + y * step, 1f)
            val x0 = bx
            val y0 = by
            for (y in -2..2) for (x in -2..2) tryMatch(x0 + x * step / 3, y0 + y * step / 3, 1f)
            val x1 = bx
            val y1 = by
            for (factor in floatArrayOf(0.94f, 1.06f)) {
                for (y in -1..1) for (x in -1..1) tryMatch(x1 + x * 0.008f, y1 + y * 0.008f, factor)
            }
        }
        if (best < 0.48f) {
            misses++
            state = state.copy(
                hasMatch = false, isAligned = false, isBestShot = false, alignmentScore = 0f,
                arrow = GuidanceArrow.NONE, cue = "Target lost · Return to the scene or rescan",
            )
            return state
        }
        previousZoom = currentZoom
        misses = 0
        // Optical zoom changes both crop and position. A physical step changes only the required zoom.
        neededZoom = (neededZoom / scale).coerceIn(0.5f, 32f)
        val hw = box.width * gain * scale / 2
        val hh = box.height * gain * scale / 2
        val tracked = NormalizedBox(bx - hw, by - hh, bx + hw, by + hh)
        val dx = bx - 0.5f
        val dy = by - 0.5f
        val distance = hypot(dx, dy)
        val zoom = minOf(neededZoom, maxZoom)
        val zoomError = currentZoom / neededZoom - 1f
        val roll = currentRollDeg - state.targetRollDeg
        val arrow = when {
            distance > 0.05f -> when {
                abs(dx) >= abs(dy) -> if (dx > 0f) GuidanceArrow.RIGHT else GuidanceArrow.LEFT
                else -> if (dy > 0f) GuidanceArrow.DOWN else GuidanceArrow.UP
            }
            zoomError < -0.07f -> GuidanceArrow.ZOOM_IN
            zoomError > 0.07f -> GuidanceArrow.ZOOM_OUT
            abs(roll) > 2f -> if (roll > 0f) GuidanceArrow.TILT_LEFT else GuidanceArrow.TILT_RIGHT
            else -> GuidanceArrow.LOCKED
        }
        val aligned = arrow == GuidanceArrow.LOCKED
        val cue = when (arrow) {
            GuidanceArrow.RIGHT -> "Pan right"
            GuidanceArrow.LEFT -> "Pan left"
            GuidanceArrow.UP -> "Tilt up"
            GuidanceArrow.DOWN -> "Tilt down"
            GuidanceArrow.ZOOM_IN -> if (currentZoom >= maxZoom * 0.98f) "Step closer" else "Zoom in to %1.1f×".format(zoom)
            GuidanceArrow.ZOOM_OUT -> "Zoom out to %1.1f×".format(zoom)
            GuidanceArrow.TILT_LEFT -> "Rotate left %.0f°".format(abs(roll))
            GuidanceArrow.TILT_RIGHT -> "Rotate right %.0f°".format(abs(roll))
            else -> "Ready · Hold steady"
        }
        val score = (1f - distance - abs(zoomError) * 0.5f - abs(roll) / 30f).coerceIn(0f, 1f)
        state = state.copy(
            trackedBox = tracked, targetZoom = zoom, cue = cue, arrow = arrow,
            alignmentScore = score, hasMatch = true, isAligned = aligned, isBestShot = aligned && score >= 0.88f,
        )
        return state
    }
}
