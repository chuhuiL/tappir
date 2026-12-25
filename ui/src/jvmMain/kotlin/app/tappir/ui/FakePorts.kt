package app.tappir.ui

import app.tappir.core.contract.Agent
import app.tappir.core.contract.AgentState
import app.tappir.core.contract.AppPorts
import app.tappir.core.contract.Blank
import app.tappir.core.contract.BlankKind
import app.tappir.core.contract.BrainFailure
import app.tappir.core.contract.BrainSetup
import app.tappir.core.contract.Detail
import app.tappir.core.contract.DetailsStore
import app.tappir.core.contract.Ending
import app.tappir.core.contract.Hearing
import app.tappir.core.contract.ImportCheck
import app.tappir.core.contract.Lang
import app.tappir.core.contract.LogLine
import app.tappir.core.contract.Move
import app.tappir.core.contract.Origin
import app.tappir.core.contract.PageMark
import app.tappir.core.contract.Phase
import app.tappir.core.contract.Platform
import app.tappir.core.contract.Question
import app.tappir.core.contract.Reply
import app.tappir.core.contract.Risk
import app.tappir.core.contract.Role
import app.tappir.core.contract.Route
import app.tappir.core.contract.RouteStep
import app.tappir.core.contract.SaveDraft
import app.tappir.core.contract.Selector
import app.tappir.core.contract.Settings
import app.tappir.core.contract.SettingsStore
import app.tappir.core.contract.SetupStep
import app.tappir.core.contract.SetupStepId
import app.tappir.core.contract.Shortcut
import app.tappir.core.contract.ShortcutStore
import app.tappir.core.contract.Trigger
import app.tappir.core.contract.Usage
import app.tappir.core.contract.VoicePort
import app.tappir.core.contract.Wire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything the screens need, made up: for the window on a PC and for the pictures in the tests. No phone, no network. */
class FakePorts(
    lang: Lang = Lang.Zh,
    override val platform: Platform = Platform.Android,
    /** With a scope the agent acts out a task; without one it stands still until a test moves it. */
    private val stage: CoroutineScope? = null,
    /** Milliseconds between two things the actor does. */
    private val pace: Long = 800,
    shortcuts: List<Shortcut> = Demo(lang).shortcuts,
    details: List<Detail> = Demo(lang).details,
    setup: List<SetupStep> = Demo(lang).setup(platform, done = true),
    settings: Settings = Settings(lang = lang, brains = Demo.brains.take(1), brainId = Demo.brains.first().id, setupDone = true),
) : AppPorts {
    override val lang = MutableStateFlow(lang)
    override val setup = MutableStateFlow(setup)
    val demo get() = Demo(lang.value)

    /** What the screens asked for, in order. */
    val asked = mutableListOf<String>()
    var canPin = true
    var canHear = true
    var import: ImportCheck? = null
    var testResult: BrainFailure? = null
    /** Runs before anything is stored. A test makes it slow, or makes it fail like a full phone. */
    var storing: suspend () -> Unit = {}

    override val agent = object : Agent {
        override val state = MutableStateFlow(AgentState())
        private var job: Job? = null

        override fun start(said: String) {
            asked += "start $said"
            job?.cancel()
            if (stage == null) state.value = AgentState(Phase.Thinking, "t${asked.size}", said)
            else job = stage.launch { act(state, said) }
        }

        override fun runShortcut(id: String, values: Map<String, String>) {
            asked += "run $id $values"
            val shortcut = this@FakePorts.shortcuts.get(id) ?: return
            val said = fill(shortcut.sentence, shortcut.blanks.associate { it.name to (values[it.name] ?: it.usual) })
            if (stage == null) state.value = AgentState(Phase.Acting, "t${asked.size}", said, replaying = true)
            else { job?.cancel(); job = stage.launch { act(state, said) } }
        }

        override fun reply(reply: Reply) {
            asked += "reply $reply"
            state.update {
                if (reply == Reply.Approve(it.question?.id ?: -1, yes = false)) it.copy(phase = Phase.Finished, question = null, ending = demo.notSent)
                else it.copy(phase = Phase.Acting, question = null, openQuestion = null, handOver = null)
            }
        }

        override fun stop() {
            asked += "stop"
            job?.cancel()
            state.update { it.copy(phase = Phase.Finished, question = null, openQuestion = null, handOver = null, ending = demo.stopped, canSave = false) }
        }

        override fun dismiss() { state.value = AgentState() }
    }

    override val shortcuts = object : ShortcutStore {
        override val all = MutableStateFlow(shortcuts)
        override fun get(id: String) = all.value.firstOrNull { it.id == id }
        override suspend fun save(shortcut: Shortcut) {
            storing()
            all.update { list -> if (list.any { it.id == shortcut.id }) list.map { if (it.id == shortcut.id) shortcut else it } else list + shortcut }
        }
        override suspend fun delete(id: String) = all.update { list -> list.filter { it.id != id } }
    }

    override val details = object : DetailsStore {
        override val all = MutableStateFlow(details)
        override suspend fun save(detail: Detail) = all.update { list ->
            if (list.any { it.id == detail.id }) list.map { if (it.id == detail.id) detail else it } else list + detail
        }
        override suspend fun delete(id: String) = all.update { list -> list.filter { it.id != id } }
    }

    val keys = mutableMapOf<String, String>().apply { settings.brainId?.let { put(it, "stored") } }

    override val settings = object : SettingsStore {
        override val settings = MutableStateFlow(settings)
        override suspend fun update(change: (Settings) -> Settings) {
            storing()
            this.settings.update(change)
            this.settings.value.lang?.let { this@FakePorts.lang.value = it }
        }
        override suspend fun setKey(brainId: String, key: String?) { storing(); if (key == null) keys -= brainId else keys[brainId] = key }
        override fun hasKey(brainId: String) = brainId in keys
    }

    /** As on an Android phone with the voice models. */
    override val voice: VoicePort? = if (platform == Platform.IPhone) null else object : VoicePort {
        override val hearing = MutableStateFlow<Hearing>(Hearing.Off)
        private var job: Job? = null

        override fun listen() {
            asked += "listen"
            job?.cancel()
            hearing.value = Hearing.Listening()
            job = stage?.launch {
                val said = demo.said
                for (i in 1..said.length) {
                    delay(pace / 8)
                    hearing.value = Hearing.Listening(said.take(i), level = (i % 4 + 1) / 5f)
                }
                hearing.value = Hearing.Heard(said)
                delay(pace * 2)
                hearing.value = Hearing.Off
                agent.start(said)
            }
        }

        override fun go() {
            val said = (hearing.value as? Hearing.Heard)?.said ?: return
            job?.cancel()
            hearing.value = Hearing.Off
            agent.start(said)
        }

        override fun cancel() {
            asked += "cancel"
            job?.cancel()
            hearing.value = Hearing.Off
        }

        override suspend fun allow() = canHear.also { asked += "allow" }
    }

    override fun openSetup(step: SetupStepId) {
        asked += "setup $step"
        setup.update { list -> list.map { if (it.id == step) it.copy(done = true) else it } }
    }

    override fun draft(): SaveDraft = demo.draft
    override fun share(shortcut: Shortcut) { asked += "share ${shortcut.id}" }
    override suspend fun pickImport(): ImportCheck? = import ?: demo.import
    override fun pin(shortcut: Shortcut): Boolean = canPin.also { asked += "pin ${shortcut.id}" }
    override fun knownBrains() = Demo.brains

    override suspend fun testBrain(setup: BrainSetup, key: String?): BrainFailure? {
        asked += "test ${setup.id} ${key ?: "stored key"}"
        if (stage != null) delay(pace)
        return testResult ?: if (key != null && key.length < 12) BrainFailure(BrainFailure.Kind.Key, "401 invalid api key") else null
    }

    private suspend fun act(state: MutableStateFlow<AgentState>, said: String) {
        val id = "t${asked.size}"
        state.value = AgentState(Phase.Thinking, id, said)
        for ((i, line) in demo.steps.withIndex()) {
            delay(pace)
            state.update { it.copy(phase = Phase.Acting, now = line.did, usage = it.usage + Usage(1, microDollars = 2100)) }
            delay(pace)
            state.update { it.copy(phase = Phase.Thinking, now = "", steps = demo.steps.take(i + 1)) }
        }
        state.update { it.copy(phase = Phase.Asking, question = demo.question) }
        if (state.first { it.phase != Phase.Asking }.phase == Phase.Finished) return
        delay(pace)
        state.update { it.copy(phase = Phase.Checking, now = "") }
        delay(pace)
        state.update { it.copy(phase = Phase.Finished, ending = demo.done, canSave = true) }
    }
}

