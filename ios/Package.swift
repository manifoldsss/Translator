// swift-tools-version: 5.10
import PackageDescription

let package = Package(
    name: "ReaderCore",
    platforms: [.macOS(.v13), .iOS("18.4")],
    targets: [
        .target(name: "ReaderCore", path: "Core"),
        .testTarget(name: "ReaderCoreTests", dependencies: ["ReaderCore"], path: "Tests")
    ]
)
