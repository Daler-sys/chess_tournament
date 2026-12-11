package lila.tournament
package knockout

import chess.{ Black, ByColor, White }
import monocle.syntax.all.*

import lila.core.game.{ Game, GameRule, IdGenerator, NewPlayer, OnStart, Source }
import lila.core.userId.UserId

final class KnockoutApi(
    repo: KnockoutRepo,
    playerRepo: PlayerRepo,
    tournamentRepo: TournamentRepo,
    gameRepo: lila.core.game.GameRepo,
    newPlayer: NewPlayer,
    onStart: OnStart,
    idGenerator: IdGenerator
)(using Executor):

  def start(tour: Tournament): Funit =
    playerRepo
      .activePlayers(tour.id)
      .flatMap: players =>
        if players.sizeIs < 2 then funit
        else
          repo
            .insert(
              tour.id,
              KnockoutBracket.build(players.map(_.userId), ps => scala.util.Random.shuffle(ps))
            )
            .flatMap(_ => refresh(tour))

  /** Returns true when the game belongs to a knockout tournament.
    *
    * A game without a winner is a stalemate (or another draw). Stalemate in the bracket game starts a
    * 1-minute blitz with random colours. Stalemate in the blitz is a win for black.
    */
  def onGameFinished(game: Game): Fu[Boolean] =
    game.tournamentId.fold(fuccess(false)): tourId =>
      tournamentRepo
        .byId(tourId)
        .flatMap:
          case Some(tour) if tour.knockout => handleFinished(game).map(_ => true)
          case _ => fuccess(false)

  private def handleFinished(game: Game): Funit =
    repo
      .findByGame(game.id)
      .flatMap:
        case None => funit
        case Some(m) if game.aborted =>
          if m.blitzGameId.contains(game.id) then repo.clearBlitz(m.docId).flatMap(_ => createBlitz(game, m))
          else
            for
              _ <- repo.clearGames(m.docId)
              _ <- tournamentRepo.byId(m.tourId).flatMap(_.so(refresh))
            yield ()
        case Some(m) if m.winner.isDefined => funit
        case Some(m) =>
          val isBlitz = m.blitzGameId.contains(game.id)
          KnockoutBracket.winnerOf(game.winnerUserId, game.blackPlayer.userId, isBlitz) match
            case Some(winner) if isBlitz && game.winnerUserId.isEmpty =>
              for
                _ <- repo.setBlitzDraw(m.docId)
                _ <- decide(m, winner)
              yield ()
            case Some(winner) => decide(m, winner)
            case None if m.blitzGameId.isEmpty => createBlitz(game, m)
            case None => funit

  def removeByTour(tourId: lila.core.id.TourId): Funit = repo.removeByTour(tourId)

  def champion(tour: Tournament): Fu[Option[UserId]] =
    repo
      .all(tour.id)
      .dmap: (matches, _) =>
        matches
          .find(_.places.exists(_._1 == 1))
          .flatMap(_.winner)

  /** Every match that can be played has a winner: the bracket is over. Matches with a bye are decided at
    * insert time, so they are not played and have no winner.
    */
  def isComplete(tour: Tournament): Fu[Boolean] =
    repo
      .all(tour.id)
      .dmap: (matches, _) =>
        matches.nonEmpty && matches.forall(m => m.winner.isDefined || m.a == "bye" || m.b == "bye")

  private def decide(m: MatchDoc, winner: UserId): Funit =
    val loser = List(m.playerA, m.playerB).flatten.find(_ != winner)
    for
      _ <- repo.setWinner(m.docId, winner)
      _ <- (for to <- m.winnerTo; side <- m.winnerSide yield (to, side)).so: (to, side) =>
        repo.setSlot(to, side, winner)
      _ <- (for to <- m.loserTo; side <- m.loserSide; l <- loser yield (to, side, l)).so: (to, side, l) =>
        repo.setSlot(to, side, l)
      _ <- tournamentRepo.byId(m.tourId).flatMap(_.so(refresh))
    yield ()

  private def createBlitz(game: Game, m: MatchDoc): Funit =
    (for white <- game.whitePlayer.userId; black <- game.blackPlayer.userId yield (white, black)).so:
      (whiteId, blackId) =>
        tournamentRepo
          .byId(m.tourId)
          .flatMap:
            _.so: tour =>
              playerRepo
                .byTourAndUserIds(m.tourId, List(whiteId, blackId))
                .flatMap: players =>
                  val byUser = players.map(p => p.userId -> p).toMap
                  (for pw <- byUser.get(whiteId); pb <- byUser.get(blackId) yield (pw, pb)).so: (pw, pb) =>
                    val (white, black) = if scala.util.Random.nextBoolean() then (pw, pb) else (pb, pw)
                    val blackSide = if m.playerA.contains(black.userId) then "a" else "b"
                    idGenerator.game.flatMap: gameId =>
                      repo
                        .claimBlitzGame(m.docId, gameId, blackSide)
                        .flatMap: claimed =>
                          if !claimed then funit
                          else
                            val fen: Option[chess.format.Fen.Full] =
                              tour.position.map(_.into(chess.format.Fen.Full))
                            val blitz = lila.core.game
                              .newGame(
                                chess = chess
                                  .Game(
                                    if tour.position.isEmpty then tour.variant
                                    else chess.variant.FromPosition,
                                    fen
                                  )
                                  .copy(
                                    clock = chess.Clock
                                      .Config(chess.Clock.LimitSeconds(60), chess.Clock.IncrementSeconds(0))
                                      .toClock
                                      .some
                                  ),
                                players = ByColor(
                                  newPlayer(White, white.userId, white.rating, white.provisional),
                                  newPlayer(Black, black.userId, black.rating, black.provisional)
                                ),
                                rated = chess.Rated.No,
                                source = Source.Arena,
                                pgnImport = None,
                                rules = Set(GameRule.noDraw)
                              )
                              .withId(gameId)
                              .focus(_.metadata.tournamentId)
                              .replace(tour.id.some)
                              .start
                            for
                              _ <- gameRepo.insertDenormalized(blitz)
                              _ = onStart.exec(blitz.id)
                            yield ()

  private def refresh(tour: Tournament): Funit =
    if tour.isFinished then funit
    else repo.readyMatches(tour.id).flatMap(_.sequentiallyVoid(createGame(tour, _)))

  private def createGame(tour: Tournament, m: MatchDoc): Funit =
    (for a <- m.playerA; b <- m.playerB yield (a, b)).so: (a, b) =>
      playerRepo
        .byTourAndUserIds(tour.id, List(a, b))
        .flatMap: players =>
          val byUser = players.map(p => p.userId -> p).toMap
          (for pa <- byUser.get(a); pb <- byUser.get(b) yield (pa, pb)).so: (pa, pb) =>
            val (white, black) = if scala.util.Random.nextBoolean() then (pa, pb) else (pb, pa)
            idGenerator.game.flatMap: gameId =>
              repo
                .claimGame(m.docId, gameId)
                .flatMap: claimed =>
                  if !claimed then funit
                  else
                    val fen: Option[chess.format.Fen.Full] = tour.position.map(_.into(chess.format.Fen.Full))
                    val game = lila.core.game
                      .newGame(
                        chess = chess
                          .Game(
                            if tour.position.isEmpty then tour.variant
                            else chess.variant.FromPosition,
                            fen
                          )
                          .copy(clock = tour.clock.toClock.some),
                        players = ByColor(
                          newPlayer(White, white.userId, white.rating, white.provisional),
                          newPlayer(Black, black.userId, black.rating, black.provisional)
                        ),
                        rated = tour.rated,
                        source = Source.Arena,
                        pgnImport = None,
                        rules = Set(GameRule.noDraw)
                      )
                      .withId(gameId)
                      .focus(_.metadata.tournamentId)
                      .replace(tour.id.some)
                      .start
                    for
                      _ <- gameRepo.insertDenormalized(game)
                      _ = onStart.exec(game.id)
                    yield ()
