package com.familyallowance.app.domain.math

/**
 * Canonical ISO-8601 weekday storage (1=Mon .. 7=Sun) displayed in Sun–Sat order
 * across both English and Hebrew UIs.
 */
object WeekDays {
    val SUN_TO_SAT_ISO_ORDER: List<Int> = listOf(7, 1, 2, 3, 4, 5, 6)

    fun normalizeIsoDay(day: Int): Int = if (day in 1..7) day else 7
}
