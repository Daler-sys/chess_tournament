package lila.tournament
package knockout

class KnockoutSeriesTest extends munit.FunSuite:

  test("a single game needs one win"):
    assertEquals(KnockoutSeries.neededWins(1), 1)
    assert(KnockoutSeries.isDecided(1, 1, 0))
    assert(!KnockoutSeries.isDecided(1, 0, 0))

  test("best of three needs two wins"):
    assertEquals(KnockoutSeries.neededWins(3), 2)
    assert(!KnockoutSeries.isDecided(3, 1, 1))
    assert(KnockoutSeries.isDecided(3, 2, 1))
    assert(KnockoutSeries.isDecided(3, 0, 2))

  test("best of five needs three wins"):
    assertEquals(KnockoutSeries.neededWins(5), 3)
    assert(!KnockoutSeries.isDecided(5, 2, 1))
    assert(KnockoutSeries.isDecided(5, 1, 3))
    assert(KnockoutSeries.isDecided(5, 3, 2))

  test("the series stops as soon as one side has enough wins"):
    assert(KnockoutSeries.isDecided(3, 2, 0))
    assert(KnockoutSeries.isDecided(5, 3, 0))
    assert(KnockoutSeries.isDecided(5, 3, 1))

  test("colours alternate between the games of a pair"):
    assertEquals(KnockoutSeries.opposite("a"), "b")
    assertEquals(KnockoutSeries.opposite("b"), "a")

  test("offered series lengths are odd"):
    assert(KnockoutSeries.choices.forall(n => n > 0 && n % 2 == 1))
    assert(KnockoutSeries.choices.contains(KnockoutSeries.default))