/** Believable things to show, in both languages. */
class Demo(private val lang: Lang) {
    private fun t(zh: String, en: String) = if (lang == Lang.Zh) zh else en

    private val sms = t("短信", "Messages")
    private val who = t("谁", "who")
    private val what = t("内容", "what")
    private fun page(title: String) = PageMark("app", title)
    private fun tap(on: String, text: String) = RouteStep(page(on), Move.Tap(target = text), Selector(Role.Button, text))
    private fun android(vararg steps: RouteStep, good: Boolean = true, misses: Int = 0) =
        listOf(Route(Platform.Android, "app", steps = steps.toList(), lastGoodMs = if (good) 1 else 0, misses = misses))

    private val textHome = Shortcut(
        id = "text-home", name = t("报平安", "I’m home"), icon = "🏠", sentence = t("给{谁}发短信，说{内容}。", "Text {who} that {what}."), lang = lang,
        blanks = listOf(Blank(who, BlankKind.Person, t("妈妈", "Mom")), Blank(what, usual = t("我到家了", "I got home"))),
        routes = android(
            RouteStep(page(""), Move.OpenApp(sms)), tap(sms, t("新建", "New message")),
            RouteStep(page(sms), Move.Type(text = "{$who}", target = t("收件人", "To"))),
            RouteStep(page(sms), Move.Type(text = "{$what}", target = t("短信", "Message"))), tap(sms, t("发送", "Send")),
        ),
        triggers = listOf(Trigger.Icon), risk = Risk.ReachOut,
    )

