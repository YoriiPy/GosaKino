import XCTest
@testable import GosaKino

final class GosaKinoTests: XCTestCase {

    func testCatalogContractDecoding() throws {
        // Same JSON shape as Android CatalogRepository / server catalog.
        let json = """
        {"series":[{"id":"s1","title":"Тест","year":2026,"genres":["Драма"],
        "rating":8.5,"description":"Описание","isNew":true,
        "seasons":[{"number":2,"episodes":[
          {"id":"s1e1","number":1,"title":"Первая","durationMin":42,
           "streamUrl":"https://example.com/a.m3u8",
           "downloadUrl":"https://example.com/a.mp4",
           "subtitleUrl":"https://example.com/a.vtt"}]}]}]}
        """
        let decoded = try JSONDecoder().decode(
            CatalogResponse.self, from: Data(json.utf8))
        let series = try XCTUnwrap(decoded.series.first)
        XCTAssertEqual(series.title, "Тест")
        XCTAssertTrue(series.isNew)
        let episode = try XCTUnwrap(series.allEpisodes.first)
        XCTAssertEqual(episode.seasonNumber, 2) // injected from season
        XCTAssertEqual(episode.code, "S2 E1")
        XCTAssertTrue(episode.isHLS)
        XCTAssertEqual(episode.download?.absoluteString, "https://example.com/a.mp4")
    }

    func testProgressFractionAndFinished() {
        var progress = WatchProgress(accountID: UUID(), seriesID: "s",
                                     episodeID: "e", positionSec: 50,
                                     durationSec: 100)
        XCTAssertEqual(progress.fraction, 0.5, accuracy: 0.001)
        XCTAssertTrue(progress.isStarted)
        XCTAssertFalse(progress.isFinished)
        progress.positionSec = 95
        XCTAssertTrue(progress.isFinished)
    }

    func testVTTParser() {
        let vtt = """
        WEBVTT

        00:00:01.000 --> 00:00:03.500
        Привет

        00:01:00.000 --> 00:01:02.000
        Вторая строка
        """
        let cues = VTTParser.parse(vtt)
        XCTAssertEqual(cues.count, 2)
        XCTAssertEqual(cues[0].start, 1, accuracy: 0.001)
        XCTAssertEqual(cues[0].text, "Привет")
        XCTAssertEqual(cues[1].start, 60, accuracy: 0.001)
    }

    @MainActor func testCatalogStartsEmptyNoDemo() {
        // Demo series were removed by the owner: a fresh catalog is empty
        // until the server / bot adds real series.
        XCTAssertTrue(CatalogService().series.isEmpty)
    }

    func testOfflineLimitIsFiveGB() {
        XCTAssertEqual(Limits.offlineLimitBytes, 5 * 1024 * 1024 * 1024)
    }

    func testScheduleFieldsDecoding() throws {
        let json = """
        {"series":[{"id":"s2","title":"Онгоинг","year":2026,"genres":[],
        "rating":8.0,"description":"","isNew":true,"status":"ongoing",
        "nextEpisodeDate":"2026-12-28","airWeekday":1,
        "seasons":[{"number":1,"episodes":[
          {"id":"s2e1","number":1,"title":"Первая","durationMin":24,
           "streamUrl":"https://example.com/a.m3u8",
           "releaseDate":"2026-12-21"}]}]}]}
        """
        let decoded = try JSONDecoder().decode(
            CatalogResponse.self, from: Data(json.utf8))
        let series = try XCTUnwrap(decoded.series.first)
        XCTAssertTrue(series.isOngoing)
        XCTAssertEqual(series.scheduleWeekday, 1)
        XCTAssertNotNil(series.nextDate)
        XCTAssertNotNil(series.allEpisodes.first?.release)
    }

    func testWeekdayMondayFirst() throws {
        // 2026-12-28 is a Monday.
        let date = try XCTUnwrap(CatalogDate.parse("2026-12-28"))
        XCTAssertEqual(CatalogDate.weekdayMondayFirst(date), 1)
        let sunday = try XCTUnwrap(CatalogDate.parse("2027-01-03"))
        XCTAssertEqual(CatalogDate.weekdayMondayFirst(sunday), 7)
    }

    func testProfileStats() {
        let account = UUID()
        let episode = Episode(id: "e1", seasonNumber: 1, number: 1,
                              title: "Первая", streamUrl: "https://example.com/a.m3u8")
        let series = Series(id: "s", title: "Тест", description: "",
                            seasons: [Season(number: 1, episodes: [episode])])
        let progress = [WatchProgress(accountID: account, seriesID: "s",
                                      episodeID: "e1", positionSec: 570,
                                      durationSec: 600)]
        let stats = ProfileStats.compute(progress: progress, catalog: [series],
                                         favoriteCount: 2)
        XCTAssertEqual(stats.finishedEpisodes, 1)
        XCTAssertEqual(stats.watchedMinutes, 9)
        XCTAssertEqual(stats.completedSeries, 1)
        XCTAssertEqual(stats.completion, 1, accuracy: 0.001)
        XCTAssertEqual(stats.favoriteCount, 2)
    }

    func testAccountRoleAdminGate() throws {
        let owner = Account(name: "Владелец", role: "owner")
        XCTAssertTrue(owner.isOwner)
        XCTAssertTrue(owner.isAdmin)
        let viewer = Account(name: "Зритель", role: "viewer")
        XCTAssertFalse(viewer.isAdmin)
        // Old backup/file without role decodes as viewer, never admin.
        let json = #"{"id":"123E4567-E89B-12D3-A456-426614174000","name":"Старый","colorHex":"FF2E88","inviteCode":"","createdAt":0}"#
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        let decoded = try decoder.decode(Account.self, from: Data(json.utf8))
        XCTAssertNil(decoded.role)
        XCTAssertFalse(decoded.isAdmin)
    }

    func testAdminServerBaseNormalization() {
        XCTAssertEqual(AdminService.normalizeBase("https://host/"), "https://host")
        XCTAssertEqual(AdminService.normalizeBase("https://host/api/v1"),
                       "https://host")
        XCTAssertEqual(AdminService.normalizeBase(" https://host/api/v1/ "),
                       "https://host")
        XCTAssertEqual(AdminService.normalizeBase(""), "")
    }

    func testOldBackupWithoutWatchlistImports() throws {
        let json = """
        {"version":1,"exportedAt":"2026-12-26T00:00:00Z","accounts":[],
         "progress":[],"favorites":{},"notifySeries":{}}
        """
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        let backup = try decoder.decode(Backup.self, from: Data(json.utf8))
        XCTAssertNil(backup.watchlist)
    }
}
