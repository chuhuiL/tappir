package dev.phoneagent.core.shortcut

/**
 * The words phones use for themselves: buttons, switches, pages. Two things depend on this list.
 *
 * - "打开蓝牙" keeps its word, "打开购物清单" gets a blank: the first is part of the phone, the second belongs to the owner.
 * - An export carries a text from a screen only when it is made of these words and nothing else. A name, a message or
 *   a number is never in the list, so it can't slip through. What is missing here costs speed, not safety: the other
 *   phone then uses the model for that route.
 *
 * Names of apps that everybody knows are in it too. Don't add words that are also names (Mark, Will, May, Grace) or single characters that occur in names (周, 发, 为).
 */
internal object UiWords {
    private const val LONGEST = 40

    /**
     * True when [text] consists of known words, blanks and punctuation. [also] is a sentence that is public already;
     * its words are fine too. [glued]: English words may stand without gaps, as in a page mark: "button:donotdisturb".
     */
    fun only(text: String, also: String = "", glued: Boolean = false): Boolean =
        pieces(text).all { it is Piece.Hole || plainOnly((it as Piece.Plain).text, also, glued) }

    private fun plainOnly(text: String, also: String, glued: Boolean): Boolean {
        val t = text.lowercase()
        if (t.isBlank()) return true
        if (t.length > LONGEST) return false
        val open = plainText(also).lowercase()
        // reach[i]: everything before i has been explained.
        val reach = BooleanArray(t.length + 1)
        reach[0] = true
        for (i in t.indices) {
            if (!reach[i]) continue
            if (!t[i].isLetterOrDigit() && !t[i].isSurrogate()) { reach[i + 1] = true; continue }
            if (latin(t[i])) {
                var end = i
                while (end < t.length && (latin(t[end]) || (t[end] in "-'’" && end + 1 < t.length && latin(t[end + 1])))) end++
                val word = t.substring(i, end)
                if (word in english || word in chinese || (word.any { it.isLetter() } && places(open, word).isNotEmpty()) || (glued && isGlued(word))) reach[end] = true
            } else for (n in 1..minOf(LONGEST_WORD, t.length - i)) {
                val word = t.substring(i, i + n)
                if (word in chinese || (n >= 2 && word in open)) reach[i + n] = true
            }
        }
        return reach[t.length]
    }

    /** Only long ones: "simon" would be "sim" and "on". */
    private fun isGlued(word: String): Boolean {
        if (word.length < 8) return false
        val reach = BooleanArray(word.length + 1)
        reach[0] = true
        for (i in word.indices) if (reach[i]) for (end in i + 2..word.length) if (word.substring(i, end) in english) reach[end] = true
        return reach[word.length]
    }

    private fun latin(c: Char) = c.isLetterOrDigit() && c.code < 0x2E80

