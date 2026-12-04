// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "EvolutionBank",
    platforms: [.iOS(.v17), .macOS(.v13)],
    products: [
        .executable(name: "EvolutionBank", targets: ["EvolutionBank"])
    ],
    targets: [
        .executableTarget(
            name: "EvolutionBank",
            path: "src"
        )
    ]
)
