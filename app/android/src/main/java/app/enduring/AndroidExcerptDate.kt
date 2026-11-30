package app.enduring

import java.time.LocalDate

fun dateForExcerpt(month: Int, day: Int, year: Int): LocalDate =
    LocalDate.of(CatalogRules.excerptYear(month, day, year), month, day)
