import Foundation
import Testing
@testable import PhoneKit

private func row(_ type: Int, _ label: String, _ frame: [Double]?, parent: Int? = 0, traits: UInt64 = 0, value: String = "", hint: String = "",
                 id: String = "", enabled: Bool = true) -> [String: Any] {
    ["parent": parent as Any? ?? NSNull(), "type": type, "traits": traits, "label": label, "value": value, "hint": hint, "id": id,
     "enabled": enabled, "selected": false, "focused": false, "frame": frame as Any? ?? NSNull()]
}

private func read(_ rows: [[String: Any]], over: [[String: Any]] = []) throws -> DeviceReplies.Elements {
    let app = row(2, "App", [0, 0, 400, 800], parent: nil)
    let reply: [String: Any] = ["ok": true, "pid": 812, "cut": "", "elements": [app] + rows, "over": over.isEmpty ? [] : [app] + over]
    return try DeviceReplies.elements(JSONSerialization.data(withJSONObject: reply))
}

@Test func receiptsKeepThreeOutcomesApart() {
    func result(_ text: String) -> LinkResult { DeviceReplies.result(Data(text.utf8)) }
    #expect(result(#"{"ok":true,"ms":23,"reconnected":false}"#) == .accepted)
    #expect(result(#"{"ok":false,"invalid":true,"error":"x and y must be within 0...1"}"#) == .refused("x and y must be within 0...1"))
    #expect(result(#"{"ok":false,"error":"touch: closed"}"#) == .uncertain("touch: closed"))
    #expect(result("{") == .uncertain("no receipt"))
    #expect(DeviceReplies.result(nil) == .uncertain("no receipt"))
}

@Test func aSettingsPageBecomesNodes() throws {
    let page = try read([
        row(48, "蓝牙", [20, 60, 100, 30], traits: 1 << 16),
        row(40, "蓝牙", [20, 120, 360, 44], value: "1"),
        row(75, "我的耳机, 未连接", [20, 200, 360, 44], traits: 1),
        row(49, "名称", [20, 300, 360, 44], value: "练习手机", hint: "输入名称"),
        row(50, "密码", [20, 350, 360, 44], value: "secret"),
        row(9, "删除", [20, 400, 360, 44], enabled: false),
        row(1, "", [0, 0, 400, 800]),
        row(75, "屏幕外", [20, 900, 360, 44]),
        row(75, "没有位置", nil),
    ])
    #expect(page.process == 812 && !page.alert)
    #expect(page.nodes.map(\.kind) == [.title, .toggle, .item, .input, .input, .button])
    #expect(page.nodes[1].checked == true)
    #expect(page.nodes[1].box == LinkBox(0.05, 0.15, 0.95, 0.205))
    #expect(page.nodes[3].text == "练习手机" && page.nodes[3].hint == "输入名称" && page.nodes[3].editable)
    #expect(page.nodes[4].secret && page.nodes[4].text.isEmpty)
    #expect(!page.nodes[5].enabled)
    #expect(Set(page.nodes.map(\.ref)).count == page.nodes.count)
}

@Test func anAlertLiesOnTop() throws {
    let page = try read([row(49, "正文", [20, 100, 360, 300])],
                        over: [row(7, "", [50, 300, 300, 200]), row(9, "不允许粘贴", [50, 450, 150, 44], parent: 1), row(9, "允许粘贴", [200, 450, 150, 44], parent: 1)])
    #expect(page.alert)
    let allow = try #require(DeviceReplies.allowPaste(page))
    #expect(allow.x == 0.6875 && abs(allow.y - 0.59) < 0.0001)
    #expect(try DeviceReplies.allowPaste(read([row(9, "允许粘贴", [0, 0, 100, 40])])) == nil, "a button of the app itself is not iOS asking")
}

/// A banner, or our own Live Activity in the Dynamic Island. It covers what is right under it and nothing else.
@Test func whatHangsAtTheTopIsNoDialog() throws {
    let page = try read([row(9, "发送", [300, 700, 80, 40]), row(9, "搜索", [100, 20, 200, 40])],
                        over: [row(1, "", [60, 10, 280, 60]), row(48, "正在做…", [80, 20, 120, 40], parent: 1), row(9, "停止", [220, 20, 100, 40], parent: 1)])
    #expect(!page.alert)
    var screen = LinkScreen(app: "a", appName: "A", windows: page.windows(app: "a"), nodes: page.nodes)
    let send = try #require(page.nodes.first { $0.text == "发送" }), search = try #require(page.nodes.first { $0.text == "搜索" })
    #expect(Hand.find(send, on: screen) != nil)
    #expect(Hand.find(search, on: screen) == nil, "the banner would get this tap")
    let alert = try read([row(9, "发送", [300, 700, 80, 40])], over: [row(9, "允许粘贴", [200, 450, 150, 44])])
    screen = LinkScreen(app: "a", appName: "A", windows: alert.windows(app: "a"), nodes: alert.nodes)
    #expect(Hand.find(send, on: screen) == nil)
}

