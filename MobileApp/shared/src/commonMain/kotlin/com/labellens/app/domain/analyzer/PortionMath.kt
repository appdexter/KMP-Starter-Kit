package com.labellens.app.domain.analyzer

import com.labellens.app.domain.model.AppLanguage
import com.labellens.app.domain.model.NutritionFact
import com.labellens.app.domain.model.PortionInfo
import com.labellens.app.domain.model.PortionMode
import kotlin.math.roundToInt

object PortionMath {

    /**
     * Shared regex fragment matching locale-formatted numbers on nutrition labels:
     * plain integers (1200), decimal point (12.5), decimal comma (12,5),
     * US/UK thousands (1,200 / 1,200.5), and EU thousands (1.200 / 1.200,5).
     */
    const val LOCALE_NUMBER_PATTERN: String = "[0-9]+(?:[.,][0-9]+)*"

    private val amountWithUnitRegex = Regex(
        "^\\s*($LOCALE_NUMBER_PATTERN)\\s*(%|kg|mg|mcg|µg|g)?(?:\\b|\$)",
        RegexOption.IGNORE_CASE,
    )

    private val servingSizeRegex = Regex(
        "(?i)(?:serving\\s*size|per\\s*serving|khẩu\\s*phần(?:\\s*mỗi\\s*lần)?)\\s*[:\\-]?\\s*([0-9a-zA-Z\\s()/,.\"-]+?)(?=\\s*\\.\\s+|\\s*\\.\$|\\n|;|,?\\s*(?:calories|servings|amount|năng\\s*lượng)|\$)",
    )

    private val servingsPerContainerRegex = Regex(
        "(?i)(?:about|approx\\.?|khoảng)?\\s*($LOCALE_NUMBER_PATTERN)\\s*(?:servings\\s*per\\s*container|servings\\s*per\\s*package|servings|khẩu\\s*phần\\s*mỗi\\s*hộp)",
    )

    private val altServingsPerContainerRegex = Regex(
        "(?i)servings\\s*per\\s*container\\s*[:\\-]?\\s*(?:about|approx\\.?)?\\s*($LOCALE_NUMBER_PATTERN)",
    )

    /**
     * Parses a locale-formatted numeric string from food labels into a [Double].
     *
     * Rules (designed for food-label safety so sodium/sugar are never under-reported by 1000x):
     * 1. Both '.' and ',' present: the last separator is the decimal point; the other is stripped as thousands
     *    (e.g. "1,200.5" -> 1200.5, "1.200,5" -> 1200.5).
     * 2. Multiple identical separators (e.g. "1,200,000" or "1.200.000"): all are thousands separators.
     * 3. Single ',' (left,right):
     *    - right.length != 3 or left == "0" -> decimal comma ("12,5" -> 12.5, "0,8" -> 0.8, "0,500" -> 0.5).
     *    - left in 1..3 digits and right.length == 3 -> thousands separator ("1,200" -> 1200.0),
     *      avoiding 1000x under-reporting on US/UK labels like "Sodium 1,200mg".
     * 4. Single '.' (left.right):
     *    - right.length != 3 or left == "0" -> decimal point ("12.5" -> 12.5, "1.2" -> 1.2, "0.500" -> 0.5).
     *    - left in 1..3 digits and right.length == 3 -> EU thousands separator ("1.200" -> 1200.0):
     *      nutrition labels report decimals to 1-2 places, never 3, so when ambiguous we prefer
     *      the non-under-reporting thousands interpretation.
     */
    fun parseLocaleNumber(raw: String): Double? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        if (!cleaned.all { it.isDigit() || it == '.' || it == ',' }) return null
        if (cleaned.none { it.isDigit() }) return null

        val hasDot = cleaned.contains('.')
        val hasComma = cleaned.contains(',')

