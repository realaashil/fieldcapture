package com.fieldcapture.domain.quality

/** Pure image-quality metrics over a [GrayFrame]. */
object QualityMetrics {

    /** Mean luma across the frame, 0..255. */
    fun meanLuma(frame: GrayFrame): Double {
        var sum = 0L
        for (b in frame.luma) sum += (b.toInt() and 0xFF)
        return sum.toDouble() / frame.luma.size
    }

    /**
     * Variance of the Laplacian over the frame — the standard sharpness proxy.
     * Higher = sharper; a flat frame is 0. Uses the 4-neighbour discrete
     * Laplacian (4*c - up - down - left - right) over interior pixels.
     */
    fun laplacianVariance(frame: GrayFrame): Double {
        if (frame.width < 3 || frame.height < 3) return 0.0
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        for (y in 1 until frame.height - 1) {
            for (x in 1 until frame.width - 1) {
                val lap = 4 * frame.at(x, y) -
                    frame.at(x - 1, y) - frame.at(x + 1, y) -
                    frame.at(x, y - 1) - frame.at(x, y + 1)
                val v = lap.toDouble()
                sum += v
                sumSq += v * v
                n++
            }
        }
        if (n == 0) return 0.0
        val mean = sum / n
        return sumSq / n - mean * mean
    }

    /**
     * Fraction of a [grid]×[grid] tiling whose cells carry real detail (mean
     * absolute Laplacian above [edgeFloor]). ~1.0 when the subject fills the
     * frame, low when a small subject sits in a mostly empty frame, 0 when flat.
     * A proxy for "is the subject framed and filling the shot".
     */
    fun contentCoverage(frame: GrayFrame, grid: Int = 4, edgeFloor: Double = 8.0): Double {
        if (frame.width < 3 || frame.height < 3) return 0.0

        // Per-pixel absolute Laplacian (0 on the border).
        val abs = DoubleArray(frame.width * frame.height)
        for (y in 1 until frame.height - 1) {
            for (x in 1 until frame.width - 1) {
                val lap = 4 * frame.at(x, y) -
                    frame.at(x - 1, y) - frame.at(x + 1, y) -
                    frame.at(x, y - 1) - frame.at(x, y + 1)
                abs[y * frame.width + x] = kotlin.math.abs(lap).toDouble()
            }
        }

        var cellsWithContent = 0
        for (gy in 0 until grid) {
            for (gx in 0 until grid) {
                val x0 = gx * frame.width / grid
                val x1 = (gx + 1) * frame.width / grid
                val y0 = gy * frame.height / grid
                val y1 = (gy + 1) * frame.height / grid
                var sum = 0.0
                var count = 0
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        sum += abs[y * frame.width + x]
                        count++
                    }
                }
                if (count > 0 && sum / count > edgeFloor) cellsWithContent++
            }
        }
        return cellsWithContent.toDouble() / (grid * grid)
    }
}
