import Foundation
import AVFoundation
import Combine

/// Offline downloads.
/// - MP4 (downloadUrl): plain URLSession download to Documents/Downloads.
/// - HLS (.m3u8): AVAssetDownloadURLSession, saved as .movpkg, played by
///   AVPlayer from the local package.
/// Hard ceiling: 5 GB total (same as Android). DRM streams cannot be
/// downloaded — AVFoundation will fail and the error is shown as-is.
/// Pause cancels the task; resuming restarts the file (no resume-data in v1).
/// In LiveContainer iOS may kill background downloads — see README.
final class DownloadService: NSObject, ObservableObject {
    @Published private(set) var records: [String: DownloadRecord] = [:] // episodeID -> record

    private var session: AVAssetDownloadURLSession!
    private var plainSession: URLSession!
    private var tasks: [Int: String] = [:] // taskIdentifier -> episodeID

    override init() {
        super.init()
        let config = URLSessionConfiguration.background(
            withIdentifier: "com.gasan.gosakino.downloads")
        config.sessionSendsLaunchEvents = true
        config.isDiscretionary = false
        session = AVAssetDownloadURLSession(configuration: config,
                                            assetDownloadDelegate: self,
                                            delegateQueue: nil)
        let plainConfig = URLSessionConfiguration.background(
            withIdentifier: "com.gasan.gosakino.downloads.plain")
        plainConfig.sessionSendsLaunchEvents = true
        plainSession = URLSession(configuration: plainConfig, delegate: self, delegateQueue: nil)
        loadRecords()
        // Re-attach to tasks that survived an app restart.
        session.getAllTasks { [weak self] existing in
            guard let self else { return }
            for task in existing {
                if let episodeID = task.taskDescription {
                    self.tasks[task.taskIdentifier] = episodeID
                }
            }
        }
    }

    // MARK: Queries

    var usedBytes: Int64 {
        records.values.filter { $0.state == .done }.reduce(0) { $0 + $1.bytes }
    }
    var sortedRecords: [DownloadRecord] {
        records.values.sorted { $0.updatedAt > $1.updatedAt }
    }
    func record(for episodeID: String) -> DownloadRecord? { records[episodeID] }
    func isDownloaded(_ episodeID: String) -> Bool {
        records[episodeID]?.state == .done && localURL(for: episodeID) != nil
    }

