// swift-tools-version: 6.0
// The parts of the iPhone app that need no Apple framework. They build and are tested on Linux as well:
//   swift test --package-path ios/PhoneKit
import PackageDescription

let package = Package(
    name: "PhoneKit",
    platforms: [.iOS("27.0"), .macOS(.v15)],
    products: [
        .library(name: "PhoneKit", targets: ["PhoneKit"]),
        // Only for the build that links the native library from ios/Native.
        .library(name: "PhoneDevice", targets: ["PhoneDevice", "CPhoneLink"]),
    ],
    targets: [
        .target(name: "PhoneKit"),
        .target(name: "CPhoneLink"),
        .target(name: "PhoneDevice", dependencies: ["PhoneKit", "CPhoneLink"]),
        .testTarget(name: "PhoneKitTests", dependencies: ["PhoneKit"]),
        // Answers in place of the native library, so that DeviceLink can be tested without a phone.
        .target(name: "FakePhoneLibrary", dependencies: ["CPhoneLink"], path: "Tests/FakePhoneLibrary"),
        // The stand-in is global state on purpose; its tests take turns.
        .testTarget(name: "PhoneDeviceTests", dependencies: ["PhoneDevice", "FakePhoneLibrary"], swiftSettings: [.swiftLanguageMode(.v5)]),
    ]
)
