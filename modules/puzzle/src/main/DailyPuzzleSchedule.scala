package lila.puzzle

import java.time.Instant
import java.time.temporal.ChronoUnit

/** Calendar-day boundaries in UTC, used to pick and store the daily puzzle. */
object DailyPuzzleSchedule:

  def startOfToday(instant: Instant): Instant = instant.truncatedTo(ChronoUnit.DAYS)

  def startOfTomorrow(instant: Instant): Instant =
    startOfToday(instant).plus(1, ChronoUnit.DAYS)

  def isCurrentDay(day: Instant, instant: Instant): Boolean =
    !day.isBefore(startOfToday(instant)) && day.isBefore(startOfTomorrow(instant))
