package lila.tournament
package knockout

import reactivemongo.api.bson.*

import lila.core.id.{ GameId, TourId }
import lila.core.userId.UserId
import lila.db.dsl.{ *, given }

import KnockoutBracket.*

final class KnockoutRepo(coll: Coll)(using Executor):

  case class MatchDoc(
      docId: String,
      tourId: TourId,
      a: String,
      b: String,
      winnerTo: Option[String],
      winnerSide: Option[String],
      loserTo: Option[String],
      loserSide: Option[String],
      gameId: Option[GameId],
      blitzGameId: Option[GameId],
      winner: Option[UserId]
  ):
    def playerA: Option[UserId] = player(a)
    def playerB: Option[UserId] = player(b)
    private def player(s: String): Option[UserId] = Option.when(s.startsWith("p:"))(UserId(s.stripPrefix("p:")))

  def insert(tourId: TourId, plan: Plan): Funit =
    val byId = plan.matches.map(m => m.id -> m).toMap
    val winnerLinks = links(plan, byId, isWinner = true)
    val loserLinks = links(plan, byId, isWinner = false)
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
        "ls" -> lSide
      )
    val singleDocs = plan.singles.map: s =>
      bdoc(
        "_id" -> s"$tourId:place-${s.place}",
        "tid" -> tourId,
        "place" -> s.place,
        "s" -> encode(resolveBye(s.slot, byId))
      )
    coll.insert.many(matchDocs ++ singleDocs).void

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

  def findByGame(gameId: GameId): Fu[Option[MatchDoc]] =
    coll
      .find(bdoc("$or" -> List(bdoc("gid" -> gameId), bdoc("bgid" -> gameId))))
      .one[Bdoc]
      .dmap(_.flatMap(readMatch))

  def setGame(docId: String, gameId: GameId): Funit =
    coll.update.one(bdoc("_id" -> docId), set("gid" -> gameId)).void

  def setBlitzGame(docId: String, gameId: GameId): Funit =
    coll.update.one(bdoc("_id" -> docId), set("bgid" -> gameId)).void

  /** An aborted game did not happen: the match can be played again. */
  def clearGames(docId: String): Funit =
    coll.update.one(bdoc("_id" -> docId), unset("gid", "bgid")).void

  def setWinner(docId: String, winner: UserId): Funit =
    coll.update.one(bdoc("_id" -> docId), set("win" -> winner)).void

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
      a = a,
      b = b,
      winnerTo = doc.getAsOpt[String]("wt"),
      winnerSide = doc.getAsOpt[String]("ws"),
      loserTo = doc.getAsOpt[String]("lt"),
      loserSide = doc.getAsOpt[String]("ls"),
      gameId = doc.getAsOpt[GameId]("gid"),
      blitzGameId = doc.getAsOpt[GameId]("bgid"),
      winner = doc.getAsOpt[UserId]("win")
    )

  private def docId(tourId: TourId, matchId: String) = s"$tourId:$matchId"

  /** For every match: the match and side its winner (or loser) feeds into. */
  private def links(
      plan: Plan,
      byId: Map[String, Match],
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
