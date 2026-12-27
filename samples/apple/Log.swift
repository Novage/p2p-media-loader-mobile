import Foundation

/// Writes the lines of one run to the file that `run.sh` names.
final class Log {
    private let file: FileHandle?
    private let format = DateFormatter()

    init() {
        format.dateFormat = "HH:mm:ss.SSS"
        let path = UserDefaults.standard.string(forKey: "log")
        if let path { FileManager.default.createFile(atPath: path, contents: nil) }
        file = path.flatMap(FileHandle.init(forWritingAtPath:))
    }

    func write(_ line: String) {
        file?.write(Data("\(format.string(from: Date())) \(line)\n".utf8))
    }
}
