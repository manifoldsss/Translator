// swift-tools-version: 5.10
import PackageDescription

let package = Package(
    name: "ReaderCore",
    platforms: [.macOS("26.0"), .iOS("27.0")],
    targets: [
        .target(name: "ReaderCore", path: ".",
                exclude: ["App", "Tests", "PlatformTests", "Translator", "Share", "Resources", "Shared/ReaderView.swift",
                          "Shared/ExtensionReader.swift", "Shared/Pronunciation.swift", "Shared/ImageCanvas.swift",
                          "README.md", "Extension.entitlements", "project.yml", "Podfile", "Podfile.lock"],
                sources: ["Core", "Shared"]),
        .testTarget(name: "ReaderCoreTests", dependencies: ["ReaderCore"], path: "Tests")
    ]
)