    func localURL(for episodeID: String) -> URL? {
        guard let relative = records[episodeID]?.relativePath else { return nil }
        let url = downloadsDir.appendingPathComponent(relative)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    private var downloadsDir: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let dir = docs.appendingPathComponent("Downloads", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    // MARK: Actions

    /// Returns an error string, or nil when the download started.
    @discardableResult
    func start(series: Series, episode: Episode) -> String? {
        if isDownloaded(episode.id) { return nil }
        if records[episode.id]?.state == .downloading { return nil }
        guard let url = episode.download else { return "У серии нет ссылки для скачивания." }
        guard usedBytes < Limits.offlineLimitBytes else {
            return "Лимит офлайна 5 ГБ исчерпан. Удали что-нибудь из загрузок."
        }
        var record = DownloadRecord(
            episodeID: episode.id, seriesID: series.id, seriesTitle: series.title,
            episodeCode: episode.code, episodeTitle: episode.title,
            remoteURL: url.absoluteString, state: .downloading, progress: 0)
        record.updatedAt = Date()
        update(record)

        let task: URLSessionTask
        if url.pathExtension.lowercased() == "m3u8" {
            let asset = AVURLAsset(url: url)
            guard let assetTask = session.makeAssetDownloadTask(
                asset: asset, assetTitle: "\(series.title) \(episode.code)",
                assetArtworkData: nil, options: nil) else {
                fail(episodeID: episode.id, message: "Система не дала создать HLS-загрузку.")
                return "Система не дала создать HLS-загрузку."
            }
            task = assetTask
        } else {
            task = plainSession.downloadTask(with: url)
        }
        task.taskDescription = episode.id
        tasks[task.taskIdentifier] = episode.id
        task.resume()
        return nil
    }

    func pause(episodeID: String) {
        plainSession.getAllTasks { existing in
            for task in existing where task.taskDescription == episodeID { task.cancel() }
        }
        session.getAllTasks { [weak self] existing in
            for task in existing where task.taskDescription == episodeID {
                task.cancel()
            }
            DispatchQueue.main.async {
                guard var record = self?.records[episodeID],
                      record.state == .downloading else { return }
                record.state = .paused
                record.updatedAt = Date()
                self?.update(record)
            }
        }
    }

    func delete(episodeID: String) {
        pause(episodeID: episodeID)
        if let url = localURL(for: episodeID) {
            try? FileManager.default.removeItem(at: url)
        }
        DispatchQueue.main.async { [weak self] in
            self?.records[episodeID] = nil
            self?.saveRecords()
        }
    }

    // MARK: Internal state

    private func update(_ record: DownloadRecord) {
        DispatchQueue.main.async { [weak self] in
            self?.records[record.episodeID] = record
            self?.saveRecords()
        }
    }

    private func fail(episodeID: String, message: String) {
        DispatchQueue.main.async { [weak self] in
            guard var record = self?.records[episodeID] else { return }
            if record.state == .paused { return } // user cancelled on purpose
            record.state = .failed
            record.errorText = message
            record.updatedAt = Date()
            self?.records[episodeID] = record
            self?.saveRecords()
        }
    }

    private func finish(episodeID: String, movedTo relativePath: String) {
        let url = downloadsDir.appendingPathComponent(relativePath)
        let attrs = try? FileManager.default.attributesOfItem(atPath: url.path)
        let bytes = (attrs?[.size] as? NSNumber)?.int64Value ?? 0
        DispatchQueue.main.async { [weak self] in
            guard let self, var record = self.records[episodeID] else { return }
            if self.usedBytes + bytes > Limits.offlineLimitBytes {
                try? FileManager.default.removeItem(at: url)
                record.state = .failed
                record.errorText = "Файл не влез в лимит офлайна 5 ГБ и был удалён."
            } else {
                record.state = .done
                record.progress = 1
                record.relativePath = relativePath
                record.bytes = bytes
                record.errorText = nil
            }
            record.updatedAt = Date()
            self.records[episodeID] = record
            self.saveRecords()
        }
    }

    private var recordsURL: URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory,
                                           in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("gosakino-downloads.json")
    }

    private func loadRecords() {
        guard let data = try? Data(contentsOf: recordsURL),
              let decoded = try? JSONDecoder().decode([DownloadRecord].self, from: data)
        else { return }
        // A download marked active in a previous run may be dead; keep the
        // record but let the user restart it.
        records = Dictionary(uniqueKeysWithValues: decoded.map { record in
            var r = record
            if r.state == .downloading { r.state = .paused }
            return (r.episodeID, r)
        })
    }

    private func saveRecords() {
        if let data = try? JSONEncoder().encode(Array(records.values)) {
            try? data.write(to: recordsURL, options: .atomic)
        }
    }
}

// MARK: - URLSessionDownloadDelegate (MP4)

extension DownloadService: URLSessionDownloadDelegate {
    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                    didWriteData bytesWritten: Int64, totalBytesWritten: Int64,
                    totalBytesExpectedToWrite: Int64) {
        guard let episodeID = downloadTask.taskDescription,
              totalBytesExpectedToWrite > 0 else { return }
        let fraction = Double(totalBytesWritten) / Double(totalBytesExpectedToWrite)
        DispatchQueue.main.async { [weak self] in
            guard var record = self?.records[episodeID],
                  record.state == .downloading else { return }
            record.progress = fraction
            self?.records[episodeID] = record
        }
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                    didFinishDownloadingTo location: URL) {
        guard let episodeID = downloadTask.taskDescription else { return }
        let ext = downloadTask.originalRequest?.url?.pathExtension
        let name = "\(episodeID).\(ext?.isEmpty == false ? ext! : "mp4")"
        let destination = downloadsDir.appendingPathComponent(name)
        try? FileManager.default.removeItem(at: destination)
        do {
            try FileManager.default.moveItem(at: location, to: destination)
            finish(episodeID: episodeID, movedTo: name)
        } catch {
            fail(episodeID: episodeID, message: "Не удалось сохранить файл: \(error.localizedDescription)")
        }
    }
}

// MARK: - AVAssetDownloadDelegate (HLS)

extension DownloadService: AVAssetDownloadDelegate {
    func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask,
                    didLoad timeRange: CMTimeRange,
                    totalTimeRangesLoaded loadedTimeRanges: [NSValue],
                    timeRangeExpectedToLoad: CMTimeRange) {
        guard let episodeID = assetDownloadTask.taskDescription else { return }
        let expected = CMTimeGetSeconds(timeRangeExpectedToLoad.duration)
        guard expected > 0 else { return }
        let loaded = loadedTimeRanges.reduce(0.0) {
            $0 + CMTimeGetSeconds($1.timeRangeValue.duration)
        }
        let fraction = min(loaded / expected, 1)
        DispatchQueue.main.async { [weak self] in
            guard var record = self?.records[episodeID],
                  record.state == .downloading else { return }
            record.progress = fraction
            self?.records[episodeID] = record
        }
    }

    func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask,
                    didFinishDownloadingTo location: URL) {
        guard let episodeID = assetDownloadTask.taskDescription else { return }
        let name = "\(episodeID).movpkg"
        let destination = downloadsDir.appendingPathComponent(name)
        try? FileManager.default.removeItem(at: destination)
        do {
            try FileManager.default.moveItem(at: location, to: destination)
            finish(episodeID: episodeID, movedTo: name)
        } catch {
            fail(episodeID: episodeID, message: "Не удалось сохранить HLS: \(error.localizedDescription)")
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask,
                    didCompleteWithError error: Error?) {
        guard let error, let episodeID = task.taskDescription else { return }
        if (error as NSError).code == NSURLErrorCancelled { return }
        fail(episodeID: episodeID, message: error.localizedDescription)
    }
}
