package dev.phoneagent.core.safety

/**
 * Apps by package name (Android) and bundle id (iPhone). Store apps were checked on 2026-12-25 against Google Play,
 * sj.qq.com and Apple's search API. Ids of parts that ship with a phone are in no store and are not verified.
 */
internal object Apps {
    private fun ids(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()

    /** Banks, wallets, password managers, tax: nothing is read, typed or tapped in there. */
    private val offLimits = ids(
        """
        cmb.pb com.cmbchina.ccd.pluto.cmbActivity com.icbc com.chinamworld.main com.android.bankabc
        com.chinamworld.bocmbci com.bankcomm.Bankcomm com.yitong.mbank.psbc com.ecitic.bank.mobile
        cn.com.spdb.mobilebank.per com.cmbc.cc.mbank com.cib.cibmb com.pingan.paces.ccms com.cebbank.mobile.cemb
        com.cgbchina.xpt com.webank.wemoney com.unionpay com.jd.jrapp cn.gov.tax.its
        com.chase.sig.android com.infonow.bofa com.wf.wellsfargomobile com.citi.citimobile com.revolut.revolut
        com.transferwise.android com.paypal.android.p2pmobile com.venmo com.squareup.cash com.google.android.apps.walletnfcrel
        com.onepassword.android com.x8bit.bitwarden com.lastpass.lpandroid com.dashlane keepass2android.keepass2android
        com.kunzisoft.keepass.free proton.android.pass com.google.android.apps.authenticator2 com.azure.authenticator com.authy.authy

        com.cmbchina.MPBBank com.icbc.iphoneclient com.ccb.ccbDemo com.bankabc.iphonerelease com.boc.BOCMBCI
        com.psbc.mobilebank com.unionpay.chsp com.jd.jinrong
        com.chase com.bankofamerica.BofA com.citigroup.citimobile com.yourcompany.PPClient
        com.apple.Passwords com.apple.Health com.1password.1password com.agilebits.onepassword-ios com.8bit.bitwarden
        com.lastpass.ilastpass com.dashlane.dashlanephonefinal me.proton.pass.ios com.keepassium.ios
        com.google.Authenticator com.microsoft.azureauthenticator
        """,
    )

    /** For the hundreds of banks that are not in the list, and for "open this app" where only a name is known. */
    private val offLimitNames = Regex(
        "银行|证券|云闪付|个人所得税|京东金融|掌上生活|钥匙串|身份验证器|密码管理" +
            "|\\bbank\\b|\\bbanking\\b|paypal|venmo|cash app|google wallet|1password|bitwarden|lastpass|keepass|dashlane|authenticator|^passwords$",
    )
    private val notABank = Regex("充电|题|血|power bank|food bank|blood bank|question bank")

    fun offLimits(id: String, name: String): Boolean {
        val n = plain(name)
        return id in offLimits || offLimitNames.containsMatchIn(n) && !notABank.containsMatchIn(n)
    }

    /** Shops and payment apps that may be operated. A tap on something unreadable in there asks first. */
    val money = ids(
        """
        com.eg.android.AlipayGphone com.taobao.taobao com.tmall.wireless com.taobao.idlefish com.jingdong.app.mall
        com.xunmeng.pinduoduo com.sankuai.meituan com.sankuai.meituan.takeoutnew me.ele com.dianping.v1
        com.sdu.didi.psnger com.amazon.mShop.android.shopping ctrip.android.view
        com.alipay.iphoneclient com.taobao.taobao4iphone com.taobao.fleamarket com.360buy.jdmobile com.meituan.imeituan
        com.meituan.itakeaway me.ele.ios.eleme com.dianping.dpscope com.amazon.Amazon
        """,
    )

    private val iphoneChat = ids(
        """
        com.tencent.xin com.tencent.ww com.tencent.mqq com.laiwang.DingTalk com.bytedance.ee.lark com.apple.MobileSMS
        net.whatsapp.WhatsApp ph.telegra.Telegraph org.whispersystems.signal com.facebook.Messenger jp.naver.line
        com.tinyspeck.chatlyio com.hammerandchisel.discord com.microsoft.skype.teams
        """,
    )

    val sms = ids("com.google.android.apps.messaging com.android.mms com.android.messaging com.samsung.android.messaging com.apple.MobileSMS")

    /** Return sends in these, and so does an icon next to a draft. */
    val chat = iphoneChat + sms + ids(
        """
        com.tencent.mm com.tencent.mobileqq com.tencent.tim com.tencent.wework com.alibaba.android.rimet com.ss.android.lark
        com.larksuite.suite com.whatsapp com.whatsapp.w4b org.telegram.messenger org.thoughtcrime.securesms com.facebook.orca
        com.snapchat.android jp.naver.line.android com.kakao.talk com.viber.voip com.discord com.Slack com.microsoft.teams
        com.google.android.apps.dynamite com.immomo.momo com.hpbr.bosszhipin
        """,
    )

    /** On the iPhone every line break that is typed is the return key. */
    fun returnSends(id: String) = id in iphoneChat

    val mail = ids(
        """
        com.google.android.gm com.microsoft.office.outlook com.android.email com.samsung.android.email.provider
        com.yahoo.mobile.client.android.mail ch.protonmail.android com.tencent.androidqqmail com.netease.mail com.netease.mobimail
        com.apple.mobilemail com.google.Gmail com.microsoft.Office.Outlook com.tencent.qqmail
        """,
    )

    val social = ids(
        """
        com.sina.weibo com.xingin.xhs com.zhihu.android com.ss.android.ugc.aweme com.smile.gifmaker tv.danmaku.bili
        com.twitter.android com.instagram.android com.linkedin.android com.xingin.discover com.atebits.Tweetie2 com.burbn.instagram
        """,
    )

    val dialers = ids("com.android.dialer com.google.android.dialer com.samsung.android.dialer com.android.contacts com.android.phone com.android.incallui com.apple.mobilephone")

    /** Address books. A tap on a number there dials at once, as it does in a dialer. */
    val phoneBooks = dialers + ids("com.google.android.contacts com.samsung.android.app.contacts com.apple.MobileAddressBook")

    val stores = ids(
        """
        com.android.vending com.tencent.android.qqdownloader com.huawei.appmarket com.xiaomi.market com.heytap.market
        com.oppo.market com.bbk.appstore com.sec.android.app.samsungapps com.apple.AppStore
        """,
    )

    /** Windows that ask for a permission or for an installation. */
    val permission = ids(
        """
        com.android.permissioncontroller com.google.android.permissioncontroller com.android.packageinstaller
        com.google.android.packageinstaller com.samsung.android.permissioncontroller com.miui.packageinstaller com.lbe.security.miui
        com.coloros.securitypermission com.oplus.securitypermission com.vivo.permissionmanager
        """,
    )

    private val settings = ids(
        """
        com.android.settings com.miui.securitycenter com.huawei.systemmanager com.coloros.safecenter com.oplus.safecenter
        com.samsung.accessibility com.apple.Preferences
        """,
    )

    fun settings(id: String, name: String) = id in settings || plain(name) in setOf("设置", "settings")

    val browsers = ids(
        """
        com.android.chrome org.mozilla.firefox com.microsoft.emmx com.sec.android.app.sbrowser com.android.browser
        com.mi.globalbrowser com.huawei.browser com.heytap.browser com.vivo.browser com.tencent.mtt com.apple.mobilesafari
        com.google.chrome.ios
        """,
    )

    /** Notifications can be cleared away without asking. */
    const val SHADE = "com.android.systemui"

    /** Home screens. What looks like an action there is mostly the name of an app: Call of Duty. */
    val homes = ids("com.android.launcher3 com.google.android.apps.nexuslauncher com.miui.home com.huawei.android.launcher com.sec.android.app.launcher com.apple.springboard")
}
