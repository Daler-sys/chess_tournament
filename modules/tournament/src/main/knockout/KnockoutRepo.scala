package lila.tournament
package knockout

import reactivemongo.api.bson.*

import lila.core.id.TourId
import lila.db.dsl.{ *, given }

import KnockoutBracket.*

final class KnockoutRepo(coll: Coll)(using Executor):

  def insert(tourId: TourId, plan: Plan): Funit =
    val matchDocs = plan.matches.map(m => matchDoc(tourId, m))
    val singleDocs = plan.singles.map(s => singleDoc(tourId, s))
    coll.insert.many(matchDocs ++ singleDocs).void

  def removeByTour(tourId: TourId): Funit =
    coll.delete.one(bdoc("tid" -> tourId)).void

  private def matchDoc(tourId: TourId, m: Match): Bdoc =
    bdoc(
      "_id" -> s"$tourId:${m.id}",
      "tid" -> tourId,
      "g" -> m.group,
      "l" -> m.label,
      "r" -> m.round,
      "a" -> encode(m.a),
      "b" -> encode(m.b),
      "p" -> m.places.map((first, second) => List(first, second))
    )

  private def singleDoc(tourId: TourId, s: Single): Bdoc =
    bdoc(
      "_id" -> s"$tourId:place-${s.place}",
      "tid" -> tourId,
      "place" -> s.place,
      "s" -> encode(s.slot)
    )

  private def encode(slot: Slot): String = slot match
    case Slot.Player(userId) => s"p:${userId.value}"
    case Slot.Bye => "bye"
    case Slot.Winner(matchId) => s"w:$matchId"
    case Slot.Loser(matchId) => s"l:$matchId"
