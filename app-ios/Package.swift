// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

// swift-tools-version: 5.9
import PackageDescription

#if os(Linux)
let products: [Product] = [
    .library(name: "EbcNetworking", targets: ["EbcNetworking"])
]
let targets: [Target] = [
    .target(
        name: "EbcNetworking",
        path: "src",
        exclude: ["ContentView.swift", "EvolutionBankApp.swift"],
        sources: ["EbcAPI.swift"]
    ),
    .testTarget(
        name: "EvolutionBankTests",
        dependencies: ["EbcNetworking"],
        path: "Tests"
    )
]
#else
let products: [Product] = [
    .executable(name: "EvolutionBank", targets: ["EvolutionBank"])
]
let targets: [Target] = [
    .executableTarget(
        name: "EvolutionBank",
        path: "src"
    ),
    .testTarget(
        name: "EvolutionBankTests",
        dependencies: ["EvolutionBank"],
        path: "Tests"
    )
]
#endif

let package = Package(
    name: "EvolutionBank",
    platforms: [.iOS(.v17), .macOS(.v13)],
    products: products,
    targets: targets
)