    private val chinese = """
        的 和 与 或 及
        设置 设定 系统 通用 常规 高级 更多 其他 其它 全部 所有 默认 自定义 个性化 偏好 选项 模式 状态 信息 详情 详细 关于 本机 手机 平板 设备 版本 更新
        开启 打开 启用 关闭 停用 已开启 已关闭 已打开 开关 切换 使用 正在 允许 不允许 禁止 始终 从不 仅限 仅在 使用中 自动 手动 智能 定时 立即 现在 稍后 以后 再说 随时
        新建 新增 添加 创建 增加 编辑 修改 更改 更换 选择 选中 全选 取消 确定 确认 完成 好的 知道了 我知道了 保存 存储 储存 删除 移除 清除 清空 恢复 还原 重置 重试 重启 撤销 返回 继续 下一步 上一步 跳过 暂不 不了
        搜索 查找 查询 筛选 排序 分类 列表 网格 视图 查看 显示 隐藏 展开 收起 折叠 置顶 收藏 标记 已读 未读 分享 转发 复制 粘贴 剪切 下载 上传 导入 导出 同步 备份 刷新 加载 扫一扫 扫描 拍照 录像 录音 播放 暂停 停止 开始 结束 退出
        转到 上一层级 向上 向下 向左 向右 导航 菜单 首页 主页 主屏幕 桌面 底部 顶部 侧边栏 标签 标签页 页面 窗口 弹窗 对话框 按钮 图标 工具栏 状态栏 通知栏 控制中心 快捷
        输入 输入框 填写 名称 标题 内容 备注 说明 描述 类型 时间 日期 开始时间 结束时间 地点 位置 数量 金额 单位 语言 地区 时区
        显示与亮度 亮度 屏幕 屏幕使用时间 深色 浅色 主题 深色主题 深色模式 夜间 夜间模式 夜览 护眼 原彩显示 壁纸 锁屏 熄屏 休眠 自动锁定 旋转 自动旋转 字体 文字 字号 大小 文字大小 字体大小 显示大小 粗体 粗体文字 加粗 放大 缩小 缩放 最大 最小 更大 较大 标准 对比度 高对比度 颜色 色彩 反转 校正 调节 滤镜
        声音 音量 铃声 媒体 媒体音量 来电 来电铃声 通知音量 闹钟音量 提示音 振动 触感 静音 响铃 勿扰 勿扰模式 免打扰 专注 专注模式 睡眠 睡眠模式 驾驶 均衡器
        网络 网络和互联网 互联网 无线 无线网络 无线局域网 移动网络 移动数据 蜂窝 蜂窝网络 流量 流量节省 数据 热点 个人热点 共享 飞行模式 蓝牙 连接 已连接 已连接的设备 未连接 断开 配对 可用 附近 投屏 投射 打印
        电池 电量 省电 省电模式 超级省电 低电量模式 充电 性能 优化 用量 空间 存储空间 清理 垃圾 缓存 应用 应用程序 应用管理 应用信息 通知 通知管理 权限 权限管理 隐私 安全 安全性 账户 帐户 账号 密码 指纹 面容 紧急 求助 位置信息 定位 定位服务 辅助功能 无障碍 键盘 输入法 日期和时间 语言和输入法 二十四小时制
        时钟 闹钟 计时器 倒计时 秒表 世界时钟 就寝 起床 重复 每天 工作日 周末 上午 下午 小时 分钟 秒 稍后提醒 响铃时长 日历 日程 日程安排 活动 事件 提醒 提醒事项 待办 全天 今天 明天 星期 月份 年份
        短信 信息 消息 新消息 新对话 新短信 新信息 新邮件 新联系人 新闹钟 新日程 新建短信 发消息 发短信 发送 发送短信 发起 聊天 开始聊天 对话 会话 收件人 收件箱 发件人 发件箱 草稿 草稿箱 主题 正文 附件 表情 语音 视频 图片 照片 相册 图库 截屏 截图 相机 前置 后置 闪光灯 手电筒 视频通话 语音通话 群聊 群发
        电话 拨号 拨打 拨打电话 呼叫 通话 通话记录 最近 最近通话 未接 接听 挂断 免提 扬声器 联系人 通讯录 新建联系人 姓名 姓氏 名字 号码 电话号码 手机号 公司 邮箱 电子邮件 邮件 写邮件 地址 群组
        浏览器 网页 网址 搜索或输入网址 书签 历史 历史记录 无痕 地图 路线 驾车 步行 公交 骑行 前往 出发 目的地 音乐 歌曲 歌手 专辑 歌单 播放列表 随机播放 循环 下一首 上一首 天气 计算器 文件 文件管理 文档 文件夹 最近使用 笔记 备忘录 便签 应用商店 健康 钱包 查找设备 指南针 录音机
        朋友圈 扫码 付款码 收款码 收付款 乘车码 小程序 公众号 订单 我的订单 全部订单 购物车 优惠券 签到 打卡 动态 热搜 热榜 推荐 关注 粉丝 评论 点赞 会员 物流 快递 查快递 外卖 打车 我的
        已 给 到 在 是 把 从 了 已经 发给 写给 收到 已发送 已添加 已保存 已设置 成功 没有 变成 设为 调到 调成 调大 调小 定在 定好 存好 打开了 关掉 关掉了 打开着 开的 关的 开着 关着 最低 最高 一半 以上 以下 左右 一个 有一个 没有变 变化 最短 最长 正在走 正在给 打电话 已经发出 发出 就是
        5g 4g 3g wlan wi-fi wifi nfc sim gps usb app
        微信 支付宝 淘宝 京东 拼多多 美团 饿了么 抖音 快手 小红书 微博 知乎 百度 百度地图 高德 高德地图 腾讯 腾讯视频 爱奇艺 哔哩哔哩 网易云音乐 滴滴出行 钉钉 飞书 携程 铁路12306 qq qq音乐
    """.trimIndent().split(Regex("\\s+")).toSet()

