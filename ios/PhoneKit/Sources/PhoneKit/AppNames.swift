// The table of names is adapted from Derrors/iphone-control, crates/ictl-device/src/apps.rs, v0.5.5, MIT.
import Foundation

/// People say 设置, Settings or 設定. The phone reports only one of them.
public enum AppNames {
    /// Other names of Apple's own apps, by bundle id.
    static let known: [String: [String]] = [
        "com.apple.mobileslideshow": ["照片", "相册", "相冊", "图库", "圖庫", "Photos"],
        "com.apple.Preferences": ["设置", "設置", "设定", "設定", "Settings"],
        "com.apple.camera": ["相机", "相機", "Camera"],
        "com.apple.MobileSMS": ["信息", "短信", "訊息", "Messages", "SMS", "iMessage"],
        "com.apple.mobilephone": ["电话", "電話", "Phone"],
        "com.apple.mobilesafari": ["Safari", "浏览器", "瀏覽器", "Safari浏览器"],
        "com.apple.mobilenotes": ["备忘录", "備忘錄", "Notes"],
        "com.apple.mobilemail": ["邮件", "郵件", "Mail"],
        "com.apple.mobilecal": ["日历", "日曆", "Calendar"],
        "com.apple.reminders": ["提醒事项", "提醒事項", "Reminders"],
        "com.apple.mobiletimer": ["时钟", "時鐘", "闹钟", "鬧鐘", "Clock"],
        "com.apple.weather": ["天气", "天氣", "Weather"],
        "com.apple.Maps": ["地图", "地圖", "Maps"],
        "com.apple.AppStore": ["App Store", "应用商店", "應用商店"],
        "com.apple.calculator": ["计算器", "計算機", "Calculator"],
        "com.apple.MobileAddressBook": ["通讯录", "通訊錄", "联系人", "聯絡人", "Contacts"],
        "com.apple.DocumentsApp": ["文件", "檔案", "Files"],
        "com.apple.Music": ["音乐", "音樂", "Music"],
        "com.apple.Health": ["健康", "Health"],
        "com.apple.Passbook": ["钱包", "錢包", "Wallet"],
        "com.apple.shortcuts": ["快捷指令", "捷徑", "Shortcuts"],
        "com.apple.VoiceMemos": ["语音备忘录", "語音備忘錄", "Voice Memos"],
        "com.apple.facetime": ["FaceTime", "FaceTime通话"],
        "com.apple.findmy": ["查找", "尋找", "Find My"],
        "com.apple.Translate": ["翻译", "翻譯", "Translate"],
        "com.apple.compass": ["指南针", "指南針", "Compass"],
        "com.apple.stocks": ["股市", "Stocks"],
        "com.apple.iBooks": ["图书", "圖書", "Books"],
        "com.apple.podcasts": ["播客", "Podcasts"],
        "com.apple.Home": ["家庭", "Home"],
        "com.apple.tv": ["Apple TV", "TV"],
        "com.apple.Passwords": ["密码", "密碼", "Passwords"],
    ]

    /// Adds the other names, so that the model and the shared core can use them too.
    public static func withOtherNames(_ app: LinkApp) -> LinkApp {
        var app = app
        let more = known[app.id, default: []].filter { plain($0) != plain(app.name) && !app.otherNames.contains($0) }
        app.otherNames += more
        return app
    }

    /// The one app that goes by this name. Nil when there is none, or when two apps share it: opening the wrong one
    /// would be worse than asking.
    public static func find(_ name: String, in apps: [LinkApp]) -> LinkApp? {
        let wanted = plain(name)
        guard !wanted.isEmpty else { return nil }
        if let byID = apps.first(where: { $0.id == name }) { return byID }
        for fits in [
            { (app: LinkApp) in plain(app.name) == wanted },
            { app in withOtherNames(app).otherNames.contains { plain($0) == wanted } },
        ] {
            let found = apps.filter(fits)
            if found.count == 1 { return found[0] }
            if found.count > 1 { return nil }
        }
        return nil
    }

    /// Case, spaces and full-width letters don't matter.
    static func plain(_ name: String) -> String {
        name.precomposedStringWithCompatibilityMapping.lowercased().filter { !$0.isWhitespace }
    }
}
