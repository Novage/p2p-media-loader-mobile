// Compares the layer with Kotlin's API: a class, a field or an event that is new in Kotlin must
// come to the layer too, or into one of the lists here. And each public declaration has a comment.
import Foundation

/// Kotlin's classes that an app in Swift does not get.
private let hiddenClasses: Set<String> = [
    // The low-level API, for an app that loads its segments itself.
    "Core", "CoreRequestError", "ProcessedManifest", "ProcessedStream", "SegmentResponse",
    // The local server serves HLS only.
    "DashSegmentMarkers",
    // The layer has other forms of these.
    "AVPlayerAdapter", "DynamicProxyP2PEngineConfig", "P2pMediaLoader", "ProxyP2PEngineConfig",
    // For the layer itself.
    "AnyEventListener", "SwiftResult",
]
private let hiddenMembers: Set<String> = [
    "SegmentFilterContext.dash",
    // It has no effect in a change.
    "DynamicCoreConfig.trackerClientVersionPrefix",
    // `on` and `EventListener.cancel`.
    "ProxyP2PEngine.addEventListener", "ProxyP2PEngine.removeEventListener",
]
private let otherNames = [
    "Stream": "P2PStream",
    "HttpRequestSetupContext.segmentUrl": "HttpRequestSetupContext.segmentURL",
    "ProxyStream.localUrl": "ProxyStream.localURL",
]

func nothingIsForgotten() throws {
    let header = try String(contentsOfFile: CommandLine.arguments[1], encoding: .utf8)
    let graph = try JSONDecoder().decode(
        SymbolGraph.self, from: Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[2])))

    var swift: [String: String] = [:]  // The kind of each declaration, by its name.
    for symbol in graph.symbols {
        let name = symbol.pathComponents.map { String($0.prefix { $0 != "(" }) }
            .joined(separator: ".")
        swift[name] = symbol.kind.identifier
        // What the compiler made has no place in the source.
        check(symbol.location == nil || symbol.docComment != nil, "\(name) has a comment")
    }

    let kotlin = kotlinNames(header)
    check(kotlin.count > 150, "\(kotlin.count) names of Kotlin")
    for name in kotlin where !hiddenMembers.contains(name) {
        let type = String(name.prefix { $0 != "." })
        if hiddenClasses.contains(type) { continue }
        let member = name.dropFirst(type.count)
        let own = otherNames[name] ?? (otherNames[type] ?? type) + member
        // A function of the app is a type of its own, with no members.
        if swift[own.prefix { $0 != "." }.description] == "swift.typealias" { continue }
        check(swift[own] != nil, "the layer in Swift has \(own)")
    }
}

/// `Class` and `Class.member` for each class of the library, from the Objective-C header.
private func kotlinNames(_ header: String) -> Set<String> {
    var names: Set<String> = []
    var type = ""
    for line in header.split(separator: "\n") {
        if line.hasPrefix("@interface ") || line.hasPrefix("@protocol ") {
            let name = line.split(separator: " ")[1].prefix { $0.isLetter || $0.isNumber }
            type = String(name.dropFirst("PPMLK".count))
            // The classes of Kotlin itself, and the functions of a file.
            let isOther =
                !name.hasPrefix("PPMLK") || line.hasSuffix(";") || type.hasPrefix("Kotlin")
                || type.hasSuffix("Kt") || type == "Base" || line.contains(": PPMLKNumber")
                || line.contains(": NS")
            if isOther { type = "" }
            if type.hasPrefix("CoreEventOn") {
                let event = type.dropFirst("CoreEventOn".count)
                names.insert("CoreEvent." + event.prefix(1).lowercased() + event.dropFirst())
                type = ""
            }
            if !type.isEmpty { names.insert(type) }
            continue
        }
        guard !type.isEmpty, line.hasPrefix("@property") || line.hasPrefix("- "),
            let start = line.range(of: "swift_name(\"")
        else { continue }
        let member = String(line[start.upperBound...].prefix { $0.isLetter || $0.isNumber })
        // What Kotlin adds to its classes.
        if ["init", "doCopy", "isEqual", "hash", "description", "entries"].contains(member) {
            continue
        }
        names.insert("\(type).\(member)")
    }
    return names
}

private struct SymbolGraph: Decodable {
    let symbols: [Symbol]

    struct Symbol: Decodable {
        let pathComponents: [String]
        let kind: Kind
        let location: Location?
        let docComment: Comment?
    }
    struct Kind: Decodable { let identifier: String }
    struct Location: Decodable {}
    struct Comment: Decodable {}
}