    private val english = """
        a an the and or of to in on at for from with by is are be it this that not no yes all any new more other others off true false
        settings setting system general advanced options option preferences custom customize default defaults mode modes status info information details about phone tablet device devices version update updates software
        open opened close closed turn turned enable enabled disable disabled allow deny always never only while using use used automatic automatically auto manual smart schedule schedules scheduled now later
        add create edit change select selected choose cancel ok okay confirm done finish save saved store delete remove clear reset restore retry restart undo redo back continue next previous skip dismiss got not
        search find filter sort list grid view show hide expand collapse pin pinned favorite favorites favourites star read unread share forward copy paste cut download upload import export sync backup refresh load loading scan play pause stop start end exit
        navigate up down left right navigation menu home screen homescreen desktop bottom top sidebar tab tabs page window dialog button icon toolbar bar notification notifications panel control center quick tile tiles
        input enter type field name title content note notes description time date place location amount unit language languages region zone keyboard
        display brightness dark light theme themes night wallpaper lock locked sleep rotation rotate font fonts text size sizes bold bolder larger largest smaller smallest big bigger small large zoom scale contrast high low color colors colour inversion correction adjust adaptive level
        sound sounds volume ringtone ringtones ring ringing media call calls alarm alarms timer timers tone vibration vibrate haptics silent mute muted do disturb focus bedtime driving
        network networks internet wireless mobile cellular data usage saver hotspot tethering airplane aeroplane flight bluetooth connection connections connected disconnected connect disconnect pair paired pairing available nearby cast printing wi-fi wifi wlan nfc sim gps usb vpn 5g 4g 3g
        battery power saving percentage charging performance optimize optimise storage space cleanup cache app apps application applications permission permissions privacy security safety account accounts password passwords fingerprint face emergency location services accessibility assistant digital wellbeing
        clock stopwatch world repeat snooze once every day daily weekday weekdays weekend am pm hour hours minute minutes second seconds today tomorrow yesterday week month year calendar event events reminder reminders task tasks
        message messages messaging sms mms chat chats conversation conversations recipient recipients inbox outbox sent send draft drafts subject body attachment attachments emoji voice video photo photos picture pictures gallery album albums screenshot screenshots camera front rear flash flashlight torch group groups
        phone dial dialer dialpad keypad recents recent missed answer hang speaker contact contacts first last number numbers company email mail compose address addresses
        browser web website url bookmark bookmarks history incognito map maps route directions drive walk transit bike destination music song songs artist artists playlist playlists shuffle weather calculator file files folder folders document documents health wallet compass recorder
        google chrome gmail youtube whatsapp telegram instagram facebook messenger twitter tiktok spotify netflix amazon uber facetime outlook wechat alipay
        set make sure has have been was were its don't row there an running least most half lowest highest loudest around changed ready shown
    """.trimIndent().split(Regex("\\s+")).toSet()

    private val LONGEST_WORD = chinese.maxOf { it.length }
}
