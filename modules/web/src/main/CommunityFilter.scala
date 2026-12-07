package lila.web

import org.apache.pekko.stream.Materializer
import play.api.mvc.*
import scala.concurrent.Future

final class CommunityFilter(community: Boolean)(using val mat: Materializer) extends Filter:

  import CommunityFilter.*

  def apply(next: RequestHeader => Future[Result])(req: RequestHeader): Future[Result] =
    if community || !blocked(req.path) then next(req)
    else Future.successful(Results.NotFound(message))

private object CommunityFilter:

  private val message = "Раздел недоступен."

  private val sections = Set("forum", "team", "coach", "streamer", "broadcast", "video")

  // these routes start with a path segment that looks like a language code
  private val notLang = Set("api", "embed")

  private def blocked(path: String): Boolean =
    val segments = path.split('/').filter(_.nonEmpty).toList
    segments match
      case head :: _ if sections(head) => true
      case lang :: head :: _ if isLang(lang) && sections(head) => true
      case _ => false

  private def isLang(segment: String): Boolean =
    segment.length <= 3 && segment.forall(_.isLetter) && !notLang(segment)
