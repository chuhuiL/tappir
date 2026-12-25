import Foundation
import Testing
@testable import PhoneKit

@Test func appsAreFoundByAnyOfTheirNames() {
    let chinese = [LinkApp(id: "com.apple.Preferences", name: "设置"), LinkApp(id: "com.tencent.xin", name: "微信", otherNames: ["WeChat"]),
                   LinkApp(id: "com.apple.mobilesafari", name: "Safari浏览器"), LinkApp(id: "a", name: "备忘"), LinkApp(id: "b", name: "备忘")]
    #expect(AppNames.find("Settings", in: chinese)?.id == "com.apple.Preferences")
    #expect(AppNames.find("設定", in: chinese)?.id == "com.apple.Preferences")
    #expect(AppNames.find("we chat", in: chinese)?.id == "com.tencent.xin")
    #expect(AppNames.find("Ｓafari", in: chinese)?.id == "com.apple.mobilesafari")
    #expect(AppNames.find("备忘", in: chinese) == nil, "two apps share the name")
    #expect(AppNames.find("支付宝", in: chinese) == nil)
    #expect(AppNames.find(" ", in: chinese) == nil)
}

@Test func addressesAreFilledInAndNothingElseGetsThrough() {
    func address(_ name: String, _ values: [String: String]) -> String? {
        guard case .open(let url)? = DirectPages.action(name, values) else { return nil }
        return url.absoluteString
    }
    #expect(address("信息/写短信", ["number": "138 0013 8000", "text": "晚点到&别等?"])
        == "sms:13800138000&body=%E6%99%9A%E7%82%B9%E5%88%B0%26%E5%88%AB%E7%AD%89%3F")
    #expect(address("电话/拨号", ["number": "+86 (21) 1234-5678"]) == "tel:+862112345678")
    #expect(address("电话/拨号", ["number": "*#06#"]) == nil)
    #expect(address("电话/拨号", [:]) == nil)
    #expect(address("浏览器/打开", ["url": "example.com/a?b=1"]) == "https://example.com/a?b=1")
    for bad in ["javascript:alert(1)", "shortcuts://run-shortcut?name=x", "file:///etc/passwd", "https://user:pw@example.com", "", "localhost"] {
        #expect(address("浏览器/打开", ["url": bad]) == nil, "\(bad)")
    }
    #expect(DirectPages.action("剪贴板/复制", ["text": " a "]) == .copy(" a "))
    let sample = ["title": "x", "number": "10086", "text": "x", "query": "x", "url": "a.cn"]
    #expect(DirectPages.all.allSatisfy { DirectPages.action($0.name, sample) != nil }, "every page in the list can be opened")
}

@Test func anEventKeepsItsTimes() throws {
    func event(_ values: [String: String]) -> DirectPages.Event? {
        guard case .event(let event)? = DirectPages.action("日历/新建", values) else { return nil }
        return event
    }
    let concert = try #require(event(["title": "音乐会", "start": "2026-12-31T19:30", "end": "2026-12-31T22:00", "place": "大剧院"]))
    #expect(concert.start?.hour == 19 && concert.start?.minute == 30 && concert.end?.hour == 22 && !concert.allDay && concert.place == "大剧院")
    #expect(event(["title": "放假", "start": "2027-01-01"])?.allDay == true)
    #expect(event(["title": "x", "start": "2027-02-30"]) == nil)
    #expect(event(["title": "x", "start": "明天"]) == nil)
    #expect(event(["title": "x", "end": "2027-01-01"]) == nil, "an end without a start")
    #expect(event([:]) == nil)
}

@Test func blanksAreReadFromOneText() {
    let both = ["谁", "内容"]
    #expect(FillIn.read("谁=妈妈; 内容=到家了", names: both) == ["谁": "妈妈", "内容": "到家了"])
    #expect(FillIn.read("谁＝妈妈\n内容=a=b; c", names: both) == ["谁": "妈妈", "内容": "a=b; c"])
    #expect(FillIn.read(" Who = Mum;text=I'm home", names: ["who", "text"]) == ["who": "Mum", "text": "I'm home"])
    #expect(FillIn.read("到家了", names: both, open: "内容") == ["内容": "到家了"])
    #expect(FillIn.read("到家了", names: ["内容"]) == ["内容": "到家了"], "the only blank, also when it has a usual value")
    #expect(FillIn.read("谁=", names: both) == ["谁": ""])
    #expect(FillIn.read(" ", names: both) == [:])
    #expect(FillIn.read("到家了", names: []) == [:], "nothing to fill in")
}

