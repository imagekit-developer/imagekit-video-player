package io.imagekit.videoanalytics.core

data class ScalePercentages(
    val videoUpscalePercentage: Double,
    val videoDownscalePercentage: Double,
)

private val noScale = ScalePercentages(0.0, 0.0)

/**
 * Decoded frame size (current rendition for ABR, or file for progressive) vs painted video box.
 *
 * The scale factor actually applied to the pixels depends on how the frame is fitted
 * (CSS `object-fit` on web; `videoGravity` / `resizeMode` on native map onto the same set):
 *  - `contain` (default): uniform scale that fits the frame inside the box and letterboxes
 *    the other axis -> min(sx, sy).
 *  - `cover`: uniform scale that fills the box and crops the overflow -> max(sx, sy).
 *  - `fill`: non-uniform stretch, each axis scaled independently; reported as the
 *    larger-magnitude distortion -> max(sx, sy).
 *  - `none` / `scale-down` at native size: pixels painted 1:1 -> scale 1 (no up/down).
 */
fun computeScalePercentages(
    sourceWidth: Double,
    sourceHeight: Double,
    displayWidth: Double,
    displayHeight: Double,
    fit: String = "contain",
): ScalePercentages {
    if (sourceWidth <= 0 || sourceHeight <= 0) return noScale
    if (displayWidth <= 0 || displayHeight <= 0) return noScale

    val sx = displayWidth / sourceWidth
    val sy = displayHeight / sourceHeight

    val s = when (fit) {
        "cover", "fill" -> maxOf(sx, sy)
        "none" -> 1.0
        "scale-down" -> minOf(1.0, minOf(sx, sy))
        else -> minOf(sx, sy)
    }

    if (!s.isFinite() || s <= 0) return noScale

    if (s >= 1) return ScalePercentages(jsRound((s - 1) * 100), 0.0)
    return ScalePercentages(0.0, jsRound((1 - s) * 100))
}
