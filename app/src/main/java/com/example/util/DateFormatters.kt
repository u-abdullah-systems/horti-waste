package com.example.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thread-local date/time formatters to avoid repeated SimpleDateFormat allocations
 * inside LazyColumn items, charts, and sync callbacks on low-end devices.
 */
object DateFormatters {
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("hh:mm a", Locale.US)
    }
    private val dateKeyFormat = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd", Locale.US)
    }
    private val shortDayFormat = ThreadLocal.withInitial {
        SimpleDateFormat("dd MMM", Locale.US)
    }
    private val dayOfWeekFormat = ThreadLocal.withInitial {
        SimpleDateFormat("EEE", Locale.US)
    }
    private val fullDateFormat = ThreadLocal.withInitial {
        SimpleDateFormat("EEEE, dd MMMM yyyy", Locale.US)
    }

    fun formatTime(timestampMillis: Long): String {
        return timeFormat.get()?.format(Date(timestampMillis)) ?: ""
    }

    fun formatDateKey(timestampMillis: Long = System.currentTimeMillis()): String {
        return dateKeyFormat.get()?.format(Date(timestampMillis)) ?: ""
    }

    data class FormattedChartDate(
        val dayLabel: String,
        val dayOfWeek: String,
        val fullDate: String
    )

    fun formatChartDate(dateString: String): FormattedChartDate {
        return try {
            val parsed = dateKeyFormat.get()?.parse(dateString)
            if (parsed != null) {
                FormattedChartDate(
                    dayLabel = shortDayFormat.get()?.format(parsed) ?: dateString,
                    dayOfWeek = dayOfWeekFormat.get()?.format(parsed) ?: "",
                    fullDate = fullDateFormat.get()?.format(parsed) ?: dateString
                )
            } else {
                FormattedChartDate(dateString, "", dateString)
            }
        } catch (_: Exception) {
            FormattedChartDate(dateString, "", dateString)
        }
    }
}
