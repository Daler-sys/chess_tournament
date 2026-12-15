package lila.tournament
package knockout

/** A bracket pair is played as a series of games: the first side to win the majority of `bestOf` games takes
  * the pair. Colours alternate between the games of the series, the first game is random.
  *
  * Every game is decisive: a draw starts a 1 minute blitz, and a draw in the blitz is a win for black.
  */
object KnockoutSeries:

  /** Series lengths offered in the tournament form. */
  val choices: List[Int] = List(1, 3, 5)

  /** A knockout tournament is a series by default: first to two wins. */
  val default: Int = 3

  /** Wins needed to take the pair. */
  def neededWins(bestOf: Int): Int = bestOf.atLeast(1) / 2 + 1

  def isDecided(bestOf: Int, winsA: Int, winsB: Int): Boolean =
    winsA >= neededWins(bestOf) || winsB >= neededWins(bestOf)

  def opposite(side: String): String = if side == "a" then "b" else "a"
