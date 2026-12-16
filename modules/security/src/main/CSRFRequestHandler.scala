package lila.security

import lila.common.ClientName
import lila.common.HTTPRequest.*
import lila.core.config.NetConfig
import lila.core.net.Origin

/* CSRF protection by using the HTTP origin header.
 * This applies to all incoming HTTP requests, and therefore, all forms of the site.
 * The origin header is set by the browser, and cannot be forged in cross-site requests.
 * Read along the code comments for details.
 */
final class CSRFRequestHandler(net: NetConfig):

  /* Returns true if the request can be accepted
   * Returns false to reject the request with 403 Forbidden
   */
  def check(req: Req): Boolean =
    /* Cross origin XHR is not allowed by browsers,
     * therefore all XHR requests can be accepted
     */
    if isXhr(req) then true
    /* GET, HEAD and OPTIONS never modify the server data,
     * so we accept them
     */
    else if isSafe(req) then true
    /* The origin header is set to a known value used by the mobile app,
     * so we accept it */
    else if appOrigin(req).isDefined then true
    else
      origin(req) match
        case None =>
          /* The origin header is not set.
           * This can only happen with very old browsers,
           * which support was dropped a long time ago, and that are full of other vulnerabilities.
           * These old browsers cannot load Lichess because Lichess only support modern TLS.
           * All the browsers that can run Lichess nowadays set the origin header properly.
           * The absence of the origin header usually indicates a programmatic call (API or scrapping),
           * which shouldn't be using non API POST endpoints.
           */
          monitor("missingOrigin", req)
          false
        case Some(o) if isSubdomain(o) || isSameHost(o, req.host) =>
          /* The origin header is set to the site domain, a subdomain of it,
           * or the host the request was made on (localhost, tunnel, etc.).
           */
          true
        case Some(_) =>
          /* The origin header is set to another value, like a domain or "null".
           * We reject the request.
           * Note that in the case of an HTTP 302 redirect,
           * or when privacy requires it, then the origin header IS SET, and contains "null",
           * causing the unsafe request to be rejected.
           */
          monitor("forbidden", req)
          false

  private def monitor(tpe: String, req: Req) =
    lila.mon.http.csrfError(tpe, actionName(req), ClientName(req).toString).increment()

  private val topDomain = s"://${net.domain}"
  private val subDomain = s".${net.domain}"

  // origin = "https://lichess.org"
  // domain = "lichess.org"
  private def isSubdomain(origin: Origin) =
    origin.value.endsWith(subDomain) || origin.value.endsWith(topDomain)

  // Accept the exact host that served the page (localhost:8080, the tunnel
  // domain, an IP, ...), including an explicit port.
  private def isSameHost(origin: Origin, host: String) =
    try
      val uri = java.net.URI.create(origin.value)
      val originHost = Option(uri.getHost).getOrElse("")
      val originPort = uri.getPort
      val (reqHost, reqPort) =
        val idx = host.lastIndexOf(':')
        if idx > 0 && !host.endsWith("]") then
          (host.take(idx), host.drop(idx + 1).toIntOption.getOrElse(-1))
        else (host, -1)
      originHost.equalsIgnoreCase(reqHost) &&
      (originPort == reqPort || originPort == -1 || reqPort == -1)
    catch case _: Exception => false
