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
        repo.insert(
          tour.id,
          KnockoutBracket.build(players.map(_.userId), ps => scala.util.Random.shuffle(ps))
        )
      .flatMap(_ => refresh(tour))

  /** A game without a winner is a stalemate (or another draw).
    *
    * Stalemate in the bracket game starts a 1-minute blitz with random colours. Stalemate in the blitz is a win for
    * black.
    */
  def onGameFinished(game: Game): Funit =
    repo
      .findByGame(game.id)
      .flatMap:
        case None => funit
        case Some(m) if game.aborted =>
          for
            _ <- repo.clearGames(m.docId)
            _ <- tournamentRepo.byId(m.tourId).flatMap(_.so(refresh))
          yield ()
        case Some(m) =>
          val isBlitz = m.blitzGameId.contains(game.id)
          KnockoutBracket.winnerOf(game.winnerUserId, game.blackPlayer.userId, isBlitz) match
            case Some(winner) => decide(m, winner)
            case None => createBlitz(game, m)

  private def decide(m: repo.MatchDoc, winner: UserId): Funit =
    val loser = List(m.playerA, m.playerB).flatten.find(_ != winner)
    for
      _ <- repo.setWinner(m.docId, winner)
      _ <- (for to <- m.winnerTo; side <- m.winnerSide yield (to, side)).so: (to, side) =>
        repo.setSlot(to, side, winner)
      _ <- (for to <- m.loserTo; side <- m.loserSide; l <- loser yield (to, side, l)).so:
        (to, side, l) => repo.setSlot(to, side, l)
      _ <- tournamentRepo.byId(m.tourId).flatMap(_.so(refresh))
    yield ()

  private def createBlitz(game: Game, m: repo.MatchDoc): Funit =
    (for white <- game.whitePlayer.userId; black <- game.blackPlayer.userId yield (white, black)).so:
      (whiteId, blackId) =>
        tournamentRepo.byId(m.tourId).flatMap:
          _.so: tour =>
            playerRepo.byTourAndUserIds(m.tourId, List(whiteId, blackId)).flatMap: players =>
              val byUser = players.map(p => p.userId -> p).toMap
              (for pw <- byUser.get(whiteId); pb <- byUser.get(blackId) yield (pw, pb)).so:
                (pw, pb) =>
                  val (white, black) = if scala.util.Random.nextBoolean() then (pw, pb) else (pb, pw)
                  idGenerator.game.flatMap: gameId =>
                    val fen: Option[chess.format.Fen.Full] = tour.position.map(_.into(chess.format.Fen.Full))
                    val blitz = lila.core
                      .game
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
                      _ <- repo.setBlitzGame(m.docId, blitz.id)
                      _ = onStart.exec(blitz.id)
                    yield ()

  private def refresh(tour: Tournament): Funit =
    repo.readyMatches(tour.id).flatMap(_.sequentiallyVoid(createGame(tour, _)))

  private def createGame(tour: Tournament, m: repo.MatchDoc): Funit =
    (for a <- m.playerA; b <- m.playerB yield (a, b)).so: (a, b) =>
      playerRepo
        .byTourAndUserIds(tour.id, List(a, b))
        .flatMap: players =>
          val byUser = players.map(p => p.userId -> p).toMap
          (for pa <- byUser.get(a); pb <- byUser.get(b) yield (pa, pb)).so: (pa, pb) =>
            val (white, black) = if scala.util.Random.nextBoolean() then (pa, pb) else (pb, pa)
            idGenerator.game.flatMap: gameId =>
              val fen: Option[chess.format.Fen.Full] = tour.position.map(_.into(chess.format.Fen.Full))
              val game = lila.core
                .game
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
                _ <- repo.setGame(m.docId, game.id)
                _ = onStart.exec(game.id)
              yield ()
