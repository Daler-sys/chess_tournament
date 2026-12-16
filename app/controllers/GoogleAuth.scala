package controllers

import java.security.SecureRandom
import java.util.Base64

import play.api.libs.json.*
import play.api.libs.ws.DefaultBodyWritables.*
import play.api.libs.ws.JsonBodyReadables.*
import play.api.libs.ws.StandaloneWSClient
import play.api.mvc.*

import lila.app.{ *, given }
import lila.core.config.CollName
import lila.core.email.EmailAddress
import lila.core.security.ClearPassword
import lila.db.dsl.{ *, given }
import lila.memo.CacheApi.*
import lila.user.TotpSecret.verify
import lila.user.{ TotpToken, User, UserName }

final class GoogleAuth(env: Env, authC: => Auth, ws: StandaloneWSClient, cacheApi: lila.memo.CacheApi)(using
    Executor
) extends LilaController(env):

  private case class PendingOAuth(codeVerifier: String)
  private val providerColl = env.mongo.mainDb(CollName("oauth_google"))
  private val pendingOAuth = cacheApi.notLoadingSync[String, PendingOAuth](256, "google.oauth") {
    _.expireAfterWrite(10.minutes).build()
  }
  private val pendingTwoFactor = cacheApi.notLoadingSync[String, UserId](256, "google.2fa") {
    _.expireAfterWrite(5.minutes).build()
  }
  private val secureRandom = new SecureRandom()

  def start = Open:
    Firewall:
      if !GoogleAuth.enabled then
        fuccess(Ok("""
        <html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'><title>Настройка Google</title>
        <style>body{font-family:system-ui,sans-serif;background:#1a1a18;color:#eee;max-width:760px;margin:40px auto;padding:0 16px;line-height:1.5} a{color:#f0c96b} code{background:#2a2a26;padding:2px 6px;border-radius:6px} .box{background:#242422;border:1px solid #444;border-radius:14px;padding:20px}</style></head>
        <body><div class='box'><h1>Вход через Google пока не настроен</h1>
        <p>Кнопка уже на месте. Чтобы она заработала, нужно создать OAuth-клиент и добавить ключи.</p>
        <ol>
          <li>Открой <a href='https://console.cloud.google.com/apis/credentials' target='_blank'>https://console.cloud.google.com/apis/credentials</a> и создай OAuth client ID (Web application).</li>
          <li>Authorized redirect URI: <code>${env.net.baseUrl.value.stripSuffix("/")}/auth/google/callback</code></li>
          <li>Добавь в <code>.env</code> (папка lila-docker) и перезапусти lila:
            <br><code>GOOGLE_CLIENT_ID=...</code><br><code>GOOGLE_CLIENT_SECRET=...</code></li>
        </ol>
        <p>После этого кнопка заработает автоматически. <a href='/login'>← Назад ко входу</a></p></div></body></html>
      """).as("text/html; charset=utf-8"))
      else
        val state = randomUrlSafe(32)
        val verifier = randomUrlSafe(64)
        pendingOAuth.put(state, PendingOAuth(verifier))
        val params = Map(
          "response_type" -> "code",
          "client_id" -> clientId.getOrElse(""),
          "redirect_uri" -> callbackUrl,
          "scope" -> "openid email profile",
          "state" -> state,
          "code_challenge" -> GoogleAuth.codeChallenge(verifier),
          "code_challenge_method" -> "S256",
          "prompt" -> "select_account"
        )
        fuccess(Redirect(AuthorizeUrl + "?" + lila.common.url.queryString(params)))

  def callback = Open:
    Firewall:
      if get("error").isDefined then fuccess(Unauthorized("Google login was cancelled or failed"))
      else
        (get("code").map(_.trim).filter(_.nonEmpty), get("state").map(_.trim).filter(_.nonEmpty)) match
          case (Some(code), Some(state)) =>
            val pending = pendingOAuth.getIfPresent(state)
            pendingOAuth.invalidate(state)
            pending match
              case None => fuccess(Unauthorized("Invalid or expired Google login; try again"))
              case Some(p) =>
                exchangeCode(code, p.codeVerifier).flatMap:
                  case None => fuccess(Unauthorized("Could not verify Google login; try again"))
                  case Some(accessToken) =>
                    fetchProfile(accessToken).flatMap:
                      case None => fuccess(Unauthorized("Could not read Google profile; try again"))
                      case Some(profile) => completeWithProfile(profile)
          case _ => fuccess(Unauthorized("Invalid or expired Google login; try again"))

  def twoFactor = OpenBody:
    Firewall:
      val pendingId = formValue("id").getOrElse("")
      val token = formValue("token").map(_.trim).getOrElse("")
      val userId = pendingTwoFactor.getIfPresent(pendingId)
      pendingTwoFactor.invalidate(pendingId)
      userId match
        case None => fuccess(Unauthorized("Invalid or expired two-factor check; try logging in again"))
        case Some(id) =>
          env.user.repo
            .byId(id)
            .flatMap:
              case None => fuccess(Unauthorized("This account is closed."))
              case Some(user) if user.enabled.no => fuccess(Unauthorized("This account is closed."))
              case Some(user) =>
                user.totpSecret match
                  case None => completeLogin(user)
                  case Some(secret) if secret.verify(TotpToken(token)) => completeLogin(user)
                  case Some(_) => fuccess(Unauthorized("Invalid two-factor code; try logging in again"))

  private def completeWithProfile(profile: GoogleProfile)(using Context): Fu[Result] =
    providerUser(profile.id).flatMap:
      case Some(user) => login(user)
      case None =>
        profile.email match
          case Some(email) =>
            env.user.repo
              .byEmail(email.normalize)
              .flatMap:
                case Some(user) => linkProvider(profile.id, user.id) >> login(user)
                case None => createProviderUser(profile, email).flatMap(login)
          case None =>
            fuccess(Unauthorized("Google account must share an email address to create your account"))

  private def providerUser(googleId: String): Fu[Option[User]] =
    providerColl
      .one[Bdoc](bdoc("_id" -> s"google:$googleId"))
      .flatMap:
        case None => fuccess(None)
        case Some(doc) => doc.getAsOpt[UserId]("userId").fold(fuccess(None))(env.user.repo.byId(_))

  private def createProviderUser(profile: GoogleProfile, email: EmailAddress, attempt: Int = 0): Fu[User] =
    val username = UserName(
      GoogleAuth.candidateUsername(profile.name.orElse(profile.email.map(_.value)), attempt)
    )
    env.user.repo
      .existsPri(username)
      .flatMap:
        if _ then
          if attempt < 50 then createProviderUser(profile, email, attempt + 1)
          else fufail(s"Could not allocate username for Google id ${profile.id}")
        else
          val password = ClearPassword(randomUrlSafe(32))
          val passwordHash = env.security.authenticator.passEnc(password)
          env.user.repo
            .create(username, passwordHash, email, blind = false, mustConfirmEmail = false)
            .flatMap:
              case Some(user) => linkProvider(profile.id, user.id).inject(user)
              case None if attempt < 50 => createProviderUser(profile, email, attempt + 1)
              case None => fufail(s"Could not create user for Google id ${profile.id}")

  private def linkProvider(googleId: String, userId: UserId): Funit =
    providerColl.insert
      .one(bdoc("_id" -> s"google:$googleId", "userId" -> userId, "createdAt" -> nowInstant))
      .void

  private def login(user: User)(using Context): Fu[Result] =
    if user.enabled.no then fuccess(Unauthorized("This account is closed."))
    else if user.totpSecret.isDefined then
      val id = randomUrlSafe(32)
      pendingTwoFactor.put(id, user.id)
      fuccess(renderTwoFactor(id))
    else completeLogin(user)

  private def completeLogin(user: User)(using Context): Fu[Result] =
    authC.authenticateUser(
      user,
      pwned = lila.security.IsPwned.No,
      remember = true,
      result = Some(Redirect(routes.Lobby.home.url))
    )

  private def renderTwoFactor(pendingId: String): Result =
    val pending = scala.xml.Utility.escape(pendingId)
    val page =
      s"""<!doctype html>
      <html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>Два фактора</title></head>
      <body><main>
        <h1>Два фактора</h1>
        <p>Введите код из приложения двухфакторной аутентификации.</p>
        <form method="post" action="${routes.GoogleAuth.twoFactor.url}">
          <input type="hidden" name="id" value="$pending">
          <label for="token">Код</label>
          <input id="token" name="token" type="text" inputmode="numeric" pattern="[0-9]{6}" autocomplete="one-time-code" required>
          <button type="submit" class="button">Войти</button>
        </form>
      </main></body></html>"""
    Ok(page).as("text/html; charset=utf-8")

  private def exchangeCode(code: String, verifier: String): Fu[Option[String]] =
    (clientId, clientSecret) match
      case (Some(id), Some(secret)) =>
        val body = Map(
          "grant_type" -> "authorization_code",
          "client_id" -> id,
          "client_secret" -> secret,
          "code" -> code,
          "redirect_uri" -> callbackUrl,
          "code_verifier" -> verifier
        )
        ws.url(TokenUrl).post(body).map { response =>
          if response.status != 200 then
            lila.log.system.warn(s"Google token exchange failed with HTTP ${response.status}")
            None
          else (response.body[JsValue] \ "access_token").asOpt[String].map(_.trim).filter(_.nonEmpty)
        }
      case _ => fuccess(None)

  private def fetchProfile(accessToken: String): Fu[Option[GoogleProfile]] =
    ws.url(UserInfoUrl).withHttpHeaders("Authorization" -> s"Bearer $accessToken").get().map { response =>
      if response.status != 200 then
        lila.log.system.warn(s"Google profile request failed with HTTP ${response.status}")
        None
      else GoogleAuth.parseProfile(response.body[JsValue])
    }

  private def callbackUrl: String = env.net.baseUrl.value.stripSuffix("/") + routes.GoogleAuth.callback.url

  private def formValue(name: String)(using ctx: BodyContext[?]): Option[String] =
    val fields = ctx.body.body match
      case any: AnyContent => any.asFormUrlEncoded.getOrElse(Map.empty)
      case _ => Map.empty
    fields.get(name).flatMap(_.headOption).map(_.trim).filter(_.nonEmpty)

  private def randomUrlSafe(bytes: Int): String =
    val data = new Array[Byte](bytes)
    secureRandom.nextBytes(data)
    Base64.getUrlEncoder.withoutPadding.encodeToString(data)

  private def clientId: Option[String] = sys.env.get("GOOGLE_CLIENT_ID").map(_.trim).filter(_.nonEmpty)
  private def clientSecret: Option[String] =
    sys.env.get("GOOGLE_CLIENT_SECRET").map(_.trim).filter(_.nonEmpty)

  private val AuthorizeUrl = "https://accounts.google.com/o/oauth2/v2/auth"
  private val TokenUrl = "https://oauth2.googleapis.com/token"
  private val UserInfoUrl = "https://openidconnect.googleapis.com/v1/userinfo"

