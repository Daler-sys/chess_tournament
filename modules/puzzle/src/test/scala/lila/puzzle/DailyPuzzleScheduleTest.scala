package lila.puzzle

import java.time.Instant

class DailyPuzzleScheduleTest extends munit.FunSuite:

  test("23:59 UTC stays in today"):
    val instant = Instant.parse("2026-12-09T23:59:59Z")
    assertEquals(
      DailyPuzzleSchedule.startOfToday(instant),
      Instant.parse("2026-12-09T00:00:00Z")
    )

  test("00:00 UTC starts new day"):
    val instant = Instant.parse("2026-12-10T00:00:00Z")
    assertEquals(
      DailyPuzzleSchedule.startOfToday(instant),
      Instant.parse("2026-12-10T00:00:00Z")
    )

  test("00:01 UTC stays in new day"):
    val instant = Instant.parse("2026-12-10T00:01:00Z")
    assertEquals(
      DailyPuzzleSchedule.startOfToday(instant),
      Instant.parse("2026-12-10T00:00:00Z")
    )

  test("startOfTomorrow is next day 00:00 UTC"):
    val instant = Instant.parse("2026-12-09T15:30:00Z")
    assertEquals(
      DailyPuzzleSchedule.startOfTomorrow(instant),
      Instant.parse("2026-12-10T00:00:00Z")
    )

  test("same day throughout the day"):
    val start = Instant.parse("2026-12-09T00:00:00Z")
    val end = Instant.parse("2026-12-09T23:59:59Z")
    assertEquals(
      DailyPuzzleSchedule.startOfToday(start),
      DailyPuzzleSchedule.startOfToday(end)
    )
