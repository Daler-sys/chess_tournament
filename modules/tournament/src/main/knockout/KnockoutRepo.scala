package lila.tournament
package knockout

import reactivemongo.api.bson.*

import lila.core.id.{ GameId, TourId }
import lila.core.userId.UserId
import lila.db.dsl.{ *, given }

import KnockoutBracket.*

case class MatchDoc(
    docId: String,
    tourId: TourId,
    group: String,
    label: String,
    round: Int,
    a: String,
    b: String,
    places: Option[(Int, Int)],
    winnerTo: Option[String],
    winnerSide: Option[String],
    loserTo: Option[String],
    loserSide: Option[String],
    gameId: Option[GameId],
    blitzGameId: Option[GameId],
    blitzBlack: Option[String],
    blitzDraw: Boolean,
    bestOf: Int,
    winsA: Int,
    winsB: Int,
    whiteSide: Option[String],
    winner: Option[UserId]
):
  def playerA: Option[UserId] = player(a)
  def playerB: Option[UserId] = player(b)
  private def player(s: String): Option[UserId] = Option.when(s.startsWith("p:"))(UserId(s.stripPrefix("p:")))

  def sideOf(userId: UserId): Option[String] =
    if playerA.contains(userId) then Some("a")
    else if playerB.contains(userId) then Some("b")
    else None

  /** Wins needed to take the pair. */
  def isSeriesOver: Boolean = KnockoutSeries.isDecided(bestOf, winsA, winsB)

case class SingleDoc(place: Int, slot: String)

