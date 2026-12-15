package lila.tournament
package knockout

import chess.{ Black, ByColor, White }
import monocle.syntax.all.*

import lila.core.game.{ Game, GameRule, IdGenerator, NewPlayer, OnStart, Source }
import lila.core.round.RoundBus
import lila.core.userId.UserId

final class KnockoutApi(
    repo: KnockoutRepo,
    playerRepo: PlayerRepo,
    tournamentRepo: TournamentRepo,
    gameRepo: lila.core.game.GameRepo,
    gameProxy: lila.core.game.GameProxy,
    roundApi: lila.core.round.RoundApi,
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
              KnockoutBracket.build(
                // rating seeding: the strongest player meets the weakest one
                players.sortBy(p => (-p.rating.value, p.userId.value)).map(_.userId),
                identity,
                tour.consolation
              ),
              tour.knockoutBestOf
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
            case Some(winner) =>
              awardPoint(m, game, winner, blitzDraw = isBlitz && game.winnerUserId.isEmpty)
            case None if m.blitzGameId.isEmpty => createBlitz(game, m)
            case None => funit

  /** A game of the pair is over: the winner takes a point, and the pair is played until someone has enough.
    */
  private def awardPoint(m: MatchDoc, game: Game, winner: UserId, blitzDraw: Boolean): Funit =
    m.sideOf(winner)
      .so: side =>
        // colours alternate: the side that had black gets white in the next game of the series
        val nextWhite = m.whiteSide.fold(side)(KnockoutSeries.opposite)
        repo
          .claimPoint(m.docId, game.id, side, nextWhite, blitzDraw)
          .flatMap:
            case None => funit
            case Some(updated) if updated.isSeriesOver => decide(m, winner)
            case Some(_) => tournamentRepo.byId(m.tourId).flatMap(_.so(refresh))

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

  /** A player left the tournament: the opponent advances, and the running game is resigned. */
  def forfeit(tour: Tournament, userId: UserId): Funit =
    repo
      .findByPlayer(tour.id, userId)
      .flatMap:
        case None => funit
        case Some(m) =>
          List(m.playerA, m.playerB).flatten
            .find(_ != userId)
            .so: winner =>
              // decide first: the game is aborted/resigned afterwards, and must not be recreated
              decide(m, winner).flatMap(_ => resignRunningGame(m, userId))

  /** Resigns the running game, or aborts it when it is too early to resign. */
  private def resignRunningGame(m: MatchDoc, userId: UserId): Funit =
    m.blitzGameId
      .orElse(m.gameId)
      .so: gameId =>
        gameProxy
          .game(gameId)
          .map: gameOpt =>
            gameOpt
              .filter(_.playable)
              .foreach: game =>
                game
                  .player(userId)
                  .foreach: player =>
                    if game.resignable then roundApi.tell(gameId, RoundBus.Resign(player.id))
                    else roundApi.tell(gameId, RoundBus.AbortForce)

  /** A game of an undecided match is still being played. */
  def hasOngoingGames(tourId: lila.core.id.TourId): Fu[Boolean] =
    repo
      .playingGameIds(tourId)
      .flatMap:
        _.sequentially: gameId =>
          gameProxy.game(gameId).map(_.exists(_.isBeingPlayed))
      .dmap(_.contains(true))

  private def decide(m: MatchDoc, winner: UserId): Funit =
    repo
      .claimWinner(m.docId, winner)
      .flatMap: claimed =>
        if !claimed then funit
        else
          val loser = List(m.playerA, m.playerB).flatten.find(_ != winner)
          for
            _ <- (for to <- m.winnerTo; side <- m.winnerSide yield (to, side)).so: (to, side) =>
              repo.setSlot(to, side, winner)
            _ <- (for to <- m.loserTo; side <- m.loserSide; l <- loser yield (to, side, l)).so:
              (to, side, l) => repo.setSlot(to, side, l)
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

  /** Creates the game of every match that has both players, e.g. after a restart or a result. */
  def refresh(tour: Tournament): Funit =
    if tour.isFinished then funit
    else repo.readyMatches(tour.id).flatMap(_.sequentiallyVoid(createGame(tour, _)))

  private def createGame(tour: Tournament, m: MatchDoc): Funit =
    (for a <- m.playerA; b <- m.playerB yield (a, b)).so: (a, b) =>
      playerRepo
        .byTourAndUserIds(tour.id, List(a, b))
        .flatMap: players =>
          val byUser = players.map(p => p.userId -> p).toMap
          (byUser.get(a), byUser.get(b)) match
            case (Some(pa), Some(pb)) if !pa.withdraw && !pb.withdraw => startGame(tour, m, pa, pb)
            case (Some(pa), Some(pb)) if pa.withdraw && pb.withdraw => decide(m, pa.userId)
            case (Some(pa), Some(pb)) => decide(m, if pa.withdraw then pb.userId else pa.userId)
            case (Some(pa), None) => decide(m, pa.userId)
            case (None, Some(pb)) => decide(m, pb.userId)
            case (None, None) => decide(m, a)

  private def startGame(tour: Tournament, m: MatchDoc, pa: Player, pb: Player): Funit =
    // colours alternate between the games of the series; the first game is random
    val whiteSide = m.whiteSide | (if scala.util.Random.nextBoolean() then "a" else "b")
    val (white, black) = if whiteSide == "a" then (pa, pb) else (pb, pa)
    idGenerator.game.flatMap: gameId =>
      repo
        .claimGame(m.docId, gameId, whiteSide)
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