/// The loop must not call a task done while an app still asks something, and the keys are not part of the page.
@Test func theAppsOwnAlertAndTheKeyboardAreWindowsOfTheirOwn() throws {
    let page = try read([
        row(9, "存储", [300, 60, 80, 40]),
        row(7, "", [50, 300, 300, 200]), row(48, "放弃更改？", [70, 320, 260, 30], parent: 2), row(9, "放弃", [200, 450, 150, 44], parent: 2),
        row(19, "", [0, 500, 400, 300]), row(1, "", [0, 500, 400, 300], parent: 5), row(20, "q", [0, 560, 40, 50], parent: 6),
        row(9, "提交", [20, 700, 360, 44]),
    ])
    let kinds = Dictionary(uniqueKeysWithValues: page.windows(app: "a").map { ($0.id, $0.kind) })
    func kind(_ text: String) -> LinkWindow.Kind? { page.nodes.first { $0.text == text }.flatMap { kinds[$0.window] } }
    #expect(kind("存储") == .app && kind("放弃更改？") == .dialog && kind("放弃") == .dialog && kind("q") == .keyboard)
    #expect(!page.alert, "it is the app that asks, not iOS")

    let keysOnly = try read([row(9, "提交", [20, 560, 360, 44]), row(19, "", [0, 500, 400, 300]), row(20, "空格", [100, 560, 200, 50], parent: 2)])
    let screen = LinkScreen(app: "a", appName: "A", windows: keysOnly.windows(app: "a"), nodes: keysOnly.nodes)
    #expect(Hand.find(keysOnly.nodes[0], on: screen) == nil, "a key would get this tap")
}

/// Two fields that both say "required" while they are empty.
@Test func aFieldKeepsItsLabelBesideItsPlaceholder() throws {
    let page = try read([row(49, "姓", [20, 100, 360, 40], hint: "必填"), row(49, "名", [20, 150, 360, 40], hint: "必填"), row(49, "搜索", [20, 200, 360, 40], hint: "搜索")])
    #expect(page.nodes.map(\.label) == ["姓", "名", ""])
    #expect(page.nodes.map(\.hint) == ["必填", "必填", "搜索"])
}

@Test func aStopIsNotALostConnection() {
    #expect(throws: LinkFault(.stopped, "stopped")) { try DeviceReplies.elements(Data(#"{"ok":false,"reason":"stopped"}"#.utf8)) }
}

@Test func viewsOfOtherProcessesAreMovedToTheirPlace() throws {
    let page = try read([
        row(1, "", [0, 400, 400, 400], traits: 1 << 34),
        row(9, "分享", [10, 10, 100, 40], parent: 1),
        row(1, "", [0, 100, 400, 300], traits: 1 << 34),
        row(58, "网页", [0, 100, 400, 300], parent: 3),
        row(42, "链接", [10, 150, 100, 40], parent: 4),
    ])
    #expect(page.nodes.first { $0.text == "分享" }?.box.top == 410.0 / 800)
    #expect(page.nodes.first { $0.text == "链接" }?.box.top == 150.0 / 800)
}

@Test func aSilentPhoneIsAFault() {
    #expect(throws: LinkFault(.timedOut, "timeout")) { try DeviceReplies.elements(Data(#"{"ok":false,"reason":"timeout"}"#.utf8)) }
    #expect(throws: LinkFault.self) { try DeviceReplies.elements(nil) }
    #expect(throws: LinkFault.self) { try DeviceReplies.elements(Data(#"{"ok":true,"pid":1,"elements":[],"over":[]}"#.utf8)) }
}

@Test func installedAppsGetTheirOtherNames() {
    let apps = DeviceReplies.apps(Data(#"[{"id":"com.apple.Preferences","name":"设置"},{"id":"com.tencent.xin","name":"微信"}]"#.utf8))
    #expect(AppNames.find("Settings", in: apps)?.id == "com.apple.Preferences")
    #expect(DeviceReplies.apps(nil).isEmpty)
}
