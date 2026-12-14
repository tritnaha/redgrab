package app.redgrab

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The shapes the crop frame can be held to. [ratio]: width / height in pixels; null = none of its own (see [CropRect.lock]). */
enum class CropShape(val label: String, val ratio: Float?) {
    Free("Free", null), Original("Original", null), Square("1:1", 1f), Portrait("4:5", 4f / 5f), Tall("9:16", 9f / 16f), Wide("16:9", 16f / 9f)
}

/**
 * The part of the picture an edit keeps, in fractions of the picture as the editor shows it (turned and
 * mirrored as chosen): 0,0 is its top left corner, 1,1 its bottom right.
 */
data class CropRect(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    enum class Corner(val isLeft: Boolean, val isTop: Boolean) { TopLeft(true, true), TopRight(false, true), BottomLeft(true, false), BottomRight(false, false) }

    val width get() = right - left
    val height get() = bottom - top
    /** Nothing is cut away. */
    val isFull get() = left <= EDGE && top <= EDGE && right >= 1f - EDGE && bottom >= 1f - EDGE

    /** The frame slid by [dx], [dy], stopped at the picture's edges. */
    fun moved(dx: Float, dy: Float): CropRect {
        val x = dx.coerceIn(-left, 1f - right)
        val y = dy.coerceIn(-top, 1f - bottom)
        return CropRect(left + x, top + y, right + x, bottom + y)
    }

    /**
     * The frame with [corner] dragged to [x], [y]; the opposite corner stays where it is. [k]: the shape to
     * keep, as width / height in these fractions (see [lock]); null = any shape.
     */
    fun dragged(corner: Corner, x: Float, y: Float, k: Float? = null): CropRect {
        val ax = if (corner.isLeft) right else left
        val ay = if (corner.isTop) bottom else top
        val maxW = if (corner.isLeft) ax else 1f - ax
        val maxH = if (corner.isTop) ay else 1f - ay
        var w = (if (corner.isLeft) ax - x else x - ax).coerceIn(min(MIN, maxW), maxW)
        var h = (if (corner.isTop) ay - y else y - ay).coerceIn(min(MIN, maxH), maxH)
        if (k != null && k > 0f) {
            // The larger of what the finger asks for, in the shape, and no further than the picture goes.
            w = max(w, h * k); h = w / k
            if (w > maxW) { w = maxW; h = w / k }
            if (h > maxH) { h = maxH; w = h * k }
        }
        return CropRect(if (corner.isLeft) ax - w else ax, if (corner.isTop) ay - h else ay, if (corner.isLeft) ax else ax + w, if (corner.isTop) ay else ay + h)
    }

    /**
     * The frame as whole, even pixels of a [w]×[h] picture (video encoders want even sizes), as (left, top, width, height).
     */
    fun pixels(w: Int, h: Int): IntArray {
        fun even(v: Float, most: Int) = ((v / 2f).roundToInt() * 2).coerceIn(0, most)
        val pw = even(width * w, w - w % 2).coerceAtLeast(2)
        val ph = even(height * h, h - h % 2).coerceAtLeast(2)
        val px = even(left * w, w).coerceAtMost(w - pw)
        val py = even(top * h, h).coerceAtMost(h - ph)
        return intArrayOf(px, py, pw, ph)
    }

    /** The frame moved onto whole, even pixels of a [w]×[h] picture: what is written is exactly what [pixels] says. */
    fun snapped(w: Int, h: Int): CropRect {
        if (isFull || w <= 0 || h <= 0) return this
        val (x, y, pw, ph) = pixels(w, h)
        return CropRect(x.toFloat() / w, y.toFloat() / h, (x + pw).toFloat() / w, (y + ph).toFloat() / h)
    }

    companion object {
        /** The smallest side a frame can be dragged to, as a fraction of the picture's. */
        const val MIN = 0.12f
        private const val EDGE = 0.002f

        /**
         * A shape as width / height in fractions of a picture whose own shape (width / height in pixels) is [picture]:
         * what [dragged] keeps. Null for [CropShape.Free]. "Original" is the picture's own shape.
         */
        fun lock(shape: CropShape, picture: Float): Float? = when (shape) {
            CropShape.Free -> null
            CropShape.Original -> 1f
            else -> if (picture > 0f) shape.ratio!! / picture else null
        }

        /** The largest frame of [shape] in a picture of shape [picture], in its middle. Free and Original: the whole picture. */
        fun of(shape: CropShape, picture: Float): CropRect {
            val k = lock(shape, picture) ?: return CropRect()
            val w = if (k >= 1f) 1f else k
            val h = if (k >= 1f) 1f / k else 1f
            return CropRect((1f - w) / 2f, (1f - h) / 2f, (1f + w) / 2f, (1f + h) / 2f)
        }
    }
}