/// Whatever the owner wrote arrives as it is, or not at all.
@Test func wordsThatOnlyLookLikeBlanksStayWords() {
    let link = "https://example.com/watch?v=1; t=30"
    #expect(FillIn.read(link, names: ["网址"]) == ["网址": link])
    #expect(FillIn.read("内容=第一行\n第二行；2=3", names: ["谁", "内容"]) == ["内容": "第一行\n第二行；2=3"])
    #expect(FillIn.read("今晚七点; 谁=妈妈", names: ["谁", "内容"], open: "内容") == ["谁": "妈妈", "内容": "今晚七点"])
    #expect(FillIn.read("whom=Mum; text=hi", names: ["who", "text"]) == nil, "a misspelt name must not be dropped in silence")
    #expect(FillIn.read("到家了", names: ["谁", "内容"]) == nil, "nobody knows which of the two is meant")
}

@Test func filesSurviveAndStayInTheirFolder() async throws {
    let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: root) }
    let files = FolderFiles(root: root)
    #expect(try await files.read("settings.json") == nil)
    #expect(try await files.names("shortcuts") == [])
    try await files.write("shortcuts/报平安.json", "{\"icon\":\"🏠\"}")
    try await files.write("shortcuts/a.json", "1")
    try await files.write("shortcuts/a.json", "2")
    try await files.write("shortcuts/old/b.json", "3")
    #expect(try await files.names("shortcuts") == ["a.json", "报平安.json"])
    #expect(try await files.read("shortcuts/报平安.json") == "{\"icon\":\"🏠\"}")
    #expect(try await files.read("shortcuts/a.json") == "2")
    try await files.delete("shortcuts/a.json")
    try await files.delete("shortcuts/a.json")
    #expect(try await files.read("shortcuts/a.json") == nil)
    for bad in ["../x", "a/../../x", "/etc/passwd", "", "a//b", ".hidden", "a\\b"] {
        await #expect(throws: FolderFiles.BadName.self, "\(bad)") { try await files.write(bad, "x") }
    }
}

@Test func aDamagedFileIsAnErrorAndNotAnEmptyOne() async throws {
    let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: root) }
    try Data([0xff, 0xfe, 0x00, 0xd8]).write(to: root.appendingPathComponent("a.json"))
    await #expect(throws: (any Error).self) { try await FolderFiles(root: root).read("a.json") }
}

@Test func strokesStayAwayFromTheEdges() {
    for direction in [ScrollDirection.down, .up, .left, .right] {
        for box in [nil, LinkBox(0, 0, 1, 1), LinkBox(0, 0.9, 1, 1), LinkBox(-0.5, 0.2, 0.05, 0.4)] {
            let (from, to) = Hand.stroke(direction, in: box)
            for p in [from, to] { #expect((0.08...0.92).contains(p.x) && (0.08...0.92).contains(p.y)) }
        }
    }
    let (from, to) = Hand.stroke(.down, in: nil)
    #expect(from.y > to.y)
}

/// A finger that hardly moves is a tap, and scrolling is allowed without asking. A strip of buttons at the bottom or a
/// single line of text must not be tapped by it.
@Test func aStrokeInASmallListIsNeverATap() {
    for box in [LinkBox(0, 0.95, 1, 1), LinkBox(0, 0.9, 1, 1), LinkBox(0.1, 0.5, 0.9, 0.52), LinkBox(0, 0, 1, 0.05), LinkBox(0.97, 0, 1, 1), LinkBox(0, 0.4, 0.03, 0.6)] {
        let down = Hand.stroke(.down, in: box), up = Hand.stroke(.up, in: box)
        let right = Hand.stroke(.right, in: box), left = Hand.stroke(.left, in: box)
        #expect(down.0.y - down.1.y > 0.09 && up.1.y - up.0.y > 0.09, "\(box)")
        #expect(right.0.x - right.1.x > 0.09 && left.1.x - left.0.x > 0.09, "\(box)")
        for p in [down.0, down.1, up.0, up.1, right.0, right.1, left.0, left.1] { #expect((0.079...0.921).contains(p.x) && (0.079...0.921).contains(p.y)) }
    }
}

@Test func thePracticePhoneSpeaksBothLanguages() {
    for language in [DemoPhone.Language.zh, .en] {
        for app in DemoPhone.App.allCases {
            var phone = DemoPhone(language: language)
            phone.open(app)
            let texts = phone.screen.nodes.map(\.text).joined()
            let hasChinese = texts.unicodeScalars.contains { (0x4e00...0x9fff).contains($0.value) }
            #expect(hasChinese == (language == .zh), "\(app)")
        }
    }
}

@Test func theOwnerNeverReadsCodes() {
    for kind in LinkFault.Kind.allCases where kind != .notSetUp {
        let fault = LinkFault(kind, "ax-handshake")
        for chinese in [true, false] { #expect(!fault.words(chinese: chinese).contains("ax-")) }
        #expect(fault.words(chinese: true) != fault.words(chinese: false))
    }
    #expect(LinkFault(.notSetUp, "先配对").words(chinese: true) == "先配对")
}