        val normalized = when {
            !hasDot && !hasComma -> cleaned

            hasDot && hasComma -> {
                val lastDot = cleaned.lastIndexOf('.')
                val lastComma = cleaned.lastIndexOf(',')
                if (lastDot > lastComma) {
                    // US/UK style: 1,200.5 -> remove commas
                    val intParts = cleaned.substring(0, lastDot).split(',')
                    if (intParts.any { it.isEmpty() } || intParts.drop(1).any { it.length != 3 }) return null
                    cleaned.replace(",", "")
                } else {
                    // EU style: 1.200,5 -> remove dots, replace comma with dot
                    val intParts = cleaned.substring(0, lastComma).split('.')
                    if (intParts.any { it.isEmpty() } || intParts.drop(1).any { it.length != 3 }) return null
                    cleaned.replace(".", "").replace(',', '.')
                }
            }

            hasComma -> {
                val parts = cleaned.split(',')
                if (parts.any { it.isEmpty() }) return null
                if (parts.size > 2) {
                    if (parts.drop(1).any { it.length != 3 }) return null
                    parts.joinToString("")
                } else {
                    val left = parts[0]
                    val right = parts[1]
                    if (right.length == 3 && left.length in 1..3 && left != "0") {
                        left + right
                    } else {
                        "$left.$right"
                    }
                }
            }

            else -> {
                // Only dot(s)
                val parts = cleaned.split('.')
                if (parts.any { it.isEmpty() }) return null
                if (parts.size > 2) {
                    if (parts.drop(1).any { it.length != 3 }) return null
                    parts.joinToString("")
                } else {
                    val left = parts[0]
                    val right = parts[1]
                    if (right.length == 3 && left.length in 1..3 && left != "0") {
                        left + right
                    } else {
                        cleaned
                    }
                }
            }
        }

