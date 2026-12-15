package lila.security

import play.api.libs.json.Json

class YandexIdTest extends munit.FunSuite:

  test("parse Yandex profile id login email"):
    val json = Json.parse(
      """{"id":"1000034426","login":"ivan","display_name":"Ivan","default_email":"test@yandex.ru","client_id":"x"}"""
    )
    assertEquals(
      YandexId.parseProfile(json),
      Some(YandexProfile("1000034426", Some("ivan"), Some(lila.core.email.EmailAddress("test@yandex.ru"))))
    )

  test("accept numeric id and missing email"):
    val profile = YandexId.parseProfile(Json.parse("""{"id":1000034426,"login":"ivan"}"""))
    assertEquals(profile.map(_.id), Some("1000034426"))
    assertEquals(profile.flatMap(_.email), None)

  test("reject profile without id"):
    assertEquals(YandexId.parseProfile(Json.parse("""{"login":"ivan"}""")), None)

  test("PKCE S256 challenge matches RFC 7636 example"):
    val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
    assertEquals(YandexId.codeChallenge(verifier), "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")

  test("candidate username is safe generated name"):
    assertEquals(YandexId.candidateUsername(Some("ivan"), 0), "yandex-ivan")
    assertEquals(YandexId.candidateUsername(Some("ivan"), 2), "yandex-ivan-2")
    assertEquals(YandexId.candidateUsername(Some("Иван"), 0), "yandex-user")
    assertEquals(YandexId.candidateUsername(Some("bad name!"), 0), "yandex-bad-name")
    assert(YandexId.candidateUsername(Some("a" * 100), 0).length <= 30)
    assert(YandexId.candidateUsername(None, 0).startsWith("yandex"))
    assert(YandexId.candidateUsername(Some("x" * 30), 9).length <= 30)