object GoogleAuth:
  import java.security.MessageDigest
  import java.nio.charset.StandardCharsets

  def enabled: Boolean =
    sys.env.get("GOOGLE_CLIENT_ID").exists(_.trim.nonEmpty) &&
      sys.env.get("GOOGLE_CLIENT_SECRET").exists(_.trim.nonEmpty)

  def codeChallenge(verifier: String): String =
    val digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))
    Base64.getUrlEncoder.withoutPadding.encodeToString(digest)

  def candidateUsername(seed: Option[String], attempt: Int): String =
    val base = seed
      .getOrElse("google-user")
      .toLowerCase
      .replaceAll("[^a-z0-9_-]+", "-")
      .replaceAll("(^[-_]+|[-_]+$)", "")
    val stem = if base.isEmpty then "google-user" else base.take(20)
    if attempt == 0 then stem else s"$stem-$attempt".take(28)

  def parseProfile(js: JsValue): Option[GoogleProfile] =
    val id = (js \ "sub").asOpt[String].orElse((js \ "id").asOpt[String]).map(_.trim).filter(_.nonEmpty)
    val verified = (js \ "email_verified").asOpt[Boolean].getOrElse(false)
    val email =
      if verified then
        (js \ "email")
          .asOpt[String]
          .map(_.trim)
          .filter(_.nonEmpty)
          .flatMap(e => lila.common.EmailAddress.from(e))
      else None
    val name =
      (js \ "name").asOpt[String].orElse((js \ "given_name").asOpt[String]).map(_.trim).filter(_.nonEmpty)
    id.filter(_ => email.isDefined).map(GoogleProfile(_, email, name))

case class GoogleProfile(id: String, email: Option[EmailAddress], name: Option[String])
