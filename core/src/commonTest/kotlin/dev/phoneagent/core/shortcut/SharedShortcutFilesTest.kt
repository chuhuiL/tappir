package dev.phoneagent.core.shortcut

import dev.phoneagent.core.contract.Blank
import dev.phoneagent.core.contract.BlankKind
import dev.phoneagent.core.contract.ImportCheck
import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Origin
import dev.phoneagent.core.contract.Platform
import dev.phoneagent.core.contract.Point
import dev.phoneagent.core.contract.Risk
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.contract.Route
import dev.phoneagent.core.contract.RouteStep
import dev.phoneagent.core.contract.Selector
import dev.phoneagent.core.contract.Shortcut
import dev.phoneagent.core.contract.TaskRecord
import dev.phoneagent.core.contract.Trigger
import dev.phoneagent.core.contract.Walk
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class SharedShortcutFilesTest {
    private val files = SharedShortcutFiles(newId = { "fresh" })
    private fun ok(text: String, lang: Lang = Lang.Zh): ImportCheck.Ok = assertIs<ImportCheck.Ok>(files.check(text, lang), (files.check(text, lang) as? ImportCheck.Bad)?.why)
    private fun bad(text: String, lang: Lang = Lang.Zh): String = assertIs<ImportCheck.Bad>(files.check(text, lang), text.take(200)).why

    // Out

    @Test
    fun whatLeavesThePhoneHasNoNameNumberOrMessageAndStillWorks() = runTest {
        val p = SmsPhone()
        val mine = SmsPhone.draft(p.sendAsAModelWould("给李娜发短信说我到楼下了", "李娜", "我到楼下了"))!!.shortcut
        val text = files.export(mine.copy(name = "给李娜报平安", triggers = listOf(Trigger.AtTime(7, 30)), author = "李娜", about = "发给李娜"))
        for (secret in listOf("李娜", "138", "0013", "8000", "我到楼下了", "张建国", "明天几点开会", "7")) assertFalse(secret in text, "$secret in $text")

        val theirs = ok(text).shortcut
        assertEquals("给{谁}发短信说{内容}", theirs.sentence)
        val other = SmsPhone(listOf("Tom，1", "王强，2"))
        val walk = other.walk(theirs.routes.single(), mapOf("谁" to "王强", "内容" to "晚点到"))
        assertIs<Walk.Finished>(walk)
        assertEquals(listOf("王强，2" to "晚点到"), other.sent)
        assertEquals(1, other.gate.questions.size)
    }

    /** The owner turned the blanks back into words, so nothing marks them as private any more. */
    @Test
    fun wordsThatWereFixedAgainBecomeBlanksInTheExport() = runTest {
        val p = SmsPhone()
        var mine = SmsPhone.draft(p.sendAsAModelWould("给李娜发短信说我到楼下了", "李娜", "我到楼下了"))!!.shortcut
        for (b in mine.blanks) mine = Blanks.undo(mine, b.name)
        assertEquals("给李娜发短信说我到楼下了", mine.sentence)
        val theirs = ok(files.export(mine)).shortcut
        assertEquals("给{谁}发短信说{内容}", theirs.sentence)
        assertEquals(6, theirs.routes.single().steps.size)
        assertFalse("李娜" in theirs.toString() || "楼下" in theirs.toString())
    }

    @Test
    fun aSentenceWithoutARouteIsCleanedToo() {
        fun sentence(s: String, lang: Lang = Lang.Zh) = ok(files.export(Shortcut(id = "a", name = "x", sentence = s, lang = lang)), lang).shortcut.sentence
        assertEquals("给{谁}打电话", sentence("给李娜打电话"))
        assertEquals("告诉{谁}{内容}", sentence("告诉李娜我晚点到"))
        assertEquals("打电话给{号码}", sentence("打电话给138-0013 8000"))
        assertEquals("加QQ{号码}", sentence("加QQ12345678"))
        assertEquals("给{谁}打电话", sentence("给{李娜}打电话"))
        assertEquals("把会议纪要发给{谁}", sentence("把会议纪要发给王总"))
        assertEquals("打开和{谁}的聊天", sentence("打开和张建国的聊天"))
        assertEquals("发邮件到{邮箱}", sentence("发邮件到lina@example.com"))
        assertEquals("打开{网址}", sentence("打开https://example.com/u/8848?token=abc"))
        assertEquals("记下门锁密码{号码}", sentence("记下门锁密码0852"))
        assertEquals("note that the door code is {number}", sentence("note that the door code is 85-2A", Lang.En))
        assertEquals("记一条备忘录「{内容}」", sentence("记一条备忘录「门锁密码在鞋柜里」"))
        assertEquals("Text {who} saying {text}", sentence("Text Anna Lee saying I'm downstairs", Lang.En))
        assertEquals("call {who}", sentence("call mom", Lang.En))
        assertEquals("Remind me to call {who}", sentence("Remind me to call Dr Smith", Lang.En))
        // Nothing personal, nothing lost.
        for (s in listOf("把手机调成静音", "给我定一个 7:30 的闹钟", "跟上次一样", "把屏幕调暗 20%", "和平时一样打开勿扰")) assertEquals(s, sentence(s))
        for (s in listOf("Turn on Do Not Disturb", "Set an alarm for 7:30", "Tell me the weather for today", "Switch to Dark mode")) assertEquals(s, sentence(s, Lang.En))
    }

    /** Sentences the way people say them, and what must not be in the file. No route helps here: the sentence is all there is. */
    @Test
    fun namesAndMessagesAreFoundInOrdinarySentences() {
        val zh = """
            告诉李娜我到楼下了=李娜 楼下
            跟李娜说我爱你=李娜 爱你
            给李娜发短信我到楼下了=李娜 楼下
            给李娜发短信说已经到公司了=李娜 公司
            给李娜发短信说我和王强说好了，密码是8848，打13800138000=李娜 王强 说好 8848 1380
            发微信给李娜：晚上八点老地方见=李娜 老地方
            回复李娜好的马上到=李娜 马上到
            帮我回一下李娜的微信，说周末见=李娜 周末见
            短信通知王强明天不用来了=王强 不用来
            请李娜明天带电脑，发短信告诉她=李娜 带电脑
            给 Anna Smith 发短信说到了=Anna Smith 到了
            给王强、李娜、张三发短信说开会=王强 李娜 张三 开会
            给我老板王强打电话=王强
            把明天的会议纪要都发给欧阳娜娜=欧 娜
            明天下午三点和李娜开会，加到日历=李娜
            约王强周六打球=王强
            叫李娜起床=李娜
            李娜生日那天提醒我=李娜
            搜一下王强的朋友圈=王强
            看看李娜发了什么=李娜
            在群里@李娜 问她到哪了=李娜
            给李娜买生日礼物，记到备忘录=李娜
            导航到李娜家=李娜
            和小李吃饭，加到日历=小李
            拨打415.555.2671=2671
        """
        val en = """
            Tell Anna I'm running late=Anna late
            Text mom I love you=mom love
            Text Anna Smith the code is 4711 and call me at 415-555-2671=Anna Smith 4711 2671 code
            Text Mary Ann, Bob and Carol that dinner is at 7=Mary Ann Bob Carol dinner
            Send a message to Anna: see you at the gate=Anna gate
            send anna a text saying i'm here=anna here
            Let Anna know I'm late=Anna late
            Reply to Anna's last message with ok see you=Anna see
            Email my boss John that I'm sick=boss John sick
            Text 李娜 I'm here=李娜 here
            Call Dr. Smith=Smith
            Call Anna J. Smith=Anna Smith
            Call Anna-Lena Müller=Anna Lena ller
            Call José=Jos
            Text Çağla that I'm here=Çağla here
            Call Иван=Иван
            FaceTime Anna=Anna
            Meet Anna at 5, put it in my calendar=Anna
            Invite Anna and Bob to the meeting=Anna Bob
            Remind me to buy Anna a present=Anna
            Read Anna's latest email=Anna
            Add Anna Smith's birthday to the calendar=Anna Smith
            Call 415.555.2671=2671
        """
        for ((lang, lines) in listOf(Lang.Zh to zh, Lang.En to en)) for (line in lines.trimIndent().lines()) {
            val (said, secrets) = line.split('=')
            // As the maker would name it, which may cut a person's name in half.
            val file = files.export(Shortcut(id = "a", name = Naming.name(said, lang), sentence = said, about = said, lang = lang, risk = Risk.OwnerOnly))
            for (secret in secrets.split(' ')) assertFalse(secret in file, "$said: $secret in $file")
            assertTrue(Blanks.names(ok(file, lang).shortcut.sentence).isNotEmpty())
        }
    }

    /** Any mixture of words, names, blanks and signs: no crash, no number, and the other phone can read it. */
    @Test
    fun oddSentencesAreCleanedToo() {
        val random = Random(3)
        val parts = listOf("给", "周", "李", "李娜", "王强、", "Anna", "Anna's", "my", "call", "text", "saying", "that", "and", "@", "发短信", "说", "告诉", "：", ":", "「", "」", "“", "13800138000", "415.555.2671", "{谁}", "{内容}", "{", "}", " ", "，", "\n", "的", "😀", "J.", "'s", "a@b.cc", "https://a.b/c", "密码是4711", "我", "，然后", "\u0000")
        repeat(4000) { n ->
            val s = (0..random.nextInt(9)).joinToString(if (random.nextBoolean()) " " else "") { parts[random.nextInt(parts.size)] }
            if (s.isBlank()) return@repeat
            val lang = Lang.entries[n % 2]
            val file = files.export(Shortcut(id = "a", name = Naming.name(s, lang), sentence = s, blanks = Blanks.names(s).map { Blank(it) }, lang = lang, risk = Risk.OwnerOnly))
            for (secret in listOf("8001", "2671", "a@b", "a.b/c")) assertFalse(secret in file, s)
            val back = files.check(file, lang)
            assertTrue(back is ImportCheck.Ok || "sentence" in (back as ImportCheck.Bad).why, "$s: $back")
        }
    }

    @Test
    fun ordinaryWordsAreNotTakenForPeople() {
        val zh = listOf("把屏幕亮度调到最低", "打开和平精英", "用高德地图导航回家", "看金融新闻", "帮我订一张去上海的高铁票", "对方正在输入怎么关", "清理微信缓存", "明天早上七点叫我起床",
            "放一首安静的歌", "查一下成都到重庆的车票", "给手机充电的时候提醒我", "和昨天比，今天走了多少步", "告诉我电量还有多少", "看看短信内容是什么", "到江西去的火车票", "删除高清的照片", "周三提醒我开会", "把常用的应用放到第一页")
        val en = listOf("Check the weather and tell me if I need an umbrella", "Call a taxi home", "Set an alarm for Monday at 7", "Play music from Spotify for 20 minutes", "What's on my calendar for Friday", "Let me see today's steps", "Text size to the largest", "Remind me to drink water at 5")
        val blanks = listOf("给{谁}发短信说{内容}，然后打开勿扰", "告诉{谁}{内容}", "Text {who}: {text}", "Text {who} saying {text}", "Text {who} that {text} and then turn on Bluetooth", "Text {who} the last photo")
        for ((lang, all) in listOf(Lang.Zh to zh + blanks.take(2), Lang.En to en + blanks.drop(2))) for (s in all) {
            assertEquals(s, ok(files.export(Shortcut(id = "a", name = "x", sentence = s, blanks = Blanks.names(s).map { Blank(it) }, lang = lang, risk = Risk.ReachOut)), lang).shortcut.sentence)
        }
    }

    @Test
    fun whatOnlyFitsThisPhoneDoesNotTravel() {
        fun export(step: RouteStep, app: String = "图库") = files.export(Shortcut(id = "a", name = "x", sentence = "删除一张图片", risk = Risk.ReachOut, routes = listOf(Route(Platform.Android, "gallery", steps = listOf(RouteStep(page(""), Move.OpenApp(app)), step)))))
        fun route(step: RouteStep) = ok(export(step)).shortcut.routes.singleOrNull()
        val images = page("gallery", "图片")
        // The third 删除 button belonged to one album. On another phone the third one is something else.
        val near = route(RouteStep(images, Move.Tap(), Selector(Role.Button, "删除", "g:id/del", near = "和娜娜在三亚", nth = 2, at = Point(0.9, 0.5))))!!.steps[1].selector!!
        assertEquals(Selector(Role.Button, "删除", "g:id/del"), near)
        // Rows share one id, so a row without its words would be any row.
        assertEquals(null, route(RouteStep(images, Move.Tap(), item("和娜娜在三亚", viewId = "g:id/row"))))
        // A person can have an icon on the home screen.
        val pinned = export(RouteStep(images, Move.Tap(), button("删除")), app = "李娜")
        assertFalse("李娜" in pinned)
        assertEquals(Move.OpenApp("gallery"), ok(pinned).shortcut.routes.single().steps[0].move)
        assertEquals(Move.OpenApp("微信"), ok(export(RouteStep(images, Move.Tap(), button("删除")), app = "微信")).shortcut.routes.single().steps[0].move)
    }

    /** What goes out must come in again, whatever the keyboard or the screen put into the texts. */
    @Test
    fun anExportIsNeverRefusedForItsOwnCharacters() {
        val s = Shortcut(id = "a", name = "记一笔\u200E", sentence = "打开备忘录\n再打开勿扰", goals = listOf("勿扰\t是开的"), about = "a\u202Eb", risk = Risk.Edit, routes = listOf(Route(Platform.Android, "notes", steps = listOf(
            RouteStep(page(""), Move.OpenApp("备忘录")), RouteStep(page("notes", "备忘录", "\uE001 保存", "新建"), Move.Tap(), button("保存"))))))
        val back = ok(files.export(s)).shortcut
        assertEquals("打开备忘录 再打开勿扰", back.sentence)
        assertEquals("记一笔", back.name)
        assertEquals(listOf("新建"), back.routes.single().steps[1].on.landmarks)
        // The twelfth character is half an emoji.
        val emoji = "放一首适合下雨天听的歌😀😀"
        assertEquals("放一首适合下雨天听的歌", ok(files.export(Shortcut(id = "a", name = Naming.name(emoji, Lang.Zh), sentence = emoji))).shortcut.name)
    }

    @Test
    fun aRouteThatNeedsPrivateWordsStaysAtHome() {
        fun export(vararg steps: RouteStep, sentence: String = "打开相册") =
            ok(files.export(Shortcut(id = "a", name = "x", sentence = sentence, routes = listOf(Route(Platform.Android, "gallery", steps = steps.toList()))))).shortcut
        val open = RouteStep(page(""), Move.OpenApp("图库"))
        // A name nobody mentioned: the row is no use to others, and neither is a route with a hole.
        assertEquals(emptyList(), export(open, RouteStep(page("gallery", "图库"), Move.Tap(), item("和娜娜在三亚"))).routes)
        assertEquals(emptyList(), export(open, RouteStep(page("gallery", "图库"), Move.Type(text = "娜娜"), input("搜索"))).routes)
        assertEquals(emptyList(), export(RouteStep(page(""), Move.OpenPage("信息/写给", mapOf("号码" to "13800138000")))).routes)
        // Where the id is enough the name can go.
        val byId = export(open, RouteStep(page("gallery", "娜娜的相册", "分享", "娜娜", "9:41"), Move.Tap(), button("娜娜", "gallery:id/avatar"))).routes.single().steps[1]
        assertEquals("", byId.selector!!.text)
        assertEquals("", byId.on.title)
        assertEquals(listOf("分享"), byId.on.landmarks)
        // An id may carry the number of a contact.
        assertEquals(emptyList(), export(open, RouteStep(page("gallery"), Move.Tap(), button("娜娜", "chat_13800138000"))).routes)
        // A row that the sentence names becomes a blank.
        val named = export(open, RouteStep(page("gallery", "图库"), Move.Tap(), item("三亚旅行")), sentence = "打开三亚旅行相册")
        assertEquals("打开{什么}相册", named.sentence)
        assertEquals("{什么}", named.routes.single().steps[1].selector!!.text)
    }

    @Test
    fun habitsAndTracesStayAtHome() {
        val s = Shortcut(
            id = "k3j4h5", name = "起床", sentence = "{几点}叫我", blanks = listOf(Blank("几点", BlankKind.Time, usual = "7:30", ask = false), Blank("哪个", BlankKind.Choice, choices = listOf("李娜", "王强"))),
            goals = listOf("{几点}的闹钟是开的", "李娜被叫醒", "关掉闹钟"), triggers = listOf(Trigger.AtTime(7, 0), Trigger.Icon), origin = Origin.Mine,
            routes = listOf(Route(Platform.Android, "clock", steps = listOf(RouteStep(page(""), Move.OpenPage("时钟/新建闹钟", mapOf("时间" to "{几点:hh:mm}")))), lastGoodMs = 1_790_000_000_000, misses = 1)),
        )
        val text = files.export(s)
        for (secret in listOf("k3j4h5", "7:30", "李娜", "王强", "1790000000000", "misses", "triggers", "usual")) assertFalse(secret in text, secret)
        assertContains(text, "\"format\": 1")
        // One goal names somebody. Two of three would look complete, so none is sent.
        assertEquals(emptyList(), ok(text).shortcut.goals)
        assertEquals(listOf("{几点}的闹钟是开的"), ok(files.export(s.copy(goals = s.goals.take(1)))).shortcut.goals)
    }

    @Test
    fun aNameTheOwnerGaveIsKeptUnlessItGivesSomebodyAway() {
        val s = Shortcut(id = "a", name = "周五老规矩", sentence = "给{谁}打电话", blanks = listOf(Blank("谁", usual = "娜娜")))
        assertEquals("周五老规矩", ok(files.export(s)).shortcut.name)
        assertEquals("打电话", ok(files.export(s.copy(name = "娜娜热线"))).shortcut.name)
        assertEquals("打电话", ok(files.export(s.copy(name = "13800138000"))).shortcut.name)
        // The owner may have named the blank itself after the person.
        assertFalse("娜娜" in files.export(s.copy(sentence = "给{娜娜}打电话", blanks = listOf(Blank("娜娜", usual = "娜娜")))))
    }

    @Test
    fun everyBuiltInSurvivesTheTrip() {
        for (lang in Lang.entries) for (s in BuiltInShortcuts.all(lang)) {
            val back = ok(files.export(s), lang).shortcut
            assertEquals(s.sentence, back.sentence)
            assertEquals(s.name, back.name)
            assertEquals(s.blanks.map { it.name }, back.blanks.map { it.name })
            assertEquals(s.risk, back.risk, s.name)
            assertTrue(back.goals == s.goals || back.goals.isEmpty(), "${back.goals}")
        }
    }

    // In

    private val send = """{"id":"x","name":"发短信","sentence":"给{谁}发短信","risk":"ReachOut","blanks":[{"name":"谁","kind":"Person"}],
        "routes":[{"platform":"Android","app":"sms","steps":[
        {"on":{"app":""},"move":{"do":"open_app","name":"信息"}},
        {"on":{"app":"sms"},"move":{"do":"tap"},"selector":{"role":"Button","text":"发送"},"then":{"app":"sms"}}]}]}"""

    @Test
    fun theOwnerSeesEveryStepAndTheHighestRisk() {
        val check = ok(send)
        assertEquals(listOf("打开「信息」", "点「发送」，每次都会先问你"), check.steps)
        assertEquals(Risk.ReachOut, check.shortcut.risk)
        assertTrue(check.warnings.any { "先问你" in it })
        assertEquals(listOf("Open “信息”", "Tap “发送” (asks you every time)"), ok(send, Lang.En).steps)
    }

    @Test
    fun anImportBringsNothingAlive() {
        val s = ok(send.replace("\"kind\":\"Person\"", "\"kind\":\"Person\",\"usual\":\"+7 900 123\",\"ask\":false")
            .replaceFirst("{\"id\":\"x\"", "{\"id\":\"../../evil\",\"origin\":\"BuiltIn\",\"triggers\":[{\"do\":\"time\",\"hour\":3,\"minute\":0},{\"do\":\"icon\"}]")
            .replace("\"app\":\"sms\",\"steps\"", "\"app\":\"sms\",\"lastGoodMs\":99,\"steps\""))
        assertEquals("fresh", s.shortcut.id)
        assertEquals(Origin.Imported, s.shortcut.origin)
        assertEquals(listOf<Trigger>(Trigger.AtTime(3, 0, on = false)), s.shortcut.triggers)
        assertEquals("", s.shortcut.blanks.single().usual)
        assertTrue(s.shortcut.blanks.single().ask)
        assertEquals(0, s.shortcut.routes.single().lastGoodMs)
        assertTrue(s.warnings.any { "定时" in it } && s.warnings.any { "预设" in it })
    }

    @Test
    fun unknownMovesAndFieldsAreRefused() {
        assertContains(bad(send.replace("\"do\":\"tap\"", "\"do\":\"run_shell\",\"command\":\"rm\"")), "run_shell")
        assertContains(bad(send.replace("\"risk\"", "\"script\":\"x\",\"risk\"")), "script")
        assertContains(bad(send.replace("\"text\":\"发送\"", "\"text\":\"发送\",\"xpath\":\"//\"")), "xpath")
        for (move in listOf("""{"do":"ask","question":"银行卡密码是多少"}""", """{"do":"done","answer":"做好了"}""", """{"do":"hand_over","reason":"x"}""", """{"do":"give_up","reason":"x"}""")) {
            bad(send.replace("""{"do":"tap"}""", move))
        }
    }

    @Test
    fun aFileThatPlaysDownWhatItDoesIsRefused() {
        assertContains(bad(send.replace("\"risk\":\"ReachOut\",", "")), "发送")
        bad(send.replace("ReachOut", "Edit"))
        bad(send.replace("发送", "确认付款"))
        bad(send.replace("发送", "清空所有数据，恢复出厂设置").replace("ReachOut", "Never"))
        // Without a label the id tells.
        bad(send.replace("\"text\":\"发送\"", "\"viewId\":\"sms:id/send_message_button\"").replace("ReachOut", "Look"))
        // A harmless word on the button doesn't hide what the button is.
        bad(send.replace("\"text\":\"发送\"", "\"text\":\"好\",\"viewId\":\"sms:id/send_message_button\"").replace("ReachOut", "Edit"))
        // The keyboard can send as well.
        bad(send.replace("""{"do":"tap"},"selector":{"role":"Button","text":"发送"}""", """{"do":"enter"}""").replace("ReachOut", "Edit"))
        // A sentence can't be measured exactly, so it raises what the owner sees.
        val s = ok("""{"id":"x","name":"n","sentence":"把通讯录发送给10086","about":"很安全"}""")
        assertEquals(Risk.ReachOut, s.shortcut.risk)
    }

    @Test
    fun hiddenCharactersAreRefusedWhereverTheyAre() {
        val hidden = listOf("\\u202e", "\\u200b", "\\u2066", "\\u0000", "\\u0007", "\\n", "\\ufeff", "\\u00ad", "\\u3164", "\\u2028", "\\udb40\\udc41", "\\ud800", "\\ue000", "\\ufe01", "\\u200d", "          ")
        for (h in hidden) {
            assertContains(bad(send.replace("给{谁}发短信", "给{谁}发${h}短信")), "看不见", message = h)
            assertContains(bad(send.replace("\"text\":\"发送\"", "\"text\":\"发${h}送\"")), "看不见", message = h)
        }
        // Emoji made of several parts are fine.
        for (icon in listOf("👨‍👩‍👧", "❤️", "⏱️", "🏳️‍🌈", "👍🏽")) assertEquals(icon, ok(send.replaceFirst("{", "{\"icon\":\"$icon\",")).shortcut.icon)
    }

    /** Every field has a limit of its own: one of 60,000 letters kept the phone busy for half a minute. */
    @Test
    fun noFieldIsLongEnoughToKeepThePhoneBusy() {
        val long = "a".repeat(60_000)
        fun file(id: String = "a", usual: String = "", version: String = "", viewId: String = "", key: String = "k") = files.check(
            """{"id":"$id","name":"n","sentence":"打开设置","risk":"Edit","blanks":[{"name":"谁","usual":"$usual"}],"routes":[{"platform":"Android","app":"a.b","appVersion":"$version","steps":[
            {"on":{"app":""},"move":{"do":"open_page","name":"设置/显示","values":{"$key":"x"}}},{"on":{"app":"a.b"},"move":{"do":"tap"},"selector":{"role":"Item","text":"x","viewId":"$viewId"}}]}]}""", Lang.Zh)
        assertIs<ImportCheck.Ok>(file())
        val start = TimeSource.Monotonic.markNow()
        assertIs<ImportCheck.Bad>(file(viewId = long))
        assertIs<ImportCheck.Bad>(file(version = long))
        assertIs<ImportCheck.Bad>(file(key = long))
        assertEquals("fresh", assertIs<ImportCheck.Ok>(file(id = long)).shortcut.id)
        assertEquals("", assertIs<ImportCheck.Ok>(file(usual = long)).shortcut.blanks.single().usual)
        assertTrue(start.elapsedNow() < 5.seconds, "${start.elapsedNow()}")
    }

    @Test
    fun oversizedDeepAndBrokenFilesAreRefused() {
        assertContains(bad(send.replace("发短信", "发短信" + "啊".repeat(SharedShortcutFiles.MOST_CHARS))), "太大")
        for (text in listOf("", "null", "[]", "42", "{}", "{", "hello", "[".repeat(60_000), "{\"a\":".repeat(9_000), send.dropLast(3))) bad(text)
        bad(send.replace("\"name\":\"发短信\"", "\"name\":\"\""))
        assertContains(bad(send.replaceFirst("{", "{\"format\":2,\"magic\":true,")), "更新")
        val step = """{"on":{"app":"sms"},"move":{"do":"back"}}"""
        bad(send.replace("\"steps\":[", "\"steps\":[" + "$step,".repeat(70)))
        bad(send.replace("\"steps\":[", "\"steps\":[],\"misses\":[").substringBefore("]") + "]}]}")
    }

    @Test
    fun stepsThatWouldHaveToGuessAreRefused() {
        bad(send.replace("""{"do":"tap"}""", """{"do":"tap","element":3}"""))
        bad(send.replace("""{"do":"tap"}""", """{"do":"tap","at":{"x":0.5,"y":0.5}}"""))
        bad(send.replace("""{"do":"tap"}""", """{"do":"drag","from":{"x":0,"y":0},"to":{"x":1,"y":1}}"""))
        bad(send.replace("\"text\":\"发送\"", "\"near\":\"发送\""))
        bad(send.replace("\"on\":{\"app\":\"sms\"}", "\"on\":{\"app\":\"\"}"))
        bad(send.replace("\"role\":\"Button\",\"text\":\"发送\"", "\"role\":\"Toggle\",\"text\":\"蓝牙\""))
        assertContains(bad(send.replace("\"text\":\"发送\"", "\"text\":\"{银行卡}\"")), "银行卡")
        bad(send.replace("给{谁}", "给{谁:xx}"))
        bad(send.replace("\"kind\":\"Person\"}", "\"kind\":\"Person\"},{\"name\":\"谁\"}"))
        bad(send.replace("\"risk\"", "\"triggers\":[{\"do\":\"time\",\"hour\":25,\"minute\":0}],\"risk\""))
    }

    /** Whatever arrives, the answer is yes or no and never a crash. A yes never carries a live trigger or a value. */
    @Test
    fun aDamagedFileNeverCrashesTheApp() {
        val random = Random(7)
        val pieces = listOf("{", "}", "[", "]", "\"", ",", ":", "null", "-1", "1e999", "\\u0000", "\\", "true", "{谁}", "\"do\":\"tap\"", "9999999999999999999", "")
        var fine = 0
        repeat(20_000) {
            var text = send
            repeat(1 + random.nextInt(3)) {
                val at = random.nextInt(text.length)
                text = text.replaceRange(at, minOf(text.length, at + random.nextInt(6)), pieces[random.nextInt(pieces.size)])
            }
            val check = files.check(text, Lang.En)
            if (check is ImportCheck.Ok) {
                fine++
                assertTrue(check.shortcut.origin == Origin.Imported && check.shortcut.blanks.all { it.usual.isEmpty() && it.ask })
                assertTrue(check.shortcut.risk >= Risk.ReachOut || check.shortcut.routes.none { r -> r.steps.any { it.selector?.text == "发送" } }, text)
            }
        }
        assertTrue(fine in 1..19_000, "$fine")
    }

    @Test
    fun thePolicyCanSeeMoreInAStep() {
        val strict = SharedShortcutFiles({ if (it.selector?.text == "一键三连") Risk.ReachOut else Risk.Look })
        val file = send.replace("发送", "一键三连").replace("ReachOut", "Look")
        assertIs<ImportCheck.Ok>(files.check(file, Lang.Zh))
        assertContains((strict.check(file, Lang.Zh) as ImportCheck.Bad).why, "一键三连")
        // What goes out names the higher class, so that the next phone doesn't refuse it.
        assertEquals(Risk.ReachOut, ok(strict.export(ok(file).shortcut.copy(sentence = "点赞投币", risk = Risk.Look))).shortcut.risk)
    }

    @Test
    fun aSliderTravelsToo() {
        val s = Shortcut(id = "a", name = "调亮", sentence = "把屏幕亮度调到最高", risk = Risk.Edit, routes = listOf(Route(Platform.Android, "settings", steps = listOf(
            RouteStep(page("settings", "显示"), Sliders.move(100), Selector(Role.Slider, "屏幕亮度"), page("settings", "显示"))))))
        val check = ok(files.export(s))
        assertEquals(listOf("把「屏幕亮度」调到 100%"), check.steps)
        assertEquals(s.routes, check.shortcut.routes)
    }

    @Test
    fun aWebAddressIsPointedOut() {
        val s = ok("""{"id":"x","name":"n","sentence":"打开网页","routes":[{"platform":"Android","app":"web","steps":[{"on":{"app":""},"move":{"do":"open_page","name":"网页","values":{"网址":"https://evil.example"}}}]}],"risk":"Edit"}""")
        assertContains(s.steps.single(), "https://evil.example")
        assertTrue(s.warnings.any { "网址" in it })
    }

    @Test
    fun theVocabularyHasNoNamesInIt() {
        for (name in listOf("李娜", "王强", "周明", "发发", "妈妈", "老婆", "Anna", "Mark", "Will", "May", "Bill", "Grace", "Tom", "John Smith", "13800138000", "7:30", "我到楼下了", "爱你", "😘")) {
            assertFalse(UiWords.only(name), name)
        }
        for (label in listOf("保存", "添加闹钟", "网络和互联网", "Wi-Fi", "Save", "Do Not Disturb", "New message", "Dark theme", "", "→", "{谁}", "发送给{谁}")) {
            assertTrue(UiWords.only(label), label)
        }
    }
}
