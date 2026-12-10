package lila.puzzle

import java.time.{ChronoUnit, Instant}

/** Calendar-day boundaries in UTC, used to pick and store the daily puzzle. */
object DailyPuzzleSchedule:

  def startOfToday(instant: Instant): Instant = instant.truncatedTo(ChronoUnit.DAYS)

  def startOfTomorrow(instant: Instant): Instant =
    startOfToday(instant).plus(1, ChronoUnit.DAYS)
