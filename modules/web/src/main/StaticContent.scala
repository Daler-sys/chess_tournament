package lila.web

import play.api.libs.json.{ JsArray, Json }
import scalatags.Text.Frag

import lila.common.HTTPRequest
import lila.common.Json.given
import lila.core.config.NetConfig
import lila.core.net.CountryCode

final class StaticContent(net: NetConfig):

  import StaticContent.*

  val robotsTxt = """User-agent: *
Allow: /
Disallow: /game/
Disallow: /@/*/download
Disallow: /games/export/
Disallow: /api/
Disallow: /opening/config/
Disallow: /study/search
Disallow: /study/embed/
Disallow: /embed/
Disallow: /video?*
Disallow: /*/video?*
Disallow: /training/of-player
Allow: /game/export/gif/thumbnail/
"""

  val manifest = Json.obj(
    "name" -> net.siteName,
    "short_name" -> net.siteName,
    "start_url" -> "/",
    "display" -> "standalone",
    "background_color" -> "#ffffff",
    "theme_color" -> "#1e90ff",
    "description" -> "Тактикон — шахматы онлайн: турниры, задачи и анализ.",
    "icons" -> List(32, 64, 128, 192, 256, 512).map: size =>
      Json.obj(
        "src" -> s"/assets/logo/taktikon-favicon-$size.png",
        "sizes" -> s"${size}x$size",
        "type" -> "image/png"
      )
  )

  def appStoreUrl(using req: Req): Url =
    if HTTPRequest.isAndroid(req) then mobileAndroidUrl else mobileIosUrl

  private val swagStoreTlds = Map(
    "US" -> "com",
    "CA" -> "ca",
    "DE" -> "de",
    "FR" -> "fr",
    "UK" -> "co.uk",
    "IT" -> "it",
    "ES" -> "es",
    "NL" -> "nl",
    "PL" -> "pl",
    "BE" -> "be",
    "DK" -> "dk",
    "AU" -> "com.au",
    "IE" -> "ie",
    "NO" -> "no",
    "CH" -> "ch",
    "FI" -> "fi",
    "SE" -> "se",
    "AT" -> "at"
  )
  def swagUrl(countryCode: Option[CountryCode]) = net.domain.isLichessProd.option:
    val tld = swagStoreTlds.getOrElse(countryCode.so(_.value), "net")
    s"https://lichess.myspreadshop.$tld/"

  val variantsJson = JsArray:
    chess.variant.Variant.list.all.map: v =>
      Json.obj(
        "id" -> v.id,
        "key" -> v.key,
        "name" -> v.name
      )

  def legacyQaQuestion(id: Int) =
    val faq = routes.Main.faq.url
    id match
      case 103 => s"$faq#acpl"
      case 258 => s"$faq#marks"
      case 13 => s"$faq#titles"
      case 87 => routes.User.ratingDistribution(PerfKey.blitz).url
      case 110 => s"$faq#name"
      case 29 => s"$faq#titles"
      case 4811 => s"$faq#lm"
      case 216 => routes.Main.app.url
      case 340 => s"$faq#trophies"
      case 6 => s"$faq#ratings"
      case 207 => s"$faq#hide-ratings"
      case 547 => s"$faq#leaving"
      case 259 => s"$faq#trophies"
      case 342 => s"$faq#provisional"
      case 50 => routes.Cms.help.url
      case 46 => s"$faq#name"
      case 122 => s"$faq#marks"
      case _ => faq

  val organizationScript: Option[Frag] =
    for base <- lila.ui.bits.organizationJson(net)
    yield lila.ui.bits.structuredDataTrusted("Organization"):
      base ++ Json.obj(
        "sameAs" -> List(
          "https://github.com/Daler-sys/chess_tournament"
        ),
        "description" -> "Тактикон — шахматы онлайн: турниры, задачи и анализ."
      )

object StaticContent:

  val mobileAndroidId = "org.lichess.mobileV2"
  val mobileAndroidUrl = Url(s"https://play.google.com/store/apps/details?id=$mobileAndroidId")
  val mobileIosUrl = Url("https://apps.apple.com/app/lichess/id1662361230")
  val mobileFdroidUrl = Url(s"https://f-droid.org/packages/$mobileAndroidId")
