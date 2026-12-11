package lila.security

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.Base64

import play.api.libs.json.JsValue

import lila.core.email.EmailAddress

case class YandexProfile(
    id: String,
    login: Option[String],
    email: Option[EmailAddress]
)

object YandexId:

  def parseProfile(json: JsValue): Option[YandexProfile] =
    val id = stringField(json, "id").orElse(stringField(json, "uid")).filter(_.nonEmpty)
    val login =
      stringField(json, "login").orElse(stringField(json, "display_name")).map(_.trim).filter(_.nonEmpty)
    val email = stringField(json, "default_email").orElse(stringField(json, "email")).flatMap { value =>
      EmailAddress.from(value.trim)
    }
    id.map(YandexProfile(_, login, email))

  def codeChallenge(verifier: String): String =
    base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(UTF_8)))

  def candidateUsername(rawLogin: Option[String], attempt: Int = 0): String =
    val suffix = attempt match
      case 0 => ""
      case n => s"-$n"
    val maxStemLength = 30 - suffix.length
    val cleaned = rawLogin.getOrElse("").trim.replaceAll("[^a-zA-Z0-9_-]+", "-").replaceAll("[-_]+", "-")
    val sanitized = trimSeparators(cleaned).take(maxStemLength - "yandex-".length)
    val base = trimSeparators(sanitized)
    val stem =
      if base.isEmpty then "yandex-user".take(maxStemLength)
      else trimSeparators(s"yandex-$base".take(maxStemLength))
    val candidate = stem + suffix
    if candidate.length >= 2 && candidate.length <= 30 && validNameShape(candidate) then candidate
    else "yandex-user"

  private def stringField(json: JsValue, field: String): Option[String] =
    (json \ field)
      .asOpt[String]
      .orElse((json \ field).asOpt[Long].map(_.toString))
      .map(_.trim)
      .filter(_.nonEmpty)

  private def base64Url(bytes: Array[Byte]): String =
    Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)

  private def trimSeparators(value: String): String =
    value.dropWhile(separator).reverse.dropWhile(separator).reverse

  private def separator(c: Char): Boolean = c == '-' || c == '_'

  private def validNameShape(value: String): Boolean =
    value.matches("(?i)^[a-z][a-z0-9_-]*[a-z0-9]$") &&
      value.matches("(?i)^([a-z0-9][_-]?)+$") &&
      !value.endsWith("-") &&
      !value.endsWith("_")