final class KnockoutRepo(coll: Coll)(using Executor):

  def insert(tourId: TourId, plan: Plan, bestOf: Int): Funit =
    val byId = plan.matches.map(m => m.id -> m).toMap
    val winnerLinks = links(plan, isWinner = true)
    val loserLinks = links(plan, isWinner = false)
    val matchDocs = plan.matches.map: m =>
      val (wTo, wSide) = winnerLinks.getOrElse(m.id, (None, None))
      val (lTo, lSide) = loserLinks.getOrElse(m.id, (None, None))
      bdoc(
        "_id" -> docId(tourId, m.id),
        "tid" -> tourId,
        "g" -> m.group,
        "l" -> m.label,
        "r" -> m.round,
        "a" -> encode(resolveBye(m.a, byId)),
        "b" -> encode(resolveBye(m.b, byId)),
        "p" -> m.places.map((first, second) => List(first, second)),
        "wt" -> wTo.map(docId(tourId, _)),
        "ws" -> wSide,
        "lt" -> lTo.map(docId(tourId, _)),
        "ls" -> lSide,
        "bo" -> bestOf
      )
    val singleDocs = plan.singles.map: s =>
      bdoc(
        "_id" -> s"$tourId:place-${s.place}",
        "tid" -> tourId,
        "place" -> s.place,
        "s" -> encode(resolveBye(s.slot, byId))
      )
    coll.insert.many(matchDocs ++ singleDocs).void

  def all(tourId: TourId): Fu[(List[MatchDoc], List[SingleDoc])] =
    coll
      .find(bdoc("tid" -> tourId))
      .cursor[Bdoc]()
      .listAll()
      .dmap: docs =>
        val matches = docs.filter(_.contains("r")).flatMap(readMatch)
        val singles = docs.flatMap: d =>
          for
            place <- d.getAsOpt[Int]("place")
            slot <- d.getAsOpt[String]("s")
          yield SingleDoc(place, slot)
        (matches, singles)

  def removeByTour(tourId: TourId): Funit =
    coll.delete.one(bdoc("tid" -> tourId)).void

  /** Matches where both players are known and no game was created yet. */
  def readyMatches(tourId: TourId): Fu[List[MatchDoc]] =
    coll
      .find(
        bdoc(
          "tid" -> tourId,
          "a" -> bdoc("$regex" -> "^p:"),
          "b" -> bdoc("$regex" -> "^p:"),
          "gid" -> bdoc("$exists" -> false),
          "win" -> bdoc("$exists" -> false)
        )
      )
      .cursor[Bdoc]()
      .listAll()
      .dmap(_.flatMap(readMatch))

  /** The undecided match with both players known. A player can only be in one at a time; bye matches and
    * matches waiting for another result are skipped.
    */
  def findByPlayer(tourId: TourId, userId: UserId): Fu[Option[MatchDoc]] =
    coll
      .find(
        bdoc(
          "tid" -> tourId,
          "win" -> bdoc("$exists" -> false),
          "a" -> bdoc("$regex" -> "^p:"),
          "b" -> bdoc("$regex" -> "^p:"),
          "$or" -> List(bdoc("a" -> s"p:${userId.value}"), bdoc("b" -> s"p:${userId.value}"))
        )
      )
      .one[Bdoc]
      .dmap(_.flatMap(readMatch))

  /** The game a player is currently playing in this knockout tournament. */
  def currentGameId(tourId: TourId, userId: UserId): Fu[Option[GameId]] =
    coll
      .find(
        bdoc(
          "tid" -> tourId,
          "win" -> bdoc("$exists" -> false),
          "a" -> bdoc("$regex" -> "^p:"),
          "b" -> bdoc("$regex" -> "^p:"),
          "$and" -> List(
            bdoc(
              "$or" -> List(bdoc("gid" -> bdoc("$exists" -> true)), bdoc("bgid" -> bdoc("$exists" -> true)))
            ),
            bdoc("$or" -> List(bdoc("a" -> s"p:${userId.value}"), bdoc("b" -> s"p:${userId.value}")))
          )
        )
      )
      .one[Bdoc]
      .dmap(_.flatMap(readMatch).flatMap(m => m.blitzGameId.orElse(m.gameId)))

  /** The games attached to matches that are not decided yet. */
  def playingGameIds(tourId: TourId): Fu[List[GameId]] =
    coll
      .find(
        bdoc(
          "tid" -> tourId,
          "win" -> bdoc("$exists" -> false),
          "$or" -> List(bdoc("gid" -> bdoc("$exists" -> true)), bdoc("bgid" -> bdoc("$exists" -> true)))
        )
      )
      .cursor[Bdoc]()
      .listAll()
      .dmap(_.flatMap(readMatch).flatMap(m => m.blitzGameId.orElse(m.gameId)))

  def findByGame(gameId: GameId): Fu[Option[MatchDoc]] =
    coll
      .find(bdoc("$or" -> List(bdoc("gid" -> gameId), bdoc("bgid" -> gameId))))
      .one[Bdoc]
      .dmap(_.flatMap(readMatch))

  /** Only the first caller gets to create the game of an undecided match. The side that plays white is fixed
    * here so the colours can alternate between the games of the series.
    */
  def claimGame(docId: String, gameId: GameId, whiteSide: String): Fu[Boolean] =
    coll.update
      .one(
        bdoc("_id" -> docId, "gid" -> bdoc("$exists" -> false), "win" -> bdoc("$exists" -> false)),
        set("gid" -> gameId, "wside" -> whiteSide)
      )
      .map(_.n == 1)

  def claimBlitzGame(docId: String, gameId: GameId, blackSide: String): Fu[Boolean] =
    coll.update
      .one(
        bdoc("_id" -> docId, "bgid" -> bdoc("$exists" -> false), "win" -> bdoc("$exists" -> false)),
        set("bgid" -> gameId, "bblack" -> blackSide) ++ unset("bdraw")
      )
      .map(_.n == 1)

  /** A game of the pair is over: the winning side takes a point, the game is detached and the colours of the
    * next game are set. Only the first report of this game counts, so a repeated finish event cannot score
    * twice.
    */
  def claimPoint(
      docId: String,
      gameId: GameId,
      side: String,
      nextWhite: String,
      blitzDraw: Boolean
  ): Fu[Option[MatchDoc]] =
    coll.update
      .one(
        bdoc(
          "_id" -> docId,
          "win" -> bdoc("$exists" -> false),
          "$or" -> List(bdoc("gid" -> gameId), bdoc("bgid" -> gameId))
        ),
        inc(if side == "a" then "wa" -> 1 else "wb" -> 1) ++
          set("wside" -> nextWhite, "bdraw" -> blitzDraw) ++
          unset("gid", "bgid")
      )
      .flatMap: res =>
        if res.n == 1 then byId(docId) else fuccess(none)

  def byId(docId: String): Fu[Option[MatchDoc]] =
    coll.find(bdoc("_id" -> docId)).one[Bdoc].dmap(_.flatMap(readMatch))

  /** An aborted game did not happen: the match can be played again. */
  def clearGames(docId: String): Funit =
    coll.update.one(bdoc("_id" -> docId), unset("gid", "bgid", "bblack", "bdraw")).void

  /** An aborted blitz keeps the bracket game and replay only the blitz. */
  def clearBlitz(docId: String): Funit =
    coll.update.one(bdoc("_id" -> docId), unset("bgid", "bblack", "bdraw")).void

  /** Only the first caller gets to decide the match. */
  def claimWinner(docId: String, winner: UserId): Fu[Boolean] =
    coll.update
      .one(bdoc("_id" -> docId, "win" -> bdoc("$exists" -> false)), set("win" -> winner))
      .map(_.n == 1)

  def setSlot(docId: String, side: String, userId: UserId): Funit =
    coll.update.one(bdoc("_id" -> docId), set(side -> s"p:${userId.value}")).void

  private def readMatch(doc: Bdoc): Option[MatchDoc] =
    for
      id <- doc.getAsOpt[String]("_id")
      tourId <- doc.getAsOpt[TourId]("tid")
      a <- doc.getAsOpt[String]("a")
      b <- doc.getAsOpt[String]("b")
    yield MatchDoc(
      docId = id,
      tourId = tourId,
      group = doc.getAsOpt[String]("g") | "",
      label = doc.getAsOpt[String]("l") | "",
      round = doc.getAsOpt[Int]("r") | 1,
      a = a,
      b = b,
      places = doc.getAsOpt[List[Int]]("p").collect { case List(first, second) => (first, second) },
      winnerTo = doc.getAsOpt[String]("wt"),
      winnerSide = doc.getAsOpt[String]("ws"),
      loserTo = doc.getAsOpt[String]("lt"),
      loserSide = doc.getAsOpt[String]("ls"),
      gameId = doc.getAsOpt[GameId]("gid"),
      blitzGameId = doc.getAsOpt[GameId]("bgid"),
      blitzBlack = doc.getAsOpt[String]("bblack"),
      blitzDraw = doc.getAsOpt[Boolean]("bdraw") | false,
      bestOf = doc.getAsOpt[Int]("bo") | 1,
      winsA = doc.getAsOpt[Int]("wa") | 0,
      winsB = doc.getAsOpt[Int]("wb") | 0,
      whiteSide = doc.getAsOpt[String]("wside"),
      winner = doc.getAsOpt[UserId]("win")
    )

  private def docId(tourId: TourId, matchId: String) = s"$tourId:$matchId"

  /** For every match: the match and side its winner (or loser) feeds into. */
  private def links(
      plan: Plan,
      isWinner: Boolean
  ): Map[String, (Option[String], Option[String])] =
    val pairs = for
      m <- plan.matches
      (slot, side) <- List(m.a -> "a", m.b -> "b")
      source <- slot match
        case Slot.Winner(id) if isWinner => List(id)
        case Slot.Loser(id) if !isWinner => List(id)
        case _ => Nil
    yield source -> (Some(m.id), Some(side))
    pairs.toMap

  /** A bye match is decided at insert time: its winner is the other side. */
  private def resolveBye(slot: Slot, byId: Map[String, Match]): Slot = slot match
    case Slot.Winner(id) =>
      byId.get(id) match
        case Some(m) if m.hasBye => resolveBye(if m.a == Slot.Bye then m.b else m.a, byId)
        case _ => slot
    case _ => slot

  private def encode(slot: Slot): String = slot match
    case Slot.Player(userId) => s"p:${userId.value}"
    case Slot.Bye => "bye"
    case Slot.Winner(matchId) => s"w:$matchId"
    case Slot.Loser(matchId) => s"l:$matchId"
