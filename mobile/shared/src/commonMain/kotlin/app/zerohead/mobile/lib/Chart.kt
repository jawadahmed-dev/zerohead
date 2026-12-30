package app.zerohead.mobile.lib

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class ChartSeries(val name: String, val values: List<Double?>, val words: List<String>)

internal class ChartData(
    val shape: String,
    val labels: List<String>,
    val series: List<ChartSeries>,
    val unit: String,
) {
    val bars = shape == "bar" || shape == "stacked_bar"
    val ring = shape == "ring"
    val empty = series.none { line -> line.values.any { it != null && (!ring || it > 0) } }

    // Scale before adding, subtracting or dividing. Even a stack of six 1e308s fits.
    private val largest = series.maxOf { line -> line.values.maxOf { abs(it ?: 0.0) } }
    val exponent = if (largest == 0.0) 0 else floor(log10(largest)).toInt().coerceIn(-323, 308)
    private val scale = 10.0.pow(exponent)
    val points = series.map { line -> line.values.map { it?.div(scale) } }
    val axis: ChartAxis = run {
        var low = Double.POSITIVE_INFINITY
        var high = Double.NEGATIVE_INFINITY
        for (i in labels.indices) {
            var positive = 0.0
            var negative = 0.0
            for (line in points) {
                val value = line[i] ?: continue
                if (shape == "stacked_bar") {
                    if (value > 0) positive += value else negative += value
                    low = minOf(low, negative)
                    high = maxOf(high, positive)
                } else {
                    low = minOf(low, value)
                    high = maxOf(high, value)
                }
            }
        }
        if (empty) ChartAxis(0.0, 1.0, 4) else chartAxis(low, high, bars || shape == "area")
    }

    /** Fraction at the end of each slice, clockwise from twelve o'clock. */
    val ends = if (ring && !empty) {
        val total = points.single().sumOf { it ?: 0.0 }
        var sum = 0.0
        points.single().map { sum += it ?: 0.0; (sum / total).toFloat() }
    } else emptyList()

    fun row(i: Int) = labels[i] + ". " + series.joinToString(", ") { "${it.name}: ${it.words[i]}" }

    fun tick(i: Int): String {
        val value = axis.low + axis.step * i
        if (abs(value) < axis.step * 0.001) return "0"
        // A common multiplier belongs in the axis caption for very large and small figures.
        val shifted = if (exponent in -2..4) value * scale else value
        val rounded = (abs(shifted) * 10_000_000).roundToLong()
        val fraction = (rounded % 10_000_000).toString().padStart(7, '0').trimEnd('0')
        return (if (value < 0) "−" else "") + (rounded / 10_000_000) + if (fraction.isEmpty()) "" else ".$fraction"
    }
}

internal class ChartAxis(val low: Double, val step: Double, val intervals: Int) {
    val high = low + step * intervals
    fun fraction(value: Double) = ((value - low) / (step * intervals)).toFloat().coerceIn(0f, 1f)
}

/** Arguments are in the scaled units above. Keep neighbouring ticks distinct even for nearly equal values. */
internal fun chartAxis(min: Double, max: Double, zero: Boolean): ChartAxis {
    var low = if (zero) minOf(min, 0.0) else min
    var high = if (zero) maxOf(max, 0.0) else max
    if (low == high && low == 0.0) return ChartAxis(0.0, 1.0, 4)
    if (high - low < 0.001) {
        val pad = if (low == high) 0.5 else 0.001
        low -= pad
        high += pad
    }
    val aim = (high - low) / 4
    val base = 10.0.pow(floor(log10(aim)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * base >= aim } * base
    val start = floor(low / step)
    return ChartAxis(start * step, step, (ceil(high / step) - start).roundToInt())
}

// These are observations, not costs to round up. Keep the original decimal digits in the table.
internal fun chartNumber(raw: String, unit: String): String {
    val sign = if (raw.startsWith('-')) "-" else ""
    val unsigned = raw.removePrefix("-").lowercase()
    val number = unsigned.substringBefore('e')
    val whole = number.substringBefore('.').reversed().chunked(3).joinToString(",").reversed()
    val fraction = number.substringAfter('.', "").trimEnd('0').padEnd(if (unit == "number" || unit == "percent") 0 else 2, '0')
    val decimal = if (fraction.isEmpty()) whole else "$whole.$fraction"
    val amount = decimal + if ('e' in unsigned) "e" + unsigned.substringAfter('e') else ""
    return when (unit) {
        "number" -> sign + amount
        "percent" -> "$sign$amount%"
        "USD" -> "$sign$$amount"
        else -> "$sign$unit $amount"
    }
}

internal fun chartData(payload: JsonObject): ChartData? {
    val shape = payload.text("shape")?.takeIf { it in listOf("line", "area", "bar", "stacked_bar", "ring") } ?: return null
    val unit = when (val kind = payload.text("unit")) {
        "money" -> payload.text("currency") ?: return null
        "number", "percent" -> kind
        else -> return null
    }
    val labels = (payload["labels"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content ?: return null } ?: return null
    val lines = payload["series"] as? JsonArray ?: return null
    if (labels.size !in 1..200 || lines.size !in 1..6 || (shape == "ring" && (labels.size > 8 || lines.size != 1))) return null
    val series = lines.map { item ->
        val line = item as? JsonObject ?: return null
        val values = line["values"] as? JsonArray ?: return null
        if (values.size != labels.size) return null
        val words = mutableListOf<String>()
        val numbers = values.map { n ->
            if (n == JsonNull) {
                words.add("—")
                null
            } else {
                if (n !is JsonPrimitive || n.isString) return null
                val value = n.content.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
                if (shape == "ring" && value < 0) return null
                words.add(chartNumber(n.content, unit))
                value
            }
        }
        ChartSeries(line.text("name") ?: return null, numbers, words)
    }
    return ChartData(shape, labels, series, unit)
}
