package lila.tournament
package ui

import chess.Rated
import play.api.libs.json.*

import lila.common.Json.given
import lila.common.String.html.markdownLinksOrRichText
import lila.core.config.NetDomain
import lila.core.team.LightTeam
import lila.gathering.Condition.WithVerdicts
import lila.gathering.ui.GatheringUi
import lila.ui.*
import lila.ui.ScalatagsTemplate.{ *, given }

final class TournamentShow(helpers: Helpers, gathering: GatheringUi)(
    variantTeamLinks: Map[chess.variant.Variant.LilaKey, (LightTeam, Frag)]
)(using NetDomain):
  import helpers.{ *, given }

  def apply(
      tour: Tournament,
      verdicts: lila.gathering.Condition.WithVerdicts,
      shieldOwner: Option[UserId],
      data: JsObject,
      chat: Option[(Frag, JsObject)],
      streamers: Frag
  )(using ctx: Context) =
    val extraCls = tour.scheduleData.so: (freq, speed) =>
      s" tour-sched tour-sched-${freq.name} tour-speed-${speed.name} tour-variant-${tour.variant.key} tour-id-${tour.id}"
    basePage(tour)
      .js:
        PageModule(
          "tournament",
          Json.obj(
            "data" -> data,
            "userId" -> ctx.userId,
            "chat" -> chat._2F,
            "showRatings" -> ctx.pref.showRatings
          )
        )
      .csp(_.withLilaHttp):
        main(cls := s"tour variant-${tour.variant.key}$extraCls")(
          st.aside(cls := "tour__side"):
            side(tour, verdicts, shieldOwner, chat._1F, streamers)
          ,
          div(cls := "tour__main")(div(cls := "box")),
          tour.isCreated.option(div(cls := "tour__faq"):
            faq.forTour(tour))
        )

  def restricted(tour: Tournament)(using ctx: Context) =
    basePage(tour):
      main(cls := s"tour variant-${tour.variant.key}")(
        st.aside(cls := "tour__side"):
          side(tour, WithVerdicts(Nil), none, none, emptyFrag)
        ,
        div(cls := "tour__main")(
          div(cls := "tour__main"):
            div(cls := "box")(
              div(cls := "tour__main__header")(h1(tour.name())),
              tour.winnerId.map: winnerId =>
                p(cls := "box__pad")(
                  trans.arena.tournamentWinners(),
                  ":  ",
                  userIdLink(winnerId.some)
                )
            )
        ),
        tour.isCreated.option(div(cls := "tour__faq"):
          faq.forTour(tour))
      )

  private def basePage(tour: Tournament)(using ctx: Context) =
    Page(s"${tour.name()} #${tour.id}")
      .i18n(_.arena)
      .i18nOpt(tour.isTeamBattle, _.team)
      .css:
        if tour.isTeamBattle then "tournament.show.team-battle"
        else "tournament.show"
      .graph(
        title = s"${tour.name()}: ${tour.variant.name} ${tour.clock.show} ${tour.rated.name} #${tour.id}",
        url = routeUrl(routes.Tournament.show(tour.id)),
        description =
          s"${tour.nbPlayers} players compete in the ${showEnglishDate(tour.startsAt)} ${tour.name()}. " +
            (if tour.knockout then
               s"${tour.clock.show} ${tour.rated.name} knockout games are played" +
                 (if tour.knockoutBestOf > 1 then s", best of ${tour.knockoutBestOf} in every pair,"
                  else "") +
                 (if tour.consolation then " with a consolation bracket." else ".")
             else s"${tour.clock.show} ${tour.rated.name} games are played during ${tour.minutes} minutes.") +
            " " +
            tour.winnerId.fold("Winner is not yet decided."): winnerId =>
              s"${titleNameOrId(winnerId)} takes the prize home!"
      )

  object side:

    private val separator = " • "

    def apply(
        tour: Tournament,
        verdicts: lila.gathering.Condition.WithVerdicts,
        shieldOwner: Option[UserId],
        chat: Option[Frag],
        streamers: Frag
    )(using ctx: Context) =
      frag(
        div(cls := "tour__meta")(
          st.section(cls := "tour__meta__head", dataIcon := tour.perfType.icon.toString)(
            div(
              p(
                tour.clock.show,
                separator,
                variantLink(tour.variant, tour.perfType, shortName = true),
                tour.position.isDefined.so(s"$separator${trans.site.thematic.txt()}"),
                separator,
                tour.durationString
              ),
              lila.gathering.ui.translateRated(tour.rated),
              separator,
              if tour.knockout then
                frag(
                  if tour.consolation then "на выбывание, с утешительной сеткой" else "на выбывание",
                  if tour.knockoutBestOf > 1 then s", до ${tour.knockoutBestOf / 2 + 1} побед в паре" else ""
                )
              else trans.arena.arena(),
              (Granter.opt(_.ManageTournament) || ctx.is(tour.createdBy)).option(
                frag(
                  " ",
                  a(href := routes.Tournament.edit(tour.id), title := trans.arena.editTournament.txt())(
                    iconTag(Icon.Gear)
                  )
                )
              ),
              Granter
                .opt(_.GamesModView)
                .option(
                  frag(
                    " ",
                    a(
                      href := routes.Tournament.moderation(tour.id, "recentlyCreated"),
                      title := "Moderation"
                    )(iconTag(Icon.Agent))
                  )
                )
            )
          ),
          tour.teamBattle.map(teamBattle(tour)),
          variantTeamLinks
            .get(tour.variant.key)
            .filter: (team, _) =>
              tour.createdBy.is(UserId.lichess) || tour.singleTeamId.has(team.id)
            .map: (team, link) =>
              st.section(
                if isMyTeamSync(team.id) then frag(trans.team.team(), " ", link)
                else trans.team.joinLichessVariantTeam(link)
              ),
          div(cls := "scrollable-content")(
            shieldOwner.map: owner =>
              st.section(cls := "description")(
                p(cls := "defender", dataIcon := Icon.Shield)(
                  trans.arena.defenderLabel(),
                  " ",
                  userIdLink(owner.some)
                )
              ),
            tour.description.map: d =>
              st.section(cls := "description")(markdownLinksOrRichText(d)),
            tour.payouts.map(gathering.payouts),
            List(
              tour.noBerserk.option(
                div(cls := "text", dataIcon := Icon.Berserk)(trans.arena.noBerserkAllowed())
              ),
              tour.noStreak.option(
                div(cls := "text", dataIcon := Icon.Fire)(trans.arena.noArenaStreaks())
              ),
              tour.isScheduled.not.option(frag(small(trans.site.by(userIdLink(tour.createdBy.some))), br)),
              (!tour.isStarted || (tour.isScheduled && tour.position.isDefined))
                .option(absClientInstant(tour.startsAt))
            ).flatten.nonEmptyOption.map(st.section(_)),
            tour.startingPosition
              .map: pos =>
                st.section(a(href := pos.url)(pos.name))
              .orElse(tour.position.map { fen =>
                st.section(
                  trans.site.customPosition(),
                  separator,
                  lila.ui.bits.fenAnalysisLink(fen.into(chess.format.Fen.Full))
                )
              })
          ),
          gathering.verdicts(verdicts, tour.perfType, tour.isEnterable),
          tour.nonOfficialPrize.option(gathering.userPrizeDisclaimer(tour.createdBy)),
          List(shieldOwner, tour.description, tour.payouts)
            .exists(_.isDefined)
            .option(button(cls := "disclosure"))
        ),
        streamers,
        sideBotsWarning(tour),
        chat
      )

    private def sideBotsWarning(tour: Tournament) =
      tour.conditions.allowsBots.option:
        div(cls := "tour__bots-warning")(
          img(src := staticAssetPath("images/icons/bot.webp")),
          div(
            h2("Bot tournament"),
            p(
              "The organizer has decided to let ",
              userTitleTag(chess.PlayerTitle.BOT),
              " accounts play in this tournament."
            ),
            p("You will have to face ", strong("chess engines"), " in some of your games.")
          )
        )

    private def teamBattle(tour: Tournament)(battle: TeamBattle)(using ctx: Context) =
      st.section(cls := "team-battle", dataIcon := Icon.Group):
        div(
          p(
            trans.team.battleOfNbTeams.pluralSame(battle.teams.size),
            " ",
            a(href := routes.Cms.lonePage(lila.core.id.CmsPageKey("team-battle-faq"))):
              iconTag(Icon.InfoCircle)
          ),
          trans.team.nbLeadersPerTeam.pluralSame(battle.nbLeaders),
          (ctx.is(tour.createdBy) || Granter.opt(_.ManageTournament)).option(
            frag(
              " ",
              a(href := routes.Tournament.teamBattleEdit(tour.id), title := trans.arena.editTeamBattle.txt()):
                iconTag(Icon.Gear)
            )
          )
        )
  end side

  object faq:

    import trans.arena as tra

    def page(using Context) =
      Page(trans.site.tournamentFAQ.txt()).css("bits.page")(pageContent)

    def pageContent(using Context) =
      main(cls := "page-small box box-pad page")(
        boxTop(
          h1(
            a(href := routes.Tournament.home, dataIcon := Icon.LessThan, cls := "text"),
            trans.site.tournamentFAQ()
          )
        ),
        div(cls := "body")(apply())
      )

    def forTour(tour: Tournament)(using Context) =
      if tour.knockout then knockout(tour)
      else apply(tour.rated.some, tour.isPrivate.option(tour.id))

    private def knockout(tour: Tournament) =
      val consolation = tour.consolation
      val bestOf = tour.knockoutBestOf
      val wins = bestOf / 2 + 1
      frag(
        h2("Формат"),
        p("Олимпийская система: проигравший пару выбывает, победитель проходит в следующий круг."),
        h2("Как составляются пары"),
        p(
          "Пары первого круга составляются по рейтингу: самый сильный игрок играет с самым слабым, второй по силе — с предпоследним и так далее. Если игроков нечётное число, сильнейшие проходят в следующий круг без игры (bye)."
        ),
        consolation.option(
          frag(
            h2("Утешительная сетка"),
            p(
              "Проигравшие продолжают играть между собой за остальные места: проигравшие первого круга разыгрывают места 5–8, проигравшие полуфиналов — 3–4 место."
            )
          )
        ),
        (if bestOf > 1 then
           frag(
             h2(s"Серия до $wins побед"),
             p(
               s"Пара играется серией: побеждает тот, кто первым выиграет $wins партии (максимум $bestOf партий). Цвета чередуются: цвет первой партии определяется случайно, дальше игроки меняются цветами в каждой следующей партии. Игрок, набравший нужное число побед, проходит дальше, остальные партии серии не играются."
             )
           )
         else
           frag(
             h2("Одна партия"),
             p("Победитель пары определяется результатом одной партии.")
           )
        ),
        h2("Ничьих нет"),
        p(
          "Предложения ничьей отключены. Если партия закончилась патом, играется блиц 1+0 со случайными цветами. Если и блиц закончился патом, победа в этой партии присуждается чёрным."
        ),
        h2("Какие цвета"),
        p(
          if bestOf > 1 then
            "Цвета чередуются между партиями серии: в первой партии они определяются случайно."
          else "Цвета в паре определяются случайно."
        ),
        h2("Когда турнир заканчивается"),
        p(
          "Турнир идёт, пока не будут сыграны все пары сетки, даже если отведённое на турнир время уже истекло: начатые партии доигрываются, а недогранные пары не обрываются."
        )
      )

    def apply(rated: Option[Rated] = None, privateId: Option[TourId] = None)(using Context) =
      frag(
        privateId.map: id =>
          frag(
            h2(trans.arena.thisIsPrivate()),
            p(trans.arena.shareUrl(routeUrl(routes.Tournament.show(id))))
          ),
        p(trans.arena.willBeNotified()),
        h2(trans.arena.isItRated()),
        p:
          rated.fold(trans.arena.someRated()): r =>
            if r.yes then trans.arena.isRated() else trans.arena.isNotRated()
        ,
        h2(tra.howAreScoresCalculated()),
        p(tra.howAreScoresCalculatedAnswer()),
        h2(tra.berserk()),
        p(tra.berserkAnswer()),
        h2(tra.howIsTheWinnerDecided()),
        p(tra.howIsTheWinnerDecidedAnswer()),
        h2(tra.howArePlayersPaired()),
        p(tra.howDoesPairingWorkAnswer()),
        h2(tra.howDoesItEnd()),
        p(tra.howDoesItEndAnswer()),
        h2(tra.otherRules()),
        p(tra.thereIsACountdown()),
        p(tra.drawingWithinNbMoves.pluralSame(10)),
        p(tra.drawStreakStandard(30)),
        p(tra.drawStreakVariants()),
        table(cls := "slist slist-pad")(
          thead(
            tr(
              th(tra.variant()),
              th(tra.minimumGameLength())
            )
          ),
          tbody(
            tr(
              td(fragList(List(trans.variant.standard(), trans.variant.chess960(), trans.variant.horde()))),
              td(30)
            ),
            tr(
              td(
                fragList(
                  List(trans.variant.antichess(), trans.variant.crazyhouse(), trans.variant.kingOfTheHill())
                )
              ),
              td(20)
            ),
            tr(
              td(
                fragList(
                  List(trans.variant.threeCheck(), trans.variant.atomic(), trans.variant.racingKings())
                )
              ),
              td(10)
            )
          )
        )
      )
  end faq
