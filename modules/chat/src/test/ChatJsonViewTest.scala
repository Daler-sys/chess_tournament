package lila.chat

import play.api.libs.json.*

class ChatJsonViewTest extends munit.FunSuite:

  private val masker = new lila.core.shutup.TextMasker:
    def mask(text: String): String = text.replace("fuck", "f*****")

  private def lightUser(name: UserName): lila.core.LightUser =
    lila.core.LightUser
      .fallback(name)
      .copy(id = name.id, name = name, title = None, flair = None)

  test("userLineWriter masks user text but not system or bot lines"):
    val normal = UserLine(UserName("alice"), "fuck", troll = false, deleted = false)
    val system = UserLine(UserName.lichess, "fuck", troll = false, deleted = false)
    val bot = UserLine(UserName("bot"), "fuck", troll = false, deleted = false)
    val users = Map(
      normal.userId -> lightUser(normal.username),
      bot.userId -> lightUser(bot.username).copy(title = Some(chess.PlayerTitle.BOT))
    )

    def rendered(l: UserLine, us: lila.core.LightUser.IdMap = users): String =
      (ChatJsonView.userLineWriter(us, masker).writes(l) \ "t").as[String]

    assertEquals(rendered(normal), "f*****")
    assertEquals(rendered(system), "fuck")
    assertEquals(rendered(bot), "fuck")

  test("playerLineWriter masks player text"):
    val line = PlayerLine(chess.Color.White, "fuck")
    val output = ChatJsonView.playerLineWriter(masker).writes(line)
    assertEquals((output \ "t").as[String], "f*****")
