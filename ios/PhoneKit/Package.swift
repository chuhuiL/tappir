// swift-tools-version: 6.0
// The parts of the iPhone app that need no Apple framework. They build and are tested on Linux as well:
//   swift test --package-path ios/PhoneKit
import PackageDescription

let package = Package(
    name: "PhoneKit",
    platforms: [.iOS("27.0"), .macOS(.v15)],
    products: [.library(name: "PhoneKit", targets: ["PhoneKit"])],
    targets: [
        .target(name: "PhoneKit"),
        .testTarget(name: "PhoneKitTests", dependencies: ["PhoneKit"]),
    ]
)
