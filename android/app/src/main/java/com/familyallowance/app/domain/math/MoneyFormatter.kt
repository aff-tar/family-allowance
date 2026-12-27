package com.familyallowance.app.domain.math

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Formats monetary amounts with 2 decimal places wrapped in Unicode LTR isolate markers
 * (\u2066...\u2069) so signs and currency symbols never invert in RTL Hebrew layouts.
 */
object MoneyFormatter {
    const val LRI = "\u2066"
    const val PDI = "\u2069"

    private val numberFormatSymbols = DecimalFormatSymbols(Locale.US).apply {
        groupingSeparator = ','
        decimalSeparator = '.'
    }

    fun format(
        amount: BigDecimal,
        currencySymbol: String,
        showPlusForPositive: Boolean = false,
    ): String {
        val scaled = amount.setScale(2, RoundingMode.HALF_UP)
        val df = DecimalFormat("#,##0.00", numberFormatSymbols)
        val absFormatted = df.format(scaled.abs())
        val sign = when {
            scaled < BigDecimal.ZERO -> "-"
            scaled > BigDecimal.ZERO && showPlusForPositive -> "+"
            else -> ""
        }
        return "$LRI$sign$currencySymbol$absFormatted$PDI"
    }

    fun formatPlainNumber(amount: BigDecimal): String {
        val scaled = amount.setScale(2, RoundingMode.HALF_UP)
        val df = DecimalFormat("0.00", numberFormatSymbols)
        return df.format(scaled)
    }
}