        return normalized.toDoubleOrNull()
    }

    /**
     * Converts a numeric value with mass unit ("mg", "g", "kg", "mcg", "µg") into milligrams.
     */
    fun toMilligrams(value: Double, unit: String): Double = when (unit.lowercase().trim()) {
        "g" -> value * 1000.0
        "kg" -> value * 1_000_000.0
        "mcg", "µg" -> value / 1000.0
        else -> value // "mg" or default
    }

    /**
     * Converts a numeric value with mass unit ("g", "mg", "kg", "mcg", "µg") into grams.
     */
    fun toGrams(value: Double, unit: String): Double = when (unit.lowercase().trim()) {
        "mg" -> value / 1000.0
        "kg" -> value * 1000.0
        "mcg", "µg" -> value / 1_000_000.0
        else -> value // "g" or default
    }

    /**
     * Unit-aware parser for nutrition amount strings (e.g. "520mg", "1,200 mg", "1.2g", "0,8 g") into milligrams.
     * Returns null for percentages (e.g. "2%") or unparseable strings.
     */
    fun parseAmountInMg(amount: String, defaultUnit: String = "mg"): Double? {
        val match = amountWithUnitRegex.find(amount.trim()) ?: return null
        val unit = match.groupValues[2].trim()
        if (unit == "%") return null
        val value = parseLocaleNumber(match.groupValues[1]) ?: return null
        return toMilligrams(value, unit.ifEmpty { defaultUnit })
    }

    /**
     * Unit-aware parser for nutrition amount strings (e.g. "12,5g", "10 g", "500mg") into grams.
     * Returns null for percentages (e.g. "2%") or unparseable strings.
     */
    fun parseAmountInGrams(amount: String, defaultUnit: String = "g"): Double? {
        val match = amountWithUnitRegex.find(amount.trim()) ?: return null
        val unit = match.groupValues[2].trim()
        if (unit == "%") return null
        val value = parseLocaleNumber(match.groupValues[1]) ?: return null
        return toGrams(value, unit.ifEmpty { defaultUnit })
    }

    /**
     * Extracts serving size and servings per container from raw label text.
     */
    fun parsePortionInfo(rawText: String): PortionInfo {
        var size: String? = null
        val sizeMatch = servingSizeRegex.find(rawText)
        if (sizeMatch != null) {
            val candidate = sizeMatch.groupValues[1].trim().trimEnd('.', ';', ',')
            if (candidate.length in 2..40) {
                size = candidate
            }
        }

        var servings: Double? = null
        val sMatch = altServingsPerContainerRegex.find(rawText) ?: servingsPerContainerRegex.find(rawText)
        if (sMatch != null) {
            servings = parseLocaleNumber(sMatch.groupValues[1])
        }

        val hasMultiple = servings != null && servings > 1.0
        return PortionInfo(
            servingSize = size,
            servingsPerContainer = servings,
            hasMultipleServings = hasMultiple,
        )
    }

    /**
     * Determines whether the [1 Serving] / [Whole Pack] toggle should be visible.
     * Shown ONLY when servings per container > 1.
     */
    fun shouldShowToggle(servingsPerContainer: Double?): Boolean = servingsPerContainer != null && servingsPerContainer > 1.0

    /**
     * Default selection:
     * Whole Pack when servings per container is between 1.5 and 3.5 inclusive;
     * otherwise 1 Serving.
     */
    fun defaultPortionMode(servingsPerContainer: Double?): PortionMode {
        if (servingsPerContainer == null || servingsPerContainer <= 1.0) {
            return PortionMode.SINGLE_SERVING
        }
        return if (servingsPerContainer in 1.5..3.5) {
            PortionMode.WHOLE_PACK
        } else {
            PortionMode.SINGLE_SERVING
        }
    }

    /**
     * Calculates added sugar / sugar details: grams and teaspoons (grams / 4, one decimal).
     */
    fun calculateSugarTeaspoons(grams: Double): Double {
        val tsp = grams / 4.0
        return (tsp * 10.0).roundToInt() / 10.0
    }

    /**
     * Calculates sodium percentage of the 2,300 mg daily reference.
     */
    fun calculateSodiumPercentDailyValue(mg: Double): Int = ((mg / 2300.0) * 100.0).roundToInt()

    /**
     * Calculates grams of salt equivalent: sodium mg * 2.5 / 1000, one decimal.
     */
    fun calculateSaltEquivalentGrams(mg: Double): Double {
        val saltG = (mg * 2.5) / 1000.0
        return (saltG * 10.0).roundToInt() / 10.0
    }

    /**
     * Formats secondary detail for sugar.
     */
    fun formatSugarSecondaryDetail(grams: Double, language: AppLanguage): String {
        val tsp = calculateSugarTeaspoons(grams)
        val tspFormatted = if (tsp % 1.0 == 0.0) "${tsp.toInt()}.0" else "$tsp"
        return when (language) {
            AppLanguage.VIETNAMESE -> "$tspFormatted muỗng cà phê đường"
            AppLanguage.ENGLISH -> "$tspFormatted tsp"
        }
    }

    /**
     * Formats secondary detail for sodium: % DV and salt equivalent.
     */
    fun formatSodiumSecondaryDetail(mg: Double, language: AppLanguage): String {
        val pct = calculateSodiumPercentDailyValue(mg)
        val saltEq = calculateSaltEquivalentGrams(mg)
        val saltEqFormatted = if (saltEq % 1.0 == 0.0) "${saltEq.toInt()}.0" else "$saltEq"
        return when (language) {
            AppLanguage.VIETNAMESE -> "$pct% Nhu cầu hằng ngày • ${saltEqFormatted}g muối quy đổi"
            AppLanguage.ENGLISH -> "$pct% DV • ${saltEqFormatted}g salt eq"
        }
    }

    /**
     * Scales nutrition facts based on the selected PortionMode and servingsPerContainer factor.
     */
    fun scaleNutritionFacts(
        facts: List<NutritionFact>,
        mode: PortionMode,
        servingsPerContainer: Double?,
        language: AppLanguage,
    ): List<NutritionFact> {
        val factor = if (mode == PortionMode.WHOLE_PACK && servingsPerContainer != null && servingsPerContainer > 1.0) {
            servingsPerContainer
        } else {
            1.0
        }

        return facts.map { fact ->
            scaleFact(fact, factor, language)
        }
    }

    private fun scaleFact(fact: NutritionFact, factor: Double, language: AppLanguage): NutritionFact {
        val amountStr = fact.amount.trim()
        val numMatch = Regex("^($LOCALE_NUMBER_PATTERN)\\s*(.*)$").find(amountStr)
        if (numMatch == null) return fact

        val baseVal = parseLocaleNumber(numMatch.groupValues[1]) ?: return fact
        val unit = numMatch.groupValues[2].trim()
        if (unit.startsWith("%")) return fact
        val scaledVal = baseVal * factor

        val formattedAmount = if (unit.equals("kcal", ignoreCase = true) || unit.equals("cal", ignoreCase = true)) {
            "${scaledVal.roundToInt()} $unit"
        } else if (unit.equals("mg", ignoreCase = true)) {
            "${scaledVal.roundToInt()} $unit"
        } else {
            val rounded1 = (scaledVal * 10.0).roundToInt() / 10.0
            if (rounded1 % 1.0 == 0.0) {
                "${rounded1.toInt()} $unit"
            } else {
                "$rounded1 $unit"
            }
        }

        // Secondary details for sugar and sodium (unit-aware)
        val secondary = when {
            isSugarFact(fact.name) -> {
                val grams = toGrams(scaledVal, unit.ifEmpty { "g" })
                formatSugarSecondaryDetail(grams, language)
            }

            isSodiumFact(fact.name) -> {
                val mg = toMilligrams(scaledVal, unit.ifEmpty { "mg" })
                formatSodiumSecondaryDetail(mg, language)
            }

            else -> null
        }

        return fact.copy(
            amount = formattedAmount,
            secondaryDetail = secondary,
        )
    }

    private fun isSugarFact(name: String): Boolean {
        val lower = name.lowercase()
        return lower.contains("sugar") || lower.contains("đường")
    }

    private fun isSodiumFact(name: String): Boolean {
        val lower = name.lowercase()
        return lower.contains("sodium") || lower.contains("natri")
    }
}
