package views

import play.api.libs.json.Json

import lila.app.UiEnv.{ *, given }
import lila.app.mashup.Preload.Homepage
import lila.core.perf.UserWithPerfs
import lila.web.ui.lobby

def home(homepage: Homepage)(using ctx: Context) =
  import homepage.*
  val nope = playban.isDefined || currentGame.isDefined || homepage.hasUnreadLichessMessage
  lobby
    .page(siteName)
    .js(
      PageModule(
        "lobby",
        Json
          .obj(
            "data" -> data,
            "showRatings" -> ctx.pref.showRatings
          )
          .add("hasUnreadLichessMessage", hasUnreadLichessMessage)
          .add("playban", playban.map(lila.playban.TempBan.lobbyJson))
      )
    )
    .graph(
      OpenGraph(
        image = assetFullUrl("logo/taktikon-favicon-512.png").some,
        title = "Тактикон — шахматы онлайн",
        url = netBaseUrl.into(Url),
        description = trans.site.siteDescription.txt()
      )
    ):
      given Option[UserWithPerfs] = homepage.me
      main(
        cls := List(
          "lobby" -> true,
          "tk-home" -> true,
          "lobby-nope" -> nope
        )
      )(
        div(cls := "tk-hero")(
          img(cls := "tk-hero__logo", src := staticAssetPath("logo/taktikon-favicon.svg"), alt := "Тактикон"),
          h1(cls := "tk-hero__title")("Тактикон"),
          p(cls := "tk-hero__subtitle")(
            "Шахматы онлайн: турниры, игры с компьютером и задача дня"
          )
        ),
        // Kept in the DOM for the lobby JS module; visually hidden by CSS.
        lobby.app,
        currentGame
          .map(c => lobby.currentGameInfo(c.pov, c.opponent))
          .orElse:
            hasUnreadLichessMessage.option(lobby.showUnreadLichessMessage)
          .orElse:
            playban.map(ban => lobby.playbanInfo(timeRemaining(ban.endsAt)))
          .getOrElse:
            if ctx.blind then views.round.ui.blindLobby(blindGames) else frag()
        ,
        // The lobby JS replaces the contents of .lobby__table, so it must exist
        // even when another panel (current game, playban) is shown.
        div(cls := List("tk-actions" -> true, "tk-actions--hidden" -> nope))(
          lobby.table,
          a(cls := "tk-action tk-action--bots", href := routes.Tournament.form)(
            span(cls := "tk-action__icon", dataIcon := Icon.Cpu),
            span(cls := "tk-action__text")(
              strong("Играть турнир с ботами"),
              small("Создать турнир, где могут играть боты")
            )
          ),
          a(cls := "tk-action tk-action--join", href := routes.Tournament.home)(
            span(cls := "tk-action__icon", dataIcon := Icon.Trophy),
            span(cls := "tk-action__text")(
              strong("Войти в турнир"),
              small("Открытые турниры и расписание")
            )
          )
        ),
        puzzle.map: p =>
          div(cls := "tk-puzzle")(
            h2(cls := "tk-puzzle__title")("Задача дня"),
            views.puzzle.bits.dailyLink(p)()
          ),
        div(cls := "tk-footer")(
          a(href := "/terms-of-service")("Условия использования"),
          a(href := "/privacy")("Конфиденциальность"),
          a(href := "/source")("Исходный код")
        )
      )