    val shortcuts = listOf(
        textHome,
        Shortcut(
            id = "bedtime", name = t("睡觉", "Bedtime"), icon = "🌙", sentence = t("屏幕调暗，打开勿扰，明早 7:30 叫我。", "Dim the screen, turn on Do Not Disturb, wake me at 7:30."), lang = lang,
            routes = android(RouteStep(page(""), Move.OpenPage(t("设置/勿扰", "Settings/Do Not Disturb"))), tap("", t("打开", "On"))),
            triggers = listOf(Trigger.AtTime(22, 45)), risk = Risk.Edit, origin = Origin.BuiltIn,
        ),
        Shortcut(
            id = "train", name = t("查火车", "Trains"), icon = "🚄", sentence = t("查{哪天}从上海到{哪里}的火车。", "Find trains from Shanghai to {where} on {day}."), lang = lang,
            blanks = if (lang == Lang.Zh) listOf(Blank("哪天", BlankKind.Time, "明天"), Blank("哪里", usual = "杭州")) else listOf(Blank("where", usual = "Hangzhou"), Blank("day", BlankKind.Time, "Friday")),
            routes = android(RouteStep(page(""), Move.OpenApp("12306")), good = true, misses = 1),
        ),
        Shortcut(
            id = "parents", name = t("给爸妈用", "For my parents"), icon = "👓", sentence = t("字和图标放到最大，文字加粗，铃声调到最响。", "Make text and icons as large as they go, bold, and the ringer loud."), lang = lang,
            routes = android(RouteStep(page(""), Move.OpenPage(t("设置/字体大小", "Settings/Font size")))), risk = Risk.Edit, origin = Origin.BuiltIn,
        ),
    )

    val details = listOf(
        Detail("d1", t("发票抬头", "Company name"), t("山野小满茶叶店", "Hillside Tea Shop"), t("开发票", "Invoices")),
        Detail("d2", t("税号", "Tax number"), "91330100EXAMPLE001", t("开发票", "Invoices")),
        Detail("d3", t("收货地址", "Address"), t("杭州市示例路 8 号 2 幢 301", "8 Example Road, Flat 301, Hangzhou"), t("寄东西", "Deliveries")),
    )

    fun setup(platform: Platform, done: Boolean) = when (platform) {
        Platform.Android -> listOf(
            SetupStep(SetupStepId.Control, done), SetupStep(SetupStepId.Brain, done),
            SetupStep(SetupStepId.Notifications, done = false, needed = false), SetupStep(SetupStepId.Background, done, needed = false),
        )
        Platform.IPhone -> listOf(SetupStep(SetupStepId.Pairing, done), SetupStep(SetupStepId.Control, done), SetupStep(SetupStepId.Brain, done))
    }

