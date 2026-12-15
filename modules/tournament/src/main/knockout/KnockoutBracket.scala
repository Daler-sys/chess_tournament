package lila.tournament
package knockout

import lila.core.userId.UserId

/** Single elimination bracket with consolation places. Round 1 pairs are seeded by rating (the strongest
  * meets the weakest), later rounds follow the tree.
  *
  * Losers of each round play a sub-bracket for the places right below the winners of that round.
  */
object KnockoutBracket:

  enum Slot:
    case Player(userId: UserId)
    case Bye
    case Winner(matchId: String)
    case Loser(matchId: String)

  case class Match(
      id: String,
      group: String,
      label: String,
      round: Int,
      a: Slot,
      b: Slot,
      places: Option[(Int, Int)] = None
  ):
    def hasBye = a == Slot.Bye || b == Slot.Bye

  case class Single(place: Int, slot: Slot)

  case class Plan(matches: List[Match], singles: List[Single])

  /** Who advances after a game. A draw in the bracket game starts a blitz; a draw in the blitz is a win for
    * black.
    */
  def winnerOf(winner: Option[UserId], black: Option[UserId], isBlitz: Boolean): Option[UserId] =
    winner.orElse(if isBlitz then black else None)

  def build(
      players: List[UserId],
      seeding: List[UserId] => List[UserId],
      consolation: Boolean = true
  ): Plan =
    val (matches, singles) =
      group(seeding(players).map(Slot.Player(_)), 1, "main", "Основная сетка", consolation)
    Plan(matches, singles)

  private def nextPowerOfTwo(n: Int): Int = Iterator.iterate(1)(_ * 2).find(_ >= n).get

  private def seedOrder(size: Int): List[Int] =
    if size == 1 then List(1)
    else seedOrder(size / 2).flatMap(seed => List(seed, size + 1 - seed))

  private def group(
      slots: List[Slot],
      base: Int,
      id: String,
      label: String,
      consolation: Boolean
  ): (List[Match], List[Single]) =
    slots match
      case Nil => (Nil, Nil)
      case single :: Nil => (Nil, List(Single(base, single)))
      case _ =>
        val seeds = seedOrder(nextPowerOfTwo(slots.size))
        val entrants = seeds.map(seed => if seed <= slots.size then slots(seed - 1) else Slot.Bye)
        rounds(entrants, 1, base, id, label, consolation)

  private def rounds(
      entrants: List[Slot],
      round: Int,
      base: Int,
      id: String,
      label: String,
      consolation: Boolean
  ): (List[Match], List[Single]) =
    if entrants.sizeIs <= 1 then (Nil, Nil)
    else
      val roundMatches = entrants
        .grouped(2)
        .zipWithIndex
        .map: (pair, i) =>
          Match(s"$id-r$round-m${i + 1}", id, label, round, pair(0), pair(1))
        .toList
      val isFinal = roundMatches.sizeIs == 1
      val matches =
        if isFinal then roundMatches.map(_.copy(places = Some(base -> (base + 1))))
        else roundMatches
      if isFinal then (matches, Nil)
      else
        val (subMatches, subSingles) =
          if consolation then
            val losers = roundMatches.filterNot(_.hasBye).map(m => Slot.Loser(m.id))
            val subBase = base + roundMatches.size
            val subLabel = s"Места $subBase–${subBase + losers.size - 1}"
            group(losers, subBase, s"$id.$round", subLabel, consolation)
          else (Nil, Nil)
        val winners = roundMatches.map(m => Slot.Winner(m.id))
        val (nextMatches, nextSingles) = rounds(winners, round + 1, base, id, label, consolation)
        (matches ++ subMatches ++ nextMatches, subSingles ++ nextSingles)
