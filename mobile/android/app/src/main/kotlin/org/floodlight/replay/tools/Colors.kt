package org.floodlight.replay.tools

import org.floodlight.replay.capture.Pixels

object Colors {
    /** Name of the average color in the middle tenth of the picture. Lighting changes the answer. */
    fun middle(image: Pixels): String {
        var r = 0L; var g = 0L; var b = 0L; var n = 0
        for (y in image.height * 45 / 100..image.height * 55 / 100) for (x in image.width * 45 / 100..image.width * 55 / 100) {
            val p = image.argb[y.coerceAtMost(image.height - 1) * image.width + x.coerceAtMost(image.width - 1)]
            r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255; n++
        }
        return name((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    fun name(r: Int, g: Int, b: Int): String {
        val high = maxOf(r, g, b); val low = minOf(r, g, b); val range = high - low
        if (high < 40) return "black"
        if (range < 0.16 * high || range < 14) return when { high < 95 -> "dark gray"; high < 175 -> "gray"; high < 215 -> "light gray"; else -> "white" }
        val hue = (when (high) { r -> 60.0 * (g - b) / range; g -> 120 + 60.0 * (b - r) / range; else -> 240 + 60.0 * (r - g) / range } + 360) % 360
        if (hue in 12.0..48.0 && high < 150) return "brown"
        val pale = range < 0.42 * high && high > 170
        if (pale && (hue < 20 || hue >= 320)) return "pink"
        val name = when {
            hue < 14 || hue >= 345 -> "red"; hue < 42 -> "orange"; hue < 68 -> "yellow"; hue < 165 -> "green"
            hue < 195 -> "turquoise"; hue < 255 -> "blue"; hue < 290 -> "purple"; else -> "pink"
        }
        return when { pale -> "light $name"; high < 110 -> "dark $name"; else -> name }
    }
    fun light(lux: Float) = when { lux < 3 -> "Dark"; lux < 40 -> "Dim"; lux < 200 -> "Low room light"; lux < 1000 -> "Well lit"; else -> "Very bright" }
}