    val said = t("给妈妈发短信，说我到家了", "Text Mom that I got home")
    val steps = listOf(
        LogLine(1, Move.OpenApp(sms), t("打开短信", "Opened Messages"), t("现在是短信列表", "Now on the list of messages"), sms),
        LogLine(2, Move.Tap(3), t("点「妈妈」", "Tapped “Mom”"), t("现在是和妈妈的对话", "Now in the chat with Mom"), sms),
        LogLine(3, Move.Tap(7), t("点「短信」输入框", "Tapped the text field"), t("没有反应", "Nothing happened"), sms, worked = false),
        LogLine(4, Move.Type(7, t("我到家了", "I got home")), t("输入「我到家了」", "Typed “I got home”"), t("短信：我到家了", "Message: I got home"), sms, risk = Risk.Edit),
    )
    val sent = LogLine(5, Move.Tap(9), t("点「发送」", "Tapped “Send”"), t("你同意了，消息已出现在对话里", "You agreed. It now shows in the chat"), sms, risk = Risk.ReachOut)
    val question = Question(1, Risk.ReachOut, t("发送短信", "Send message"), sms, t("妈妈", "Mom"), t("我到家了", "I got home"))
    val serious = Question(2, Risk.Serious, t("永久删除 26 张照片", "Delete 26 photos for good"), t("相册", "Photos"))
    val choiceText = t("有两个「王伟」，发给哪一个？", "There are two Alex Kims. Which one?")
    val choices = listOf(t("王伟，138 开头的", "Alex Kim, mobile"), t("王伟，公司", "Alex Kim, work"))
    val handOver = t("到付款了，38 元，付给「示例咖啡」。请你自己点。", "Ready to pay $6.40 to Example Coffee. Please press Pay yourself.")

    val done = Ending.Done(t("短信发给妈妈了", "Mom has your message"))
    val unsure = Ending.Done(t("点了发送，但没看到消息出现在对话里", "I tapped Send but didn’t see the message show up"), certain = false)
    val notSent = Ending.NotDone(t("短信写好了，没有发", "The message is written, not sent"), partly = true)
    val stopped = Ending.Stopped(t("停在短信里了，什么都没发出去", "Stopped in Messages. Nothing was sent"))
    val usage = Usage(6, 41_000, 30_000, 900, 12_400)

    val draft = SaveDraft(textHome.copy(id = "new", name = t("给妈妈报平安", "Tell Mom I’m home"), icon = "💬", triggers = emptyList()), droppedSteps = 1)

    val import = ImportCheck.Ok(
        Shortcut(
            id = "shared", name = t("订会议室", "Book a room"), icon = "📅", sentence = t("订{哪天}{几点}的会议室，{几个人}用。", "Book a room for {people} on {day} at {time}."), lang = lang,
            blanks = listOf(Blank(t("哪天", "day")), Blank(t("几点", "time")), Blank(t("几个人", "people"), BlankKind.Number)),
            risk = Risk.ReachOut, origin = Origin.Imported, author = t("小满", "Robin"), about = t("在公司的日历里订一间空着的会议室。", "Books a free room in the company calendar."),
        ),
        steps = if (lang == Lang.Zh) listOf("打开日历", "点「会议室」", "在「日期」里输入「{哪天}」", "在「时间」里输入「{几点}」", "在「人数」里输入「{几个人}」", "点「预订」")
        else listOf("Open Calendar", "Tap “Rooms”", "Type “{day}” into “Date”", "Type “{time}” into “Time”", "Type “{people}” into “Guests”", "Tap “Book”"),
        warnings = listOf(t("最后一步会提交预订。", "The last step submits the booking.")),
    )

    fun past(nowMs: Long) = listOf(
        PastTask(t("明早七点叫我", "Wake me at seven tomorrow"), t("闹钟定在明早 7:00", "Alarm set for 7:00 tomorrow"), Outcome.Done, nowMs, 14, 3, 2_800, true),
        PastTask(t("看看今晚有没有大剧院的票", "See if there are opera tickets for tonight"), t("今晚的都卖完了，最早是周日", "Tonight is sold out. Sunday is the next one"), Outcome.NotDone, nowMs, 96, 17, 31_000, true),
        PastTask(t("打开勿扰", "Turn on Do Not Disturb"), t("勿扰打开了", "Do Not Disturb is on"), Outcome.Done, nowMs, 2, 2, null, false),
    )

    companion object {
        // Made-up providers: a demo should not look like an endorsement, and a real price would go stale.
        val brains = listOf(
            BrainSetup("example-a", "Example Cloud", Wire.ChatCompletions, "https://api.example.com/v1", "example-large"),
            BrainSetup("example-b", "Sample AI", Wire.AnthropicMessages, "https://api.example.org", "sample-2"),
            BrainSetup("phone", "Small model", Wire.ChatCompletions, "", "small-4b", needsKey = false, strong = false),
        )
    }
}
