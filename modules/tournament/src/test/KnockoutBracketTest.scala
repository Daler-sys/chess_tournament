package lila.tournament
package knockout

import lila.core.userId.UserId

class KnockoutBracketTest extends munit.FunSuite:

  private val keepOrder: List[UserId] => List[UserId] = ps => ps

  private def players(n: Int): List[UserId] = (1 to n).toList.map(i => UserId(s"p$i"))

  private def placeMatches(plan: KnockoutBracket.Plan): Set[(Int, Int)] =
    plan.matches.flatMap(_.places).toSet

  test("8 players: final, 3-4, 5-6 and 7-8 are all played"):
    val plan = KnockoutBracket.build(players(8), keepOrder)
    assertEquals(placeMatches(plan), Set(1 -> 2, 3 -> 4, 5 -> 6, 7 -> 8))
    assertEquals(plan.singles, Nil)

  test("6 players with byes: 1-2, 3-4 and 5-6 are played"):
    val plan = KnockoutBracket.build(players(6), keepOrder)
    assertEquals(placeMatches(plan), Set(1 -> 2, 3 -> 4, 5 -> 6))
    assertEquals(plan.singles, Nil)

  test("3 players: the round 1 loser gets 3rd place without a game"):
    val plan = KnockoutBracket.build(players(3), keepOrder)
    assertEquals(placeMatches(plan), Set(1 -> 2))
    assertEquals(plan.singles.map(_.place), List(3))

  test("without consolation only the main bracket is played"):
    val plan = KnockoutBracket.build(players(8), keepOrder, consolation = false)
    assertEquals(plan.matches.map(_.group).toSet, Set("main"))
    assertEquals(plan.matches.size, 7)
    assertEquals(placeMatches(plan), Set(1 -> 2))
    assertEquals(plan.singles, Nil)

  test("without consolation the round 1 loser gets no place"):
    val plan = KnockoutBracket.build(players(3), keepOrder, consolation = false)
    assertEquals(placeMatches(plan), Set(1 -> 2))
    assertEquals(plan.singles, Nil)

  test("a draw in the bracket game starts a blitz"):
    assertEquals(KnockoutBracket.winnerOf(None, Some(UserId("black")), isBlitz = false), None)

  test("a draw in the blitz is a win for black"):
    assertEquals(KnockoutBracket.winnerOf(None, Some(UserId("black")), isBlitz = true), Some(UserId("black")))

  test("a decisive game keeps its winner in both games"):
    assertEquals(
      KnockoutBracket.winnerOf(Some(UserId("white")), Some(UserId("black")), isBlitz = false),
      Some(UserId("white"))
    )
    assertEquals(
      KnockoutBracket.winnerOf(Some(UserId("white")), Some(UserId("black")), isBlitz = true),
      Some(UserId("white"))
    )

  test("round 1 pairs follow the given order"):
    val plan = KnockoutBracket.build(players(4), keepOrder)
    val round1 = plan.matches.filter(m => m.group == "main" && m.round == 1).map(m => (m.a, m.b))
    assertEquals(
      round1,
      List(
        KnockoutBracket.Slot.Player(UserId("p1")) -> KnockoutBracket.Slot.Player(UserId("p4")),
        KnockoutBracket.Slot.Player(UserId("p2")) -> KnockoutBracket.Slot.Player(UserId("p3"))
      )
    )
