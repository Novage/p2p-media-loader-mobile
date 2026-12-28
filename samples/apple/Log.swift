import Foundation

/// Writes the lines of one run to the file that `run.sh` names, or to the console with
/// `-log stdout`: an app on an iPhone cannot write to the files of the Mac. In the
/// background, an iPhone can lose the console: `-log ~/Documents/log.txt`, with the `~` in
/// quotes, writes in the app's own folder.
final class Log {
    private let file: FileHandle?
    private let format = DateFormatter()

    init() {
        format.dateFormat = "HH:mm:ss.SSS"
        let path = UserDefaults.standard.string(forKey: "log")
            .map { NSString(string: $0).expandingTildeInPath }
        if path == "stdout" {
            file = .standardOutput
        } else {
            if let path { FileManager.default.createFile(atPath: path, contents: nil) }
            file = path.flatMap(FileHandle.init(forWritingAtPath:))
        }
    }

    func write(_ line: String) {
        // `write(_:)` ends the app when the console is gone.
        try? file?.write(contentsOf: Data("\(format.string(from: Date())) \(line)\n".utf8))
    }
}
