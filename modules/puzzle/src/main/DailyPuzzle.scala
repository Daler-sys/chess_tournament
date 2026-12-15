package lila.puzzle

import java.time.Instant

import scalalib.ThreadLocalRandom.odds

import lila.core.misc.puzzle.DailyChange
import lila.db.dsl.{ *, given }
import lila.memo.CacheApi.*

import Puzzle.BSONFields as F

final private[puzzle] class DailyPuzzle(
    colls: PuzzleColls,
    pathApi: PuzzlePathApi,
    cacheApi: lila.memo.CacheApi
)(using Executor, Scheduler):

  import BsonHandlers.given

  private val cache =
    cacheApi.unit[Option[DailyPuzzle.WithHtml]]("puzzle.daily"):
      _.refreshAfterWrite(1.minutes).buildAsyncTimeoutZero()(_ => find)

  def get: Fu[Option[DailyPuzzle.WithHtml]] = cache.getUnit

  private def find: Fu[Option[DailyPuzzle.WithHtml]] =
    val now = nowInstant
    val startOfToday = DailyPuzzleSchedule.startOfToday(now)

    findCurrent(startOfToday)
      .flatMap:
        case puzzle @ Some(_) => fuccess(puzzle)
        case None =>
          findNewBiased(startOfToday).flatMap:
            case puzzle @ Some(_) => fuccess(puzzle)
            case None =>
              findPrevious.addEffect:
                case Some(puzzle) =>
                  logger.warn(s"Daily puzzle fallback to previous ${puzzle.id}: no task for $startOfToday")
                case None => ()
      .recover { case e: Exception =>
        logger.error("find daily", e)
        none
      }
      .map2: puzzle =>
        import lila.ui.ChessHelper.*
        import scalatags.Text.all.span
        val ui = chessgroundMini(puzzle.fenAfterInitialMove.board, puzzle.color, puzzle.line.head.some)(span)
        DailyPuzzle.WithHtml(puzzle, Html(ui))

  private def findCurrent(startOfToday: Instant) = colls.puzzle:
    _.find(
      bdoc(
        F.day
          .gte(startOfToday)
          .lt(DailyPuzzleSchedule.startOfTomorrow(startOfToday))
      )
    )
      .sort(sort.desc(F.day))
      .one[Puzzle]

  private def findPrevious = colls.puzzle:
    _.find(bdoc(F.day.exists(true)))
      .sort(sort.desc(F.day))
      .one[Puzzle]

  private val maxTries = 10
  private val minPlaysBase = 9000
  private def findNewBiased(
      startOfToday: Instant,
      tries: Int = 0,
      rejectedIds: Set[PuzzleId] = Set.empty
  ): Fu[Option[Puzzle]] =
    import PuzzleTheme.*
    val minPlays = minPlaysBase * (maxTries - tries) / maxTries

    def tryAgain(ids: Set[PuzzleId]): Fu[Option[Puzzle]] =
      if tries < maxTries then findNewBiased(startOfToday, tries + 1, ids) else fuccess(none)

    selectNew(minPlays, rejectedIds).flatMap:
      case None => tryAgain(rejectedIds)
      case Some(p) if p.hasTheme(anastasiaMate, arabianMate) && !odds(3) && tries < maxTries =>
        tryAgain(rejectedIds + p.id).flatMap:
          case found @ Some(_) => fuccess(found)
          case None => claimDailyPuzzle(p, startOfToday)
      case Some(p) => claimDailyPuzzle(p, startOfToday)

  private def claimDailyPuzzle(puzzle: Puzzle, startOfToday: Instant): Fu[Option[Puzzle]] =
    colls
      .puzzle:
        _.update.one(bid(puzzle.id) ++ F.day.exists(false), set(F.day -> startOfToday)).map(_.n > 0)
      .flatMap:
        case true =>
          fuccess(puzzle.some).addEffect: _ =>
            lila.common.Bus.pub(DailyChange(puzzle.id))
            logger.info(s"Daily puzzle ${puzzle.id} for $startOfToday")
        case false => findCurrent(startOfToday)

  private def selectNew(minPlays: Int, rejectedIds: Set[PuzzleId]): Fu[Option[Puzzle]] =
    colls
      .path:
        _.aggregateOne(): framework =>
          import framework.*
          val forbiddenThemes = List(PuzzleTheme.oneMove) :::
            odds(2).so(List(PuzzleTheme.checkFirst))
          Match(pathApi.select(PuzzleAngle.mix, PuzzleTier.top, 2150 to 2300)) -> List(
            Sample(3),
            Project(bdoc("ids" -> true, "_id" -> false)),
            UnwindField("ids"),
            PipelineOperator:
              lookup.simple(
                from = colls.puzzle.name,
                as = "puzzle",
                local = "ids",
                foreign = "_id",
                pipe = List(
                  bdoc(
                    "$match" -> bdoc(
                      Puzzle.BSONFields.id.nin(rejectedIds.map(_.value).toSeq),
                      Puzzle.BSONFields.plays.gt(minPlays),
                      Puzzle.BSONFields.day.exists(false),
                      Puzzle.BSONFields.issue.exists(false),
                      Puzzle.BSONFields.themes.nin(forbiddenThemes.map(_.key))
                    )
                  )
                )
              )
            ,
            UnwindField("puzzle"),
            ReplaceRootField("puzzle"),
            AddFields(bdoc("dayScore" -> bdoc("$multiply" -> barr("$plays", "$vote")))),
            Sort(Descending("dayScore")),
            Limit(1)
          )
      .map(_.flatMap(puzzleReader.readOpt))

object DailyPuzzle:
  type Try = () => Fu[Option[DailyPuzzle.WithHtml]]

  case class WithHtml(puzzle: Puzzle, html: Html)
