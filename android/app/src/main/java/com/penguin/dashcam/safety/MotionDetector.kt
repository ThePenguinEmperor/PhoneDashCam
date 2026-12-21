package com.penguin.dashcam.safety

import com.penguin.dashcam.engine.Pixels

/** What one look at the picture showed. */
enum class Sight { NOTHING, MOTION, COVERED }

/**
 * Finds movement by comparing the picture with a slowly learned background, in a grid of 32 by 18 cells.
 * A change of light over the whole picture does not count.
 * @param zones One flag for each of the 16 by 9 zones, row by row; movement counts only in zones set to true. Empty means all.
 * @param minimumCells How many cells must change, which sets the smallest thing that is noticed.
 */
class MotionDetector(private val zones: List<Boolean>, private val minimumCells: Int) {
    private var background: FloatArray? = null
    private var movingLooks = 0
    private var darkLooks = 0
    private var wasLight = false

    // region looking
    /** Compares one picture with the background. */
    fun look(pixels: Pixels): Sight {
        val cells = shrink(pixels)
        return lookAt(cells)
    }

    /** Same as [look], for a picture already reduced to one brightness for each cell. */
    fun lookAt(cells: FloatArray): Sight {
        if (isNewlyCovered(cells)) return Sight.COVERED
        val known = background
        if (known == null || known.size != cells.size) {
            background = cells.copyOf()
            return Sight.NOTHING
        }
        val shift = cells.indices.map { cells[it] - known[it] }.sorted()[cells.size / 2]
        val changed = cells.indices.count { isWatched(it) && Math.abs(cells[it] - known[it] - shift) > CELL_CHANGE }
        for (index in cells.indices) known[index] += (cells[index] - known[index]) * LEARNING
        movingLooks = if (changed >= minimumCells) movingLooks + 1 else 0
        return if (movingLooks >= LOOKS_NEEDED) Sight.MOTION else Sight.NOTHING
    }

    /** Reports a lens that went from a clear picture to evenly black, once. */
    private fun isNewlyCovered(cells: FloatArray): Boolean {
        val isDark = cells.average() < DARK && cells.max() - cells.min() < FLAT
        darkLooks = if (isDark) darkLooks + 1 else 0
        if (cells.average() > LIGHT) wasLight = true
        if (darkLooks < DARK_LOOKS || !wasLight) return false
        wasLight = false
        return true
    }
    // endregion looking

    // region cells
    private fun shrink(pixels: Pixels): FloatArray {
        val cells = FloatArray(COLUMNS * ROWS)
        for (index in cells.indices) {
            val left = index % COLUMNS * pixels.width / COLUMNS
            val top = index / COLUMNS * pixels.height / ROWS
            val right = maxOf(left + 1, (index % COLUMNS + 1) * pixels.width / COLUMNS)
            val bottom = maxOf(top + 1, (index / COLUMNS + 1) * pixels.height / ROWS)
            var sum = 0
            for (y in top until bottom) for (x in left until right) sum += pixels.brightness(x, y)
            cells[index] = sum.toFloat() / ((right - left) * (bottom - top))
        }
        return cells
    }

    private fun isWatched(cell: Int): Boolean {
        val zone = cell / COLUMNS / 2 * ZONE_COLUMNS + cell % COLUMNS / 2
        return zones.getOrElse(zone) { true }
    }
    // endregion cells

    companion object {
        const val COLUMNS = 32
        const val ROWS = 18
        const val ZONE_COLUMNS = 16
        private const val CELL_CHANGE = 14f
        private const val LEARNING = 0.05f
        private const val LOOKS_NEEDED = 2
        private const val DARK = 14.0
        private const val LIGHT = 45.0
        private const val FLAT = 10f
        private const val DARK_LOOKS = 8
    }
}
