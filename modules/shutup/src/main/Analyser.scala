package lila.shutup

private case class MatchSpan(start: Int, end: Int)

import scalatags.Text.all.*

import java.util.regex.Pattern

import lila.common.constants.bannedYoutubeIds

object Analyser extends lila.core.shutup.TextAnalyser, lila.core.shutup.TextMasker:

  def apply(raw: String): TextAnalysis = lila.mon.Chronometer
    .sync:
      val lower = raw.take(2000).toLowerCase
      val processable = removeDiacriticalCombination(removeSlash(lower))
      val matches = latinBigRegex.findAllMatchIn(latinify(processable)).toList :::
        ruBigRegex.findAllMatchIn(lower).toList
      TextAnalysis(lower, matches.map(_.toString))
    .mon(lila.mon.shutup.analyzer)
    .logIfSlow(100, lila.log.system)(_ => s"Slow shutup analyser ${raw.take(400)}")
    .result

  def isCritical(raw: String) =
    criticalRegex.find(latinify(raw.toLowerCase))

  def containsLink(raw: String) = raw.contains("http://") || raw.contains("https://")

  def mask(raw: String): String =
    val spans = matchSpans(raw).sortBy(span => (span.start, -span.end))
    val result = java.lang.StringBuilder()
    var last = 0
    spans.foreach: span =>
      if span.start >= last && span.end > span.start && span.end <= raw.length then
        result.append(raw, last, span.start)
        result.append(raw.charAt(span.start))
        result.append("*****")
        last = span.end
    result.append(raw, last, raw.length)
    result.toString

  private def matchSpans(raw: String): List[MatchSpan] =
    matchingLatinSpans(raw) ::: matchingRussianSpans(raw)

  private def matchingLatinSpans(raw: String): List[MatchSpan] =
    val lower = raw.toLowerCase
    val processable = java.lang.StringBuilder()
    val starts = scala.collection.mutable.ArrayBuffer.empty[Int]
    var i = 0
    while i < lower.length do
      val c = lower.charAt(i)
      if c != '/' && !isDiacriticalCombination(c) then
        processable.append(latinify(c.toString))
        starts.append(i)
      i += 1

    latinBigRegex
      .findAllMatchIn(processable.toString)
      .toList
      .collect:
        case m if m.start < starts.length && m.end > m.start && m.end <= starts.length =>
          val lastSource = starts(m.end - 1)
          var end = lastSource + 1
          while end < lower.length && isDiacriticalCombination(lower.charAt(end)) do end += 1
          MatchSpan(starts(m.start), end)

  private def matchingRussianSpans(raw: String): List[MatchSpan] =
    val lower = raw.toLowerCase
    ruBigRegex
      .findAllMatchIn(lower)
      .toList
      .map(m => MatchSpan(m.start, m.end))

  private def isDiacriticalCombination(c: Char): Boolean =
    val n = c.toInt
    n >= 768 && n <= 879

  // incompatible with richText
  def highlightBad(text: String): Frag = try
    import scalalib.StringUtils.escapeHtmlRaw
    val words = apply(text).badWords
    if words.isEmpty then frag(text)
    else
      val regex = { """(?iu)""" + bounds.wrap(words.map(Pattern.quote).mkString("(", "|", ")")) }.r
      def tag(word: String) = s"<bad>$word</bad>"
      raw(regex.replaceAllIn(escapeHtmlRaw(text), m => tag(m.toString)))
  catch
    case e: Exception =>
      lila.log.system.warn(s"Analyser.highlightBad: $text", e)
      scalatags.Text.all.raw(text)

  private def latinify(text: String): String =
    text.map:
      case '@' => 'a'
      case '$' => 's'
      case '0' => 'o'
      case '1' => 'i'
      case '3' => 'e'
      case '4' => 'a'
      case '5' => 's'
      case '7' => 't'
      case '9' => 'g'
      case 'е' => 'e'
      case 'а' => 'a'
      case 'ı' => 'i'
      case 'у' => 'y'
      case 'х' => 'x'
      case 'к' => 'k'
      case 'Н' => 'h'
      case 'о' => 'o'
      case c => c

  // Can be used to create letters, e.g. /V for N
  // or separate letters of a word, e.g. b/a/n/a/n/a/s
  // And we can't use / in regexes because they break the boundary detection (\b)
  // Let's just ignore them
  private def removeSlash(text: String): String = text.replace("/", "")

  private def removeDiacriticalCombination(text: String): String =
    text.filter(c => (c.toInt < 768) || (c.toInt > 879))

  private def latinWordsRegexes =
    Dictionary.en.map { word =>
      word + (if word.endsWith("e") then "s*+" else "[aeiou]?s*+")
    } ++
      Dictionary.es.map { word =>
        word + (if word.endsWith("e") then "" else "e?+") + "s?+"
      } ++
      Dictionary.hi ++
      Dictionary.fr.map { word =>
        word + "[sx]?+"
      } ++
      Dictionary.de.map { word =>
        word + (if word.endsWith("e") then "" else "e?+") + "[nrs]?+"
      } ++
      Dictionary.tr ++
      Dictionary.it ++
      Dictionary.pt ++
      Dictionary.arLatn ++
      bannedYoutubeIds

  private val latinBigRegex = {
    """(?i)\b""" +
      latinWordsRegexes.mkString("(", "|", ")").replace("(", "(?:") +
      """\b"""
  }.r

  // unicode compatible bounds
  // https://shiba1014.medium.com/regex-word-boundaries-with-unicode-207794f6e7ed
  object bounds:
    val pre = """(?<=[\s,.:;"'\?!]|^)"""
    val post = """(?=[\s,.:;"'\?!]|$)"""
    def wrap(regex: String) = pre + regex + post

  private val ruBigRegex = {
    """(?iu)""" + bounds.wrap:
      Dictionary.ru.mkString("(", "|", ")").replace("(", "(?:")
  }.r

  private val criticalRegex = {
    """(?i)\b""" +
      Dictionary.critical.mkString("(", "|", ")").replace("(", "(?:") +
      """s?\b"""
  }.r
