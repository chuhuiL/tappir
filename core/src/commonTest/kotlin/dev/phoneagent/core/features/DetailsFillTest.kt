package dev.phoneagent.core.features

import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.Detail
import dev.phoneagent.core.contract.Move
import dev.phoneagent.core.contract.Role
import dev.phoneagent.core.fake.FakeFiles
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DetailsFillTest {
    private val company = Detail("1", "公司名称", "杭州某某科技有限公司", "发票")
    private val tax = Detail("2", "税号", "91330100MA27XYZ123", "发票")
    private val bank = Detail("3", "开户行", "招商银行杭州分行", "发票")
    private val account = Detail("4", "银行账号", "571900123410901", "发票")
    private val home = Detail("5", "收货地址", "杭州市西湖区文三路 90 号", "家")
    private val phone = Detail("6", "手机号", "13800138000")
    private val mail = Detail("7", "邮箱", "me@example.com")
    private val name = Detail("8", "姓名", "李雷")
    private val all = listOf(company, tax, bank, account, home, phone, mail, name)

    private val fill = DetailsFill()
    private val noBrain = ScriptedBrain { error("the brain was not needed") }
    private fun FillPlan.byField() = fills.associate { it.field to it.move.text }

    @Test
    fun anInvoiceFormWithoutAModel() = runTest {
        val plan = fill.plan(screenOf(
            text("申请开票", Role.Title), field("发票抬头", "请输入抬头名称"), field("纳税人识别号"), field("开户行"), field("银行账号"),
            field(hint = "请输入电子邮箱地址"), field("开户行及账号"), title = "开票",
        ), all, noBrain)
        assertEquals(
            mapOf("发票抬头" to company.value, "纳税人识别号" to tax.value, "开户行" to bank.value, "银行账号" to account.value,
                "请输入电子邮箱地址" to mail.value, "开户行及账号" to "${bank.value} ${account.value}"),
            plan.byField(),
        )
        assertEquals(listOf<Move>(Move.Type(2, company.value, "发票抬头")), plan.moves.take(1))
        assertEquals(emptyList(), plan.left)
    }

    @Test
    fun aDeliveryFormInBothLanguages() = runTest {
        assertEquals(
            mapOf("收货人" to "李雷", "收货人手机号" to phone.value, "详细地址" to home.value),
            fill.plan(screenOf(field("收货人"), field("收货人手机号"), field("详细地址")), all, noBrain).byField(),
        )
        assertEquals(
            mapOf("Full name *" to "李雷", "Mobile" to phone.value, "Email address" to mail.value, "Shipping address" to home.value),
            fill.plan(screenOf(field("Full name *"), field("Mobile"), field("Email address"), field("Shipping address")), all, noBrain).byField(),
        )
    }

    @Test
    fun aFieldWithoutALabelTakesTheWordsBesideIt() = runTest {
        // Label left of the field, in the same row.
        val left = { i: Int -> text("税号")(i).copy(box = field()(i + 1).box.copy(left = 0.05, right = 0.3)) }
        assertEquals(mapOf("税号" to tax.value), fill.plan(screenOf(left, field(hint = "请输入"), text("提示")), all, noBrain).byField())
        // And a code is a code, even when only the words beside the field say so.
        val code = { i: Int -> text("短信验证码")(i).copy(box = field()(i + 1).box.copy(left = 0.05, right = 0.3)) }
        assertEquals(emptyList(), fill.plan(screenOf(code, field(hint = "请输入")), all, noBrain).moves)
    }

    @Test
    fun passwordsCodesAndCardsStayEmptyWhateverTheModelSays() = runTest {
        val greedy = ScriptedBrain("""{"pairs":[{"field":1,"detail":1},{"field":2,"detail":1},{"field":3,"detail":1}]}""")
        val saved = all + Detail("9", "银行卡号", "6222021001122334455") + Detail("10", "登录密码", "hunter2") + Detail("11", "常用卡", "4111 1111 1111 1111")
        val plan = fill.plan(screenOf(
            field("登录密码"), field("支付密码"), field("短信验证码"), field("图形验证码"), field("银行卡号"), field("CVV"), field("Card number"), field("MM/YY"),
            field("Verification code"), field("Enter code"), field("PIN"), field("One-time password"), field("邀请码"),
            field("手机号", secret = true), field("手机号", viewId = "com.x:id/otp_input"), field("搜索", hint = "手机号"),
        ), saved, greedy)
        assertEquals(emptyList(), plan.moves)
        assertEquals(0, greedy.shots.size)
        // Saved cards and passwords are not even offered for a field nobody knows.
        val open = ScriptedBrain("""{"pairs":[]}""")
        fill.plan(screenOf(field("其他信息")), saved, open)
        for (label in listOf("银行卡号", "登录密码", "常用卡")) assertFalse(label in open.shots.single().instruction, label)
    }

    @Test
    fun harmlessCodesAreFilled() = runTest {
        val zip = Detail("z", "邮编", "310012")
        assertEquals(mapOf("Postal code" to "310012"), fill.plan(screenOf(field("Postal code")), listOf(zip), noBrain).byField())
        assertEquals(mapOf("统一社会信用代码" to tax.value), fill.plan(screenOf(field("统一社会信用代码")), all, noBrain).byField())
    }

    @Test
    fun theModelSeesNamesAndNeverValues() = runTest {
        // The owner put a value into a label, and the page shows one too.
        val odd = Detail("9", "备用手机 13911112222", "13911112222")
        val brain = ScriptedBrain { shot ->
            val field = shot.lines().first { "受票单位" in it }.substringBefore('|')
            val detail = shot.lines().first { "公司名称" in it }.substringBefore('|')
            """{"pairs":[{"field":$field,"detail":$detail}]}"""
        }
        val plan = fill.plan(screenOf(field("受票单位"), field("紧急联系 13800138000"), field("姓名"), text("余额 5210.33 元")), all + odd, brain)
        assertEquals(mapOf("受票单位" to company.value, "姓名" to "李雷"), plan.byField())
        val shot = brain.shots.single()
        assertEquals(null, shot.screen)
        for (d in all + odd) assertFalse(d.value in shot.instruction, d.label)
        assertFalse("5210" in shot.instruction)
        assertTrue("开户行" in shot.instruction && "受票单位" in shot.instruction)
        assertEquals(listOf("紧急联系 13800138000"), plan.left.map { it.field })
    }

    @Test
    fun aModelThatIsWrongFillsNothing() = runTest {
        suspend fun moves(answer: String) = fill.plan(screenOf(field("推荐人"), field("City")), all, ScriptedBrain(answer)).moves
        assertEquals(emptyList(), moves("""{"pairs":[{"field":7,"detail":1},{"field":1,"detail":99},{"field":0,"detail":0},{"field":-1,"detail":1},{"field":"x"}]}"""))
        // Two details for one field, and an e-mail address for a city.
        assertEquals(emptyList(), moves("""{"pairs":[{"field":1,"detail":1},{"field":1,"detail":2},{"field":2,"detail":7}]}"""))
        assertFailsWith<BrainFailure> { moves("I would fill in the company name.") }
    }

    @Test
    fun aFailingModelDoesNotSpoilWhatCodeKnows() = runTest {
        val broken = ScriptedBrain { throw BrainFailure(BrainFailure.Kind.Network, "offline") }
        assertEquals(1, fill.plan(screenOf(field("税号"), field("推荐人")), all, broken).fills.size)
        assertFailsWith<BrainFailure> { fill.plan(screenOf(field("推荐人")), all, broken) }
        assertEquals(1, fill.plan(screenOf(field("税号"), field("推荐人")), all, null).left.size)
    }

    @Test
    fun twoAddressesAreAQuestionForTheOwner() = runTest {
        val office = Detail("9", "收货地址", "杭州市滨江区江南大道 1 号", "公司")
        val plan = fill.plan(screenOf(field("收货地址")), all + office, noBrain)
        assertEquals(emptyList(), plan.moves)
        assertEquals(listOf(home, office), plan.left.single().choices)
    }

    @Test
    fun onAnInvoiceTheAddressIsThatOfTheCompany() = runTest {
        val seat = Detail("9", "注册地址", "杭州市余杭区 1 号")
        val form = screenOf(field("发票抬头"), field("地址"), field("收件地址"))
        assertEquals(seat.value to home.value, fill.plan(form, all + seat, noBrain).byField().let { it["地址"] to it["收件地址"] })
        assertEquals(home.value, fill.plan(screenOf(field("地址")), all + seat, noBrain).byField()["地址"])
    }

    @Test
    fun fieldsAboutSomebodyElseAreNotGuessed() = runTest {
        val form = screenOf(field("紧急联系人"), field("紧急联系人电话"), field("推荐人手机号"), field("Address line 2"), field("First name"), field("用户名"), field("IP地址"))
        assertEquals(emptyList(), fill.plan(form, all, null).moves)
        // A login page: 账号 is not a bank account, and the model isn't asked to pair it.
        val brain = ScriptedBrain("""{"pairs":[{"field":1,"detail":1}]}""")
        assertEquals(emptyList(), fill.plan(screenOf(field("账号"), field("密码", secret = true)), all, brain).moves)
        assertEquals(0, brain.shots.size)
    }

    @Test
    fun aPlanSurvivesTheNextLook() = runTest {
        val plan = fill.plan(screenOf(field("收货人"), field("手机号")), all, null)
        // A hint line has appeared, so every number has moved by one.
        val next = screenOf(text("请核对"), field("收货人", content = "李雷"), field("手机号"))
        assertEquals(null, fill.again(plan.fills[0], next))
        assertEquals(Move.Type(3, phone.value, "手机号"), fill.again(plan.fills[1], next))
    }

    @Test
    fun whatIsTypedStaysAndNothingIsSubmitted() = runTest {
        val note = Detail("9", "详细地址", "文三路 90 号\n3 幢 502\n")
        val plan = fill.plan(screenOf(field("手机号", content = "13700000000"), field("详细地址"), text("提交", Role.Button)), listOf(phone, note), noBrain)
        assertEquals(listOf<Move>(Move.Type(2, "文三路 90 号 3 幢 502", "详细地址")), plan.moves)
    }

    @Test
    fun detailsAreKeptInAFile() = runTest {
        val files = FakeFiles()
        val store = MyDetails(files)
        store.save(company.copy(id = "", label = " 公司名称 "))
        store.save(tax.copy(id = ""))
        store.save(Detail("d1", "公司名称", "新名字"))
        assertEquals(listOf("新名字", tax.value), store.all.value.map { it.value })
        val again = MyDetails(files).also { it.load() }
        assertEquals(store.all.value, again.all.value)
        again.delete("d1")
        assertEquals(listOf("d2"), MyDetails(files).also { it.load() }.all.value.map { it.id })
        // Saved at the same time, none is lost.
        val busy = MyDetails(files)
        List(20) { async { busy.save(Detail("", "n$it", "v")) } }.awaitAll()
        assertEquals(21, busy.all.value.map { it.id }.distinct().size)
    }

    @Test
    fun aBrokenFileIsKeptAside() = runTest {
        val files = FakeFiles(mutableMapOf("details.json" to "[{\"id\":\"1\",\"la"))
        val store = MyDetails(files).also { it.load() }
        assertEquals(emptyList(), store.all.value)
        store.save(phone)
        assertEquals("[{\"id\":\"1\",\"la", files.files["details.json.broken"])
        assertEquals(listOf(phone), MyDetails(files).also { it.load() }.all.value)
    }

    @Test
    fun pageNamesAreUniqueAndExplained() {
        assertEquals(PageNames.all.size, PageNames.all.map { it.name }.toSet().size)
        for (p in PageNames.all) assertTrue(p.zh.isNotBlank() && p.en.isNotBlank() && !hasChinese(p.en) && '/' in p.name, p.name)
        assertEquals(mapOf("title" to "a"), PageNames.open(PageNames.NEW_EVENT, "title" to "a", "end" to null, "place" to " ").values)
    }
}
