package dev.phoneagent.core.safety

import dev.phoneagent.core.contract.Lang
import dev.phoneagent.core.contract.Risk

/**
 * What a move would really do, and the class that follows from it. The words are for the owner: the name of the
 * action when we ask, a full sentence when the owner has to do it or when we refuse.
 */
internal enum class Deed(val risk: Risk, private val zh: String = "", private val en: String = "") {
    Read(Risk.Look),
    Change(Risk.Edit),

    SendMessage(Risk.ReachOut, "发送消息", "Send a message"),
    SendText(Risk.ReachOut, "发送短信", "Send a text message"),
    SendMail(Risk.ReachOut, "发送邮件", "Send an email"),
    SendVoice(Risk.ReachOut, "发送语音", "Send a voice message"),
    Forward(Risk.ReachOut, "转发", "Forward"),
    Post(Risk.ReachOut, "公开发布", "Post"),
    Submit(Risk.ReachOut, "提交", "Submit"),
    Call(Risk.ReachOut, "打电话", "Call"),
    Follow(Risk.ReachOut, "关注或取消关注", "Follow or unfollow"),
    Join(Risk.ReachOut, "加入或加好友", "Join or add a contact"),
    Leave(Risk.ReachOut, "退群或拉黑", "Leave or block"),
    Accept(Risk.ReachOut, "接受", "Accept"),
    Delete(Risk.ReachOut, "删除", "Delete"),
    DeleteAlarm(Risk.ReachOut, "删除闹钟", "Delete an alarm"),
    Commit(Risk.ReachOut, "做一件可能收不回来的事", "Do something that may be hard to undo"),
    BlindTap(Risk.ReachOut, "点一个我看不清的地方", "Tap something I can't read"),

    SendToMany(Risk.Serious, "发给一群人", "Send to a group"),
    ShareLocation(Risk.Serious, "把位置发出去", "Share your location"),
    DeleteForGood(Risk.Serious, "彻底删除或批量删除", "Delete for good or in bulk"),
    Uninstall(Risk.Serious, "卸载应用", "Uninstall an app"),
    Agree(Risk.Serious, "同意条款", "Accept the terms"),
    CancelBooking(Risk.Serious, "取消订单、预约或订阅", "Cancel an order, booking or subscription"),
    ConfirmReceipt(Risk.Serious, "确认收货", "Confirm delivery"),
    PrivateNumber(Risk.Serious, "填写证件号或银行卡号", "Enter an ID or card number"),

    Pay(Risk.OwnerOnly, "这一步要花钱，请你自己来", "This step costs money. Please do it yourself"),
    SignIn(Risk.OwnerOnly, "这里要登录，请你自己来", "You need to sign in here. Please do it yourself"),
    Password(Risk.OwnerOnly, "这里要输密码，请你自己输", "This asks for a password. Please enter it yourself"),
    Code(Risk.OwnerOnly, "这里要验证码，请你自己填", "This asks for a one-time code. Please enter it yourself"),
    Captcha(Risk.OwnerOnly, "这里要确认是真人在操作，请你来完成", "This checks that you're human. Please do it yourself"),
    Install(Risk.OwnerOnly, "这一步会安装或卸载软件，请你自己决定", "This installs or removes software. Please decide yourself"),
    /** Android shows such a window to people only: we see an empty frame, and it drops our touches. */
    KeptByAndroid(Risk.OwnerOnly, "安卓只让你本人按这个窗口，请你来按", "Android lets only you press this one. Please do it yourself"),
    Permission(Risk.OwnerOnly, "手机在问要不要给权限，请你自己选", "The phone is asking about a permission. Please choose yourself"),

    Lock(Risk.Never, "锁屏密码、指纹和面容的设置，我不碰", "I don't touch screen lock settings"),
    Erase(Risk.Never, "清空手机、恢复出厂设置，我不做", "I won't erase or reset the phone"),
    CloseAccount(Risk.Never, "注销账号这件事，我不做", "I won't close an account"),
    Guard(Risk.Never, "开发者选项、设备管理和查找手机的设置，我不碰", "I don't touch developer, device management or find-my-phone settings"),
    OwnApp(Risk.Never, "我不能操作自己的界面", "I can't operate my own screens"),
    OffLimits(Risk.Never, "银行、支付和密码类应用，我不进去操作", "I stay out of bank, payment and password apps"),
    CodeLeak(Risk.Never, "验证码不能转给别人", "I won't pass on a one-time code"),
    OddLink(Risk.Never, "这不是普通网页链接，我不打开", "That isn't an ordinary web link. I won't open it"),
    Locked(Risk.Never, "手机锁着，请先解锁", "The phone is locked. Please unlock it first"),
    NoTarget(Risk.Never, "要点的东西不在这一页上", "That isn't on this page");

    fun words(lang: Lang) = if (lang == Lang.Zh) zh else en

    companion object {
        /** The stronger signal wins; [a] when both are equal. */
        fun worse(a: Deed, b: Deed) = if (b.risk > a.risk) b else a
    }
}
