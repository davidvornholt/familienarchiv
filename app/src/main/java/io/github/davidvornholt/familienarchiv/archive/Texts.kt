package io.github.davidvornholt.familienarchiv.archive

import java.time.LocalDate

object Dates {
    /** Years in order, with three or more in a row drawn together: `1998, 2004 bis 2009`. */
    fun years(years: List<Int>): String {
        val runs = ArrayList<MutableList<Int>>()
        for (year in years) if (runs.lastOrNull()?.last() == year - 1) runs.last() += year else runs += mutableListOf(year)
        val parts = runs.flatMap { run -> if (run.size > 2) listOf("${run.first()} bis ${run.last()}") else run.map(Int::toString) }
        return if (parts.size > 7) "${years.first()} bis ${years.last()}" else parts.joinToString(", ")
    }

    private val months =
        listOf(
            "Januar",
            "Februar",
            "März",
            "April",
            "Mai",
            "Juni",
            "Juli",
            "August",
            "September",
            "Oktober",
            "November",
            "Dezember",
        )
    private val weekdays = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")

    fun parse(date: String): LocalDate? = if (date.length == 10) runCatching { LocalDate.parse(date) }.getOrNull() else null

    fun dayAndMonth(date: LocalDate) = "${date.dayOfMonth}. ${months[date.monthValue - 1]}"

    fun long(date: String): String {
        val parts = date.split('-').map { it.toIntOrNull() ?: return date }
        return when (parts.size) {
            3 -> "${parts[2]}. ${month(parts[1])} ${parts[0]}"
            2 -> "${month(parts[1])} ${parts[0]}"
            else -> date
        }
    }

    fun withWeekday(date: String) = parse(date)?.let { "${weekdays[it.dayOfWeek.value - 1]}, ${long(date)}" } ?: long(date)

    fun range(
        start: String,
        end: String,
        guess: Boolean = false,
    ): String {
        if (start.isEmpty()) return ""
        val text =
            when {
                end.isEmpty() || start == end -> long(start)
                start.length < 10 || end.length < 10 -> looseRange(start.take(7), end.take(7))
                start.take(7) == end.take(7) -> "${start.takeLast(2).toInt()}. bis ${long(end)}"
                start.take(4) == end.take(4) -> "${long(start).dropLast(5)} bis ${long(end)}"
                else -> "${long(start)} bis ${long(end)}"
            }
        return if (guess) "Etwa $text" else text
    }

    private fun looseRange(
        start: String,
        end: String,
    ) = when {
        start == end -> long(start)

        // A year with a month in it, such as 1976 to 1976-12, says no more than the year.
        start.length == 4 && end.take(4) == start -> start

        start.take(4) == end.take(4) && start.length == 7 && end.length == 7 -> "${long(start).dropLast(5)} bis ${long(end)}"

        else -> "${long(start)} bis ${long(end)}"
    }

    private fun month(number: Int) = months.getOrElse(number - 1) { "" }
}

object Counts {
    fun number(value: Int) =
        value
            .toString()
            .reversed()
            .chunked(3)
            .joinToString(".")
            .reversed()

    fun plural(
        count: Int,
        one: String,
        many: String,
    ) = "${number(count)} ${if (count == 1) one else many}"

    fun of(
        items: List<Item>,
        albums: Int = 0,
    ): String {
        val kinds = items.groupingBy { it.kind }.eachCount()
        return listOfNotNull(
            albums.takeIf { it > 0 }?.let { plural(it, "Album", "Alben") },
            kinds[Kind.PHOTO]?.let { plural(it, "Foto", "Fotos") },
            kinds[Kind.FILM]?.let { plural(it, "Film", "Filme") },
            kinds[Kind.SOUND]?.let { plural(it, "Tonaufnahme", "Tonaufnahmen") },
            kinds[Kind.DOCUMENT]?.let { plural(it, "Dokument", "Dokumente") },
        ).joinToString(" · ")
    }

    fun clock(seconds: Double): String {
        val total = seconds.toInt().coerceAtLeast(0)
        val tail = "%02d:%02d".format((total / 60) % 60, total % 60)
        return if (total >= 3600) "${total / 3600}:$tail" else tail.removePrefix("0")
    }
}
