// Unit/integration tests for Серии core (no network, temp SQLite file).
#include <cstdio>
#include <cstdlib>
#include <string>

#include "../src/smart.hpp"
#include "../src/store.hpp"

using namespace serii;
static int g_pass = 0, g_fail = 0;
#define CHECK(cond, name)                                     \
  do {                                                        \
    if (cond) { g_pass++; std::printf("ok   %s\n", name); }   \
    else { g_fail++; std::printf("FAIL %s (line %d)\n", name, __LINE__); } \
  } while (0)

int main() {
  // ---- SxxExx parsing rules ----
  auto p1 = parseEpisodeName("Dark.Matter.S02E05.1080p.WEB-DL.mkv");
  CHECK(p1.ok && p1.season == 2 && p1.episode == 5 && p1.quality == "1080p" &&
            p1.title == "Dark Matter",
        "parse S02E05 + quality + title");
  auto p2 = parseEpisodeName("show s2e5 720p sub.mp4");
  CHECK(p2.ok && p2.season == 2 && p2.episode == 5 && p2.quality == "720p" && p2.voiceHint == "sub",
        "parse s2e5 lowercase");
  auto p3 = parseEpisodeName("Show 2x05.mkv");
  CHECK(p3.ok && p3.season == 2 && p3.episode == 5, "parse 2x05");
  auto p4 = parseEpisodeName("Show Season 2 Episode 5.mkv");
  CHECK(p4.ok && p4.season == 2 && p4.episode == 5, "parse Season/Episode words");
  auto p5 = parseEpisodeName("Шоу Сезон 2 Серия 5.mkv");
  CHECK(p5.ok && p5.season == 2 && p5.episode == 5, "parse Сезон/Серия");
  auto p6 = parseEpisodeName("Show.S02E05-E06.2160p.mkv");
  CHECK(p6.ok && p6.episode == 5 && p6.episodeEnd == 6 && p6.quality == "2160p",
        "parse S02E05-E06 range + 4K");
  auto p7 = parseEpisodeName("random movie 2024.mkv");
  CHECK(!p7.ok, "parse rejects non-episode");
  auto p8 = parseEpisodeName("Show.S02.E05.mkv");
  CHECK(p8.ok && p8.season == 2 && p8.episode == 5, "parse S02.E05");
  CHECK(extractFirstUrl("Название S01E01 https://example.invalid/v.mp4.") ==
            "https://example.invalid/v.mp4",
        "extract url strips trailing dot");
  CHECK(extractFirstUrl("нет ссылки S01E01").empty(), "extract url: none");
  CHECK(extractFirstUrl("https://").empty(), "extract url: scheme only rejected");

  // ---- quiet hours 23-09 (tz +03:00) ----
  const int tz = 180;
  int64_t base = 1767225600;  // 2026-01-01T00:00:00Z -> 03:00 local, quiet
  CHECK(isQuietHour(localHour(base, tz)), "03:00 local is quiet");
  CHECK(nextNonQuiet(base, tz) > base, "quiet defers to 09:00");
  CHECK(localHour(nextNonQuiet(base, tz), tz) == 9, "deferred exactly to 09:00 local");
  int64_t noon = base + 9 * 3600;  // 12:00 local
  CHECK(nextNonQuiet(noon, tz) == noon, "noon not deferred");
  int64_t late = base + 20 * 3600 + 1800;  // 23:30 local
  CHECK(localHour(late, tz) == 23 && localHour(nextNonQuiet(late, tz), tz) == 9 &&
            nextNonQuiet(late, tz) > late + 8 * 3600,
        "23:30 defers to next day 09:00");

  // ---- JSON roundtrip ----
  auto j = Json::parse(R"({"a":[1,2.5,"x\n"],"b":{"c":true},"u":"Шоу"})");
  CHECK(j && j->find("a")->arr.size() == 3 && j->find("b")->getBool("c"), "json parse");
  CHECK(j && Json::parse(j->dump()).has_value(), "json dump/parse roundtrip");
  CHECK(!Json::parse("{bad").has_value(), "json rejects garbage");

  // ---- store: accounts / invites / sessions ----
  std::string dbPath = "/tmp/serii-test-" + randomHex(4) + ".db";
  Store store(dbPath, tz);
  int64_t t0 = noon;
  Res boot = store.bootstrap("owner", "owner-pass-1", "Владелец", t0);
  CHECK(boot.status == 201 && boot.body.getStr("role") == "owner", "bootstrap owner");
  CHECK(store.bootstrap("second", "second-pass-1", "", t0).status == 409, "bootstrap only once");
  Res loginBad = store.login("owner", "wrong-pass", "dev1", "Phone", t0);
  CHECK(loginBad.status == 401, "login rejects bad password");
  Res login = store.login("owner", "owner-pass-1", "dev1", "Phone", t0);
  CHECK(login.status == 200 && !login.body.getStr("token").empty(), "login owner");
  auto owner = store.auth(login.body.getStr("token"), t0);
  CHECK(owner && owner->isOwner(), "auth by token");

  Res inv = store.createInvite(*owner, t0);
  std::string code = inv.body.getStr("invite_code");
  CHECK(inv.status == 201 && code.size() == 12, "invite code created");
  Res reg = store.registerWithInvite(code, "viewer1", "viewer-pass-1", "Зритель", t0 + 3600);
  CHECK(reg.status == 201 && reg.body.getStr("role") == "viewer", "register via invite");
  CHECK(store.registerWithInvite(code, "viewer2", "viewer-pass-1", "", t0).status == 409,
        "invite is single-use");
  Res inv2 = store.createInvite(*owner, t0);
  CHECK(store.registerWithInvite(inv2.body.getStr("invite_code"), "late", "late-pass-123", "",
                                 t0 + 25 * 3600)
                .status == 410,
        "invite expires after 24h");

  // devices: max 3
  CHECK(store.login("viewer1", "viewer-pass-1", "phone", "", t0).status == 200, "device 1");
  CHECK(store.login("viewer1", "viewer-pass-1", "tablet", "", t0).status == 200, "device 2");
  Res third = store.login("viewer1", "viewer-pass-1", "tv", "", t0);
  CHECK(third.status == 200, "device 3");
  CHECK(store.login("viewer1", "viewer-pass-1", "laptop", "", t0).status == 409,
        "4th device rejected");
  CHECK(store.login("viewer1", "viewer-pass-1", "phone", "", t0).status == 200,
        "same device re-login ok");
  auto viewer = store.auth(third.body.getStr("token"), t0);
  CHECK(viewer && viewer->role == "viewer", "viewer auth");

  // accounts cap = 5 (owner + viewer1 + 3 more), then invite refused
  for (int i = 2; i <= 4; i++) {
    Res iv = store.createInvite(*owner, t0);
    Res rr = store.registerWithInvite(iv.body.getStr("invite_code"),
                                      "viewer" + std::to_string(i), "viewer-pass-1", "", t0);
    CHECK(rr.status == 201, "fill accounts up to 5");
  }
  CHECK(store.createInvite(*owner, t0).status == 409, "6th account refused at invite");

  // roles: disable viewer1 -> sessions die; last owner protected
  CHECK(store.setRole(*owner, viewer->id, "disabled").status == 200, "disable viewer");
  CHECK(!store.auth(third.body.getStr("token"), t0).has_value(), "disabled session revoked");
  CHECK(store.login("viewer1", "viewer-pass-1", "phone", "", t0).status == 403,
        "disabled cannot login");
  CHECK(store.setRole(*owner, owner->id, "viewer").status == 409, "last owner protected");
  CHECK(store.setRole(*viewer, owner->id, "disabled").status == 403, "viewer cannot set roles");
  store.setRole(*owner, viewer->id, "viewer");
  Res vlogin = store.login("viewer1", "viewer-pass-1", "phone", "", t0);
  viewer = store.auth(vlogin.body.getStr("token"), t0);

  // ---- catalog + ingest by name ----
  Res ing = store.ingestByName(
      *owner, Json::object({{"name", Json("Dark.Matter.S01E01.1080p.mkv")},
                            {"source_url", Json("https://example.invalid/dm-s01e01.mp4")},
                            {"voice", Json("дубляж")}, {"duration_sec", Json((int64_t)2400)}}),
      t0);
  CHECK(ing.status == 201 && ing.body.getInt("season") == 1 && ing.body.getInt("episode") == 1,
        "ingest by filename");
  int64_t showId = ing.body.getInt("show_id");
  int64_t ep1 = ing.body.getInt("episode_id");
  auto addEp = [&](int season, int ep) {
    Json in = Json::object();
    in.obj["name"] = Json("Dark Matter S0" + std::to_string(season) + "E0" + std::to_string(ep) +
                          ".720p.mkv");
    in.obj["source_url"] = Json("https://example.invalid/dm.mp4");
    in.obj["duration_sec"] = Json((int64_t)2400);
    return store.ingestByName(*owner, in, t0);
  };
  int64_t ep2 = addEp(1, 2).body.getInt("episode_id");
  int64_t ep4 = addEp(1, 4).body.getInt("episode_id");  // hole: no E03
  CHECK(store.ingestByName(*viewer, Json::object({{"name", Json("X.S01E01.mkv")},
                                                  {"source_url", Json("https://e.invalid/x")}}))
                .status == 403,
        "viewer cannot ingest");
  Res show = store.getShow(showId);
  CHECK(show.status == 200 && show.body.find("seasons")->arr.size() == 1, "show tree");
  // variant source_url must not leak in public tree
  std::string treeDump = show.body.dump();
  CHECK(treeDump.find("example.invalid") == std::string::npos, "source_url hidden from viewers");

  // telegram reserve variant on ep1
  Res tg = store.ingestTelegramFile(
      Json::object({{"file_id", Json("FAKE_FILE_ID_FOR_TEST")},
                    {"file_name", Json("Dark.Matter.S01E01.720p.mkv")},
                    {"caption", Json("")}, {"file_size", Json((int64_t)123456)},
                    {"chat_id", Json((int64_t)-100123)}, {"message_id", Json((int64_t)42)},
                    {"from_reserve_channel", Json(true)}, {"is_reserve", Json(true)}}),
      t0);
  CHECK(tg.status == 201, "telegram file_id ingest as reserve");
  auto reserve = store.reserveVariantFor(ep1, -1);
  CHECK(reserve && reserve->sourceType == "telegram" &&
            reserve->telegramFileId == "FAKE_FILE_ID_FOR_TEST" && reserve->isReserve,
        "reserve variant stored by file_id");

  // ---- progress / 90% / continue / next with hole ----
  Res pr1 = store.saveProgress(*viewer,
                               Json::object({{"episode_id", Json(ep1)},
                                             {"position_sec", Json(1200.0)},
                                             {"duration_sec", Json(2400.0)}}),
                               t0);
  CHECK(pr1.status == 200 && !pr1.body.getBool("watched"), "50% not watched");
  Res cont = store.continueWatching(*viewer);
  CHECK(cont.body.find("continue")->arr.size() == 1, "continue lists unfinished");
  Res pr2 = store.saveProgress(*viewer,
                               Json::object({{"episode_id", Json(ep1)},
                                             {"position_sec", Json(2160.0)},  // exactly 90%
                                             {"duration_sec", Json(2400.0)}}),
                               t0 + 10);
  CHECK(pr2.body.getBool("watched"), "90% = watched");
  CHECK(pr2.body.find("next")->getInt("episode_id") == ep2 &&
            pr2.body.getStr("next_reason") == "ok",
        "next is episode+1");
  CHECK(store.continueWatching(*viewer).body.find("continue")->arr.empty(),
        "watched leaves continue");
  Res prHole = store.saveProgress(*viewer,
                                  Json::object({{"episode_id", Json(ep2)},
                                                {"position_sec", Json(2400.0)},
                                                {"duration_sec", Json(2400.0)}}),
                                  t0 + 20);
  CHECK(prHole.body.getStr("next_reason") == "hole" && prHole.body.find("next")->type == Json::Type::Null,
        "hole (no E03) stops, does not jump to E04");
  Res prEnd = store.saveProgress(*viewer,
                                 Json::object({{"episode_id", Json(ep4)},
                                               {"position_sec", Json(2400.0)},
                                               {"duration_sec", Json(2400.0)}}),
                                 t0 + 30);
  CHECK(prEnd.body.getStr("next_reason") == "end", "last episode = end");

  // ---- favorites / later / history ----
  CHECK(store.toggleList(*viewer, "favorites", showId, t0).body.getBool("in_list"), "favorite add");
  CHECK(store.getList(*viewer, "favorites").body.find("favorites")->arr.size() == 1, "favorite list");
  CHECK(!store.toggleList(*viewer, "favorites", showId, t0).body.getBool("in_list"),
        "favorite toggle off");
  store.toggleList(*viewer, "later", showId, t0);
  CHECK(store.getList(*viewer, "later").body.find("later")->arr.size() == 1, "later list");
  Res hist = store.history(*viewer);
  CHECK(hist.body.find("history")->arr.size() >= 3, "history recorded from progress");

  // ---- notifications: max 5/day + quiet deferral ----
  for (int i = 0; i < 5; i++)
    CHECK(store.enqueueNotification(viewer->id, "info", "n" + std::to_string(i), "", noon).status == 201,
          "notification queued");
  CHECK(store.enqueueNotification(viewer->id, "info", "sixth", "", noon).status == 429,
        "6th notification in a day refused");
  Res quietN = store.enqueueNotification(owner->id, "info", "night", "", late);
  CHECK(quietN.status == 201 && quietN.body.getBool("deferred_quiet_hours"),
        "quiet-hours notification deferred");
  CHECK(store.listNotifications(*owner, late).body.find("notifications")->arr.empty(),
        "deferred not visible during quiet hours");
  CHECK(store.listNotifications(*owner, nextNonQuiet(late, tz) + 1)
                .body.find("notifications")->arr.size() == 1,
        "visible after 09:00");

  // ---- offline manifest ----
  Res man = store.offlineManifest(*viewer, ep1, 0);
  CHECK(man.status == 200 && man.body.getStr("code") == "S01E01" &&
            man.body.getBool("range_supported") && !man.body.getBool("server_stores_video"),
        "offline manifest");
  CHECK(man.body.getStr("file_name").find("S01E01") != std::string::npos, "manifest filename");

  // ---- telegram link code ----
  Res lc = store.createTelegramLinkCode(*viewer, t0);
  Res linked = store.linkTelegramByCode(lc.body.getStr("link_code"), 555001, t0 + 60);
  CHECK(linked.status == 200 && store.userByTelegram(555001).has_value(), "telegram link by code");

  // ---- backup export/import roundtrip ----
  Json backup = store.backupExport();
  CHECK(backup.getStr("app") == "serii" && backup.find("shows")->arr.size() == 1,
        "backup export");
  CHECK(backup.dump().find("token_hash") == std::string::npos, "backup has no session tokens");
  Res imp = store.backupImport(*owner, backup);
  CHECK(imp.status == 200, "backup import roundtrip");
  CHECK(store.listShows("").body.find("shows")->arr.size() == 1, "catalog survives import");
  CHECK(store.login("owner", "owner-pass-1", "dev1", "", t0).status == 200,
        "owner can login after import");

  // ---- GosaKino admin: telegram admin id gate + owner layout ----
  // (after backup import sessions were revoked: log in again)
  Res ologin = store.login("owner", "owner-pass-1", "dev1", "", t0);
  owner = store.auth(ologin.body.getStr("token"), t0);
  Res vlogin2 = store.login("viewer1", "viewer-pass-1", "phone", "", t0);
  viewer = store.auth(vlogin2.body.getStr("token"), t0);
  CHECK(owner && viewer, "re-login after backup import");
  CHECK(store.me(*owner).body.getBool("is_owner") &&
            store.me(*owner).body.getBool("is_admin"),
        "me: owner is_admin");
  CHECK(!store.me(*viewer).body.getBool("is_owner") &&
            !store.me(*viewer).body.getBool("is_admin"),
        "me: viewer is not admin");

  const int64_t kAdminTg = 777001;
  store.setTelegramAdminId(kAdminTg);
  CHECK(store.isTelegramAdmin(kAdminTg), "admin telegram id accepted");
  CHECK(!store.isTelegramAdmin(777002), "other telegram id refused");
  CHECK(!store.isTelegramAdmin(0), "zero telegram id refused");
  CHECK(!store.isTelegramAdmin(555001), "linked viewer is not admin");

  int64_t showsBefore = (int64_t)store.listShows("").body.find("shows")->arr.size();
  Res deniedFile = store.ingestTelegramFile(
      Json::object({{"file_id", Json("EVIL_FILE_ID")},
                    {"file_name", Json("Evil.Show.S01E01.1080p.mkv")},
                    {"sender_telegram_id", Json((int64_t)777002)},
                    {"is_reserve", Json(false)}}),
      t0);
  CHECK(deniedFile.status == 403 && deniedFile.body.getStr("error") == "admin_only",
        "non-admin file upload refused 403");
  CHECK((int64_t)store.listShows("").body.find("shows")->arr.size() == showsBefore,
        "refused upload wrote nothing");
  CHECK(store.ingestTelegramFile(
            Json::object({{"file_id", Json("EVIL2")},
                          {"file_name", Json("Evil.Show.S01E02.mkv")}}),
            t0)
                .status == 403,
        "upload without sender id refused");

  Res adminFile = store.ingestTelegramFile(
      Json::object({{"file_id", Json("ADMIN_FILE_ID_1")},
                    {"file_name", Json("Admin.Show.S01E01.1080p.mkv")},
                    {"caption", Json("")}, {"file_size", Json((int64_t)999)},
                    {"sender_telegram_id", Json(kAdminTg)},
                    {"is_reserve", Json(false)}}),
      t0);
  CHECK(adminFile.status == 201 && adminFile.body.getInt("season") == 1,
        "admin file upload into catalog by file_id");
  int64_t adminShowId = adminFile.body.getInt("show_id");
  CHECK(store.getShow(adminShowId, true).body.dump().find("ADMIN_FILE_ID_1") !=
            std::string::npos,
        "owner tree shows telegram file_id");
  CHECK(store.getShow(adminShowId, false).body.dump().find("ADMIN_FILE_ID_1") ==
            std::string::npos,
        "viewer tree hides telegram file_id");

  CHECK(store.ingestTelegramLink(
            Json::object(
                {{"text", Json("Admin Show S01E02 https://example.invalid/e2.mp4")},
                 {"sender_telegram_id", Json((int64_t)777002)}}),
            t0)
                .status == 403,
        "non-admin link upload refused 403");
  Res adminLink = store.ingestTelegramLink(
      Json::object(
          {{"text", Json("Admin Show S01E02 720p https://example.invalid/e2.mp4")},
           {"sender_telegram_id", Json(kAdminTg)}}),
      t0);
  CHECK(adminLink.status == 201 && adminLink.body.getInt("episode") == 2,
        "admin link upload into catalog");
  CHECK(store.ingestTelegramLink(
            Json::object({{"text", Json("Admin Show https://example.invalid/x.mp4")},
                          {"sender_telegram_id", Json(kAdminTg)}}),
            t0)
                .status == 422,
        "admin link without SxxExx rejected");
  CHECK(store.ingestTelegramLink(
            Json::object({{"text", Json("Admin Show S01E03 ftp://example.invalid/x")},
                          {"sender_telegram_id", Json(kAdminTg)}}),
            t0)
                .status == 400,
        "admin link with non-http url rejected");
  CHECK(store.ingestTelegramFile(
            Json::object({{"file_id", Json("RESERVE_FILE_ID_2")},
                          {"file_name", Json("Admin.Show.S01E01.720p.mkv")},
                          {"from_reserve_channel", Json(true)},
                          {"is_reserve", Json(true)}}),
            t0)
                .status == 201,
        "reserve channel ingest still works");

  CHECK(store.adminOverview(*viewer).status == 403, "viewer admin overview 403");
  Res overview = store.adminOverview(*owner);
  CHECK(overview.status == 200 && overview.body.getBool("telegram_admin_configured") &&
            overview.body.getStr("name") == "GosaKino",
        "owner admin overview");
  CHECK(overview.body.dump().find("777001") == std::string::npos,
        "overview does not echo admin telegram id");

  auto layoutJson = [] {
    Json ep1 = Json::object();
    ep1.obj["episode_number"] = Json((int64_t)1);
    ep1.obj["title"] = Json("Пилот");
    ep1.obj["duration_min"] = Json((int64_t)42);
    ep1.obj["source_url"] = Json("https://example.invalid/layout-s01e01.mp4");
    ep1.obj["quality"] = Json("1080p");
    Json ep2 = Json::object();
    ep2.obj["episode_number"] = Json((int64_t)2);
    ep2.obj["title"] = Json("Вторая");
    Json var = Json::object();
    var.obj["telegram_file_id"] = Json("LAYOUT_FILE_ID");
    var.obj["quality"] = Json("720p");
    Json vars = Json::array(); vars.arr.push_back(var);
    ep2.obj["variants"] = vars;
    Json eps = Json::array(); eps.arr.push_back(ep1); eps.arr.push_back(ep2);
    Json season = Json::object();
    season.obj["season_number"] = Json((int64_t)1);
    season.obj["title"] = Json("Первый сезон");
    season.obj["episodes"] = eps;
    Json seasons = Json::array(); seasons.arr.push_back(season);
    Json genres = Json::array();
    genres.arr.push_back(Json("Драма")); genres.arr.push_back(Json("Триллер"));
    Json in = Json::object();
    in.obj["title"] = Json("Макетный сериал");
    in.obj["description"] = Json("Описание сериала для админ-макета GosaKino.");
    in.obj["poster_url"] = Json("https://example.invalid/poster.jpg");
    in.obj["backdrop_url"] = Json("https://example.invalid/backdrop.jpg");
    in.obj["year"] = Json((int64_t)2026);
    in.obj["rating"] = Json(8.7);
    in.obj["genres"] = genres;
    in.obj["kind"] = Json("series");
    in.obj["status"] = Json("ongoing");
    in.obj["seasons"] = seasons;
    return in;
  };
  CHECK(store.upsertShowLayout(*viewer, 0, layoutJson(), t0).status == 403,
        "viewer cannot save series layout");
  Res layout = store.upsertShowLayout(*owner, 0, layoutJson(), t0);
  CHECK(layout.status == 201 && layout.body.getStr("title") == "Макетный сериал",
        "owner saves series layout");
  CHECK(layout.body.getStr("description").find("GosaKino") != std::string::npos &&
            layout.body.getStr("poster_url").find("poster.jpg") != std::string::npos &&
            layout.body.getStr("backdrop_url").find("backdrop.jpg") != std::string::npos,
        "layout description + poster + backdrop stored");
  CHECK(layout.body.find("genres")->arr.size() == 2 &&
            layout.body.getNum("rating") > 8.6 && layout.body.getInt("year") == 2026,
        "layout genres/rating/year stored");
  const Json* layoutSeasons = layout.body.find("seasons");
  CHECK(layoutSeasons && layoutSeasons->arr.size() == 1 &&
            layoutSeasons->arr[0].find("episodes")->arr.size() == 2,
        "layout seasons/episodes stored");
  CHECK(layout.body.dump().find("LAYOUT_FILE_ID") != std::string::npos &&
            layout.body.dump().find("layout-s01e01") != std::string::npos,
        "layout variants: file_id and url stored");
  int64_t layoutShowId = layout.body.getInt("id");
  CHECK(store.getShow(layoutShowId, false).body.dump().find("LAYOUT_FILE_ID") ==
            std::string::npos,
        "layout file_id hidden from viewers");

  Json upd = layoutJson();
  upd.obj["description"] = Json("Обновлённое описание.");
  Json ep3 = Json::object();
  ep3.obj["episode_number"] = Json((int64_t)3);
  ep3.obj["title"] = Json("Третья");
  upd.obj["seasons"].arr[0].obj["episodes"].arr.push_back(ep3);
  Res layoutUpd = store.upsertShowLayout(*owner, layoutShowId, upd, t0);
  CHECK(layoutUpd.status == 201 &&
            layoutUpd.body.getStr("description") == "Обновлённое описание." &&
            layoutUpd.body.find("seasons")->arr[0].find("episodes")->arr.size() == 3,
        "owner updates series layout in place");

  int64_t showsMid = (int64_t)store.listShows("").body.find("shows")->arr.size();
  Json bad = layoutJson();
  bad.obj["title"] = Json("Битый макет");
  bad.obj["seasons"].arr[0].obj["episodes"].arr[0].obj["source_url"] =
      Json("not-a-url");
  CHECK(store.upsertShowLayout(*owner, 0, bad, t0).status == 400,
        "layout with bad source_url rejected");
  CHECK((int64_t)store.listShows("").body.find("shows")->arr.size() == showsMid,
        "rejected layout wrote nothing");

  // GosaKino schedule shared with the video bot (gk_schedule).
  Json schedIn = Json::object();
  schedIn.obj["title"] = Json("Макетный сериал");
  schedIn.obj["season"] = Json((int64_t)1);
  schedIn.obj["episode"] = Json((int64_t)4);
  schedIn.obj["air_at"] = Json(t0 + 86400);
  CHECK(store.scheduleAdd(*viewer, schedIn, t0).status == 403,
        "viewer cannot add schedule");
  Res sched = store.scheduleAdd(*owner, schedIn, t0);
  CHECK(sched.status == 201, "owner adds schedule entry");
  Res schedList = store.scheduleList(t0);
  CHECK(schedList.body.dump().find("Макетный сериал") != std::string::npos,
        "schedule list shows entry");
  CHECK(store.stats().getInt("scheduled") >= 1 &&
            store.stats().find("catalog_items") != nullptr,
        "stats include shared GosaKino tables");
  CHECK(store.scheduleDelete(*viewer, sched.body.getInt("id")).status == 403,
        "viewer cannot delete schedule");
  CHECK(store.scheduleDelete(*owner, sched.body.getInt("id")).status == 200,
        "owner deletes schedule entry");

  // ---- smart brain: parsing (rules+statistics, no LLM) ----
  {
    auto sp = smart::parseTitle(
        "Dark.Matter.S02E05.The.Red.Door.1080p.WEB-DL.[LostFilm].mkv");
    CHECK(sp.ok && sp.title == "Dark Matter" && sp.season == 2 && sp.episode == 5,
          "smart parse SxxExx title");
    CHECK(sp.episodeTitle == "The Red Door" && sp.voiceStudio == "LostFilm" &&
              sp.quality == "1080p" && sp.source == "WEB-DL" && sp.confidence >= 90 &&
              !sp.needsReview,
          "smart parse episode title/studio/quality/source");
    auto ru = smart::parseTitle("Тёмная материя 2 сезон 5 серия 720p дубляж");
    CHECK(ru.ok && ru.season == 2 && ru.episode == 5 && ru.title == "Тёмная материя" &&
              ru.voiceHint == "dub",
          "smart parse RU season/episode words");
    auto ru2 = smart::parseTitle("Шоу Сезон 3, Серия 7");
    CHECK(ru2.ok && ru2.season == 3 && ru2.episode == 7, "smart parse Сезон N Серия M");
    auto range = smart::parseTitle("Шоу серии 5-6");
    CHECK(range.ok && range.episode == 5 && range.episodeEnd == 6 && range.needsReview,
          "smart parse episode range, honestly needs review");
    auto anime = smart::parseTitle("Ван Пис - 105 [1080p]");
    CHECK(anime.ok && anime.episode == 105 && anime.confidence < 70 && anime.needsReview,
          "smart parse absolute anime number low confidence");
    auto film = smart::parseTitle("Дюна.Часть.вторая.(2024).2160p.BluRay.mkv");
    CHECK(film.ok && film.kind == "film" && film.year == 2024 &&
              film.quality == "2160p",
          "smart parse film with year");
    auto junk = smart::parseTitle("просто какой-то текст");
    CHECK(!junk.ok && junk.needsReview, "smart parse rejects markerless text");
    CHECK(smart::normalizeKey("Тёмная  Материя!") == "темная материя",
          "smart normalize ё/punct");
    CHECK(smart::titleSimilarity("Тёмная материя", "темная материя") == 1.0 &&
              smart::titleSimilarity("Темная материя", "temnaya materiya") == 1.0,
          "smart similarity ё + transliteration");
    CHECK(smart::titleSimilarity("Dark Matter", "Completely Different") < 0.5,
          "smart similarity unrelated titles");
  }

  // ---- smart brain: chapter timecodes ----
  {
    auto ch = smart::parseChapters(
        "Таймкоды:\n00:00 Интро\n00:45 Серия 1. Начало\n23:10 - Серия 2\n"
        "[45:00] Эндинг\n99:00 За пределами\n00:45 Дубликат короче\n",
        2880);
    CHECK(ch.size() == 4, "chapters parsed, deduped, past-duration dropped");
    CHECK(ch[0].kind == "intro" && ch[0].endSec == 45, "chapter intro + inferred end");
    CHECK(ch[1].kind == "episode" && ch[1].episode == 1 && ch[1].endSec == 23 * 60 + 10,
          "chapter episode 1 segment");
    CHECK(ch[2].episode == 2 && ch[3].kind == "outro" && ch[3].endSec == 2880,
          "chapter episode 2 + outro to duration");
    auto ranged = smart::parseChapters("1:02:03-1:24:00 Финал серии", 6000);
    CHECK(ranged.size() == 1 && ranged[0].startSec == 3723 && ranged[0].endSec == 5040 &&
              ranged[0].confidence == 95,
          "chapter explicit h:mm:ss range");
    auto est = smart::estimateChapters(3600, 3);
    CHECK(est.size() == 3 && est[1].startSec == 1200 && est[1].estimated &&
              est[1].confidence == 30,
          "chapters estimated split marked as estimate");
    CHECK(smart::parseChapters("нет таймкодов, просто описание 2024 года").empty(),
          "chapters none in prose");
  }

  // ---- smart brain: recommendations + learning math ----
  {
    std::vector<smart::TasteSignal> signals = {
        {{"хоррор", "триллер"}, "series", "Тёмный дом", 2023, 3.0, 5},
        {{"хоррор"}, "series", "Ночной лес", 2022, 2.5, 20},
        {{"комедия"}, "film", "Смешной фильм", 2020, -0.8, 10},
    };
    auto profile = smart::buildProfile(signals);
    std::vector<smart::Candidate> cands = {
        {1, "Новый хоррор", {"хоррор"}, "series", 2024, 7.5, 8, 100, false, false, 0},
        {2, "Новая комедия", {"комедия"}, "film", 2024, 9.0, 0, 100, false, false, 0},
        {3, "Уже смотрел хоррор", {"хоррор"}, "series", 2024, 9.5, 8, 100, false, false, 1.0},
        {4, "Второй хоррор", {"хоррор"}, "series", 2023, 7.0, 8, 100, false, false, 0},
    };
    auto recs = smart::recommend(cands, profile, {}, 3);
    CHECK(recs.size() == 3 && recs[0].candidate.id == 1,
          "recommend horror fan gets horror first");
    CHECK(!recs[0].reasons.empty() &&
              recs[0].reasons[0].find("хоррор") != std::string::npos,
          "recommend explains itself");
    bool finishedLast = recs.back().candidate.id == 3 || recs[0].candidate.id != 3;
    CHECK(finishedLast, "recommend finished show not pushed");
    auto cold = smart::recommend(cands, {}, {}, 2);
    CHECK(cold.size() == 2 && cold[0].candidate.rating >= cold[1].candidate.rating - 1.0,
          "recommend cold start by rating");
    CHECK(smart::learnWeight(4.9, 1.0, 0) <= 5.0 &&
              smart::learnWeight(0, -1.4, 0) == -1.4 &&
              smart::learnWeight(0, 1.0, 100) < 0.1,
          "learn weight clamped + shrinking rate");
    CHECK(smart::feedbackDelta("like") > 0 && smart::feedbackDelta("skip") < 0 &&
              smart::feedbackDelta("???") == 0,
          "feedback deltas");
  }

  // ---- smart brain in Store: corrections, feedback, recommendations ----
  {
    Json teach = Json::object();
    teach.obj["name"] = Json("Темная материя S01E01");
    teach.obj["title"] = Json("Dark Matter");
    Res taught = store.aiLearnCorrection(*owner, teach, t0);
    CHECK(taught.status == 201 && taught.body.getStr("title") == "Dark Matter",
          "ai correction learned + applied");
    CHECK(store.aiLearnCorrection(*viewer, teach, t0).status == 403,
          "ai correction owner only");
    Json parseIn = Json::object();
    parseIn.obj["name"] = Json("Тёмная материя S01E02 1080p");
    Res parsed = store.aiParse(*viewer, parseIn);
    CHECK(parsed.body.getStr("title") == "Dark Matter" &&
              parsed.body.getInt("episode") == 2 &&
              parsed.body.dump().find("learned_title") != std::string::npos,
          "ai parse applies learned alias to next episode");
    store.aiLearnCorrection(*owner, teach, t0);  // confirm twice -> fuzzy on
    parseIn.obj["name"] = Json("Темная материа S01E03");
    CHECK(store.aiParse(*viewer, parseIn).body.getStr("title") == "Dark Matter",
          "ai parse fuzzy alias after 2 confirmations");
    Json seasonFix = Json::object();
    seasonFix.obj["name"] = Json("Шоу - 105");
    seasonFix.obj["season"] = Json((int64_t)2);
    seasonFix.obj["episode"] = Json((int64_t)5);
    Res fixed = store.aiLearnCorrection(*owner, seasonFix, t0);
    CHECK(fixed.body.getInt("season") == 2 && fixed.body.getInt("episode") == 5,
          "ai correction season/episode override");

    Json chIn = Json::object();
    chIn.obj["text"] = Json("00:00 Интро\n01:00 Серия 1\n24:00 Серия 2");
    chIn.obj["duration_sec"] = Json((int64_t)2880);
    Res chRes = store.aiChapters(*viewer, chIn);
    CHECK(chRes.body.getInt("episode_segments") == 2 &&
              chRes.body.find("chapters")->arr.size() == 3,
          "ai chapters endpoint logic");

    auto mkShow = [&](const char* title, const char* genre, double rating) {
      Json in = Json::object();
      in.obj["title"] = Json(title);
      in.obj["genres"] = Json::array({Json(genre)});
      in.obj["rating"] = Json(rating);
      in.obj["kind"] = Json("series");
      in.obj["year"] = Json((int64_t)2024);
      return store.createShow(*owner, in, t0).body.getInt("id");
    };
    int64_t favHorror = mkShow("Любимый ужастик", "хоррор", 8.0);
    int64_t newHorror = mkShow("Свежий ужастик", "хоррор", 8.5);
    int64_t comedy = mkShow("Свежая комедия", "комедия", 8.5);
    store.toggleList(*viewer, "favorites", favHorror, t0);
    Res recs = store.aiRecommendations(*viewer, 20, t0);
    const Json* arr = recs.body.find("recommendations");
    CHECK(arr && !arr->arr.empty() && arr->arr[0].getInt("id") == newHorror,
          "ai recommendations: unseen horror first for horror fan");
    Json fb = Json::object();
    fb.obj["show_id"] = Json(comedy);
    fb.obj["action"] = Json("not_interested");
    CHECK(store.aiFeedback(*viewer, fb, t0).status == 200, "ai feedback accepted");
    fb.obj["action"] = Json("bogus");
    CHECK(store.aiFeedback(*viewer, fb, t0).status == 400, "ai feedback rejects bogus");
    Res stats = store.aiStats(*owner);
    CHECK(stats.status == 200 && stats.body.getInt("memory_max_mb") == 200 &&
              stats.body.getInt("corrections") >= 3,
          "ai stats caps + learned state");
    CHECK(store.aiStats(*viewer).status == 403, "ai stats owner only");
  }

  // ---- ingest conveyor: quality ladder, one active, disk_full resume ----
  {
    auto qAt = [](const Json& j, const char* key, size_t i) -> int64_t {
      const Json* a = j.find(key);
      return (a && a->isArr() && i < a->arr.size()) ? (int64_t)a->arr[i].n : -1;
    };
    Json enq = Json::object();
    enq.obj["episode_id"] = Json(ep1);
    enq.obj["title"] = Json("Dark Matter S01E01 50GB");
    enq.obj["source_url"] = Json("https://example.invalid/dm-50gb.mkv");
    enq.obj["qualities"] = Json::array({Json((int64_t)1080), Json("240p"), Json((int64_t)720)});
    CHECK(store.conveyorEnqueue(*viewer, enq, t0).status == 403,
          "conveyor enqueue owner only");
    Res task1 = store.conveyorEnqueue(*owner, enq, t0);
    CHECK(task1.status == 201 && qAt(task1.body, "pending_qualities", 0) == 240 &&
              qAt(task1.body, "pending_qualities", 1) == 720 &&
              qAt(task1.body, "pending_qualities", 2) == 1080,
          "conveyor qualities sorted into ladder order");
    int64_t task1Id = task1.body.getInt("id");
    enq.obj["qualities"] = Json::array({Json((int64_t)360)});
    Res task2 = store.conveyorEnqueue(*owner, enq, t0);
    int64_t task2Id = task2.body.getInt("id");
    enq.obj["qualities"] = Json::array({Json((int64_t)999)});
    CHECK(store.conveyorEnqueue(*owner, enq, t0).status == 400,
          "conveyor rejects quality off the ladder");

    Res claim = store.conveyorNext(*owner, t0);
    CHECK(claim.body.getBool("claimed") &&
              claim.body.find("task")->getInt("id") == task1Id &&
              claim.body.getInt("quality") == 240,
          "conveyor next claims oldest task at 240");
    Res claim2 = store.conveyorNext(*owner, t0);
    CHECK(!claim2.body.getBool("claimed") &&
              claim2.body.find("task")->getInt("id") == task1Id,
          "conveyor never runs a second task in parallel");

    Json done240 = Json::object();
    done240.obj["task_id"] = Json(task1Id);
    done240.obj["telegram_file_id"] = Json("fid-240");
    done240.obj["quality"] = Json((int64_t)720);
    CHECK(store.conveyorComplete(*owner, done240, t0).status == 409,
          "conveyor complete out of order rejected");
    done240.obj["quality"] = Json((int64_t)240);
    Res pub240 = store.conveyorComplete(*owner, done240, t0);
    CHECK(pub240.status == 200 && pub240.body.getInt("next_quality") == 720 &&
              pub240.body.getBool("delete_local_file") &&
              pub240.body.find("variant")->getStr("quality") == "240p" &&
              pub240.body.find("variant")->getStr("telegram_file_id") == "fid-240",
          "conveyor publishes 240 variant, advances to 720");

    // Disk dies at 60% of 720: partial deleted, task paused, 240 stays.
    Json fail = Json::object();
    fail.obj["task_id"] = Json(task1Id);
    fail.obj["reason"] = Json("disk_full");
    fail.obj["downloaded_percent"] = Json(60.0);
    Res paused = store.conveyorFail(*owner, fail, t0);
    CHECK(paused.body.getStr("status") == "paused" &&
              paused.body.getBool("partial_deleted") &&
              paused.body.getNum("downloaded_percent") == 60 &&
              qAt(paused.body, "done_qualities", 0) == 240 &&
              qAt(paused.body, "pending_qualities", 0) == 720 &&
              paused.body.getInt("resume_quality") == 720,
          "conveyor disk_full: partial deleted, done quality kept");
    CHECK(store.getShow(showId, true).body.dump().find("fid-240") != std::string::npos,
          "conveyor published variant survives disk_full");

    Res resume = store.conveyorNext(*owner, t0);
    CHECK(resume.body.getBool("claimed") &&
              resume.body.find("task")->getInt("id") == task1Id &&
              resume.body.getInt("quality") == 720,
          "conveyor resumes paused task from remaining qualities");
    for (int q : {720, 1080}) {
      Json c = Json::object();
      c.obj["task_id"] = Json(task1Id);
      c.obj["telegram_file_id"] = Json("fid-" + std::to_string(q));
      c.obj["quality"] = Json((int64_t)q);
      Res r = store.conveyorComplete(*owner, c, t0);
      CHECK(r.status == 200 && r.body.getInt("published_quality") == q,
            "conveyor publishes remaining quality in order");
    }
    Res list = store.conveyorList(*owner);
    CHECK(list.body.find("tasks")->arr.size() == 2 &&
              list.body.find("tasks")->arr[0].getStr("status") == "done",
          "conveyor task done after last quality");
    CHECK(store.conveyorList(*viewer).status == 403, "conveyor list owner only");

    Res claimNext = store.conveyorNext(*owner, t0);
    CHECK(claimNext.body.find("task")->getInt("id") == task2Id &&
              claimNext.body.getInt("quality") == 360,
          "conveyor moves to next queued task only after done");
    Json errFail = Json::object();
    errFail.obj["task_id"] = Json(task2Id);
    errFail.obj["reason"] = Json("error");
    errFail.obj["downloaded_percent"] = Json(10.0);
    CHECK(store.conveyorFail(*owner, errFail, t0).body.getStr("status") == "queued",
          "conveyor error returns task to queue");
    store.conveyorNext(*owner, t0);
    Json c360 = Json::object();
    c360.obj["task_id"] = Json(task2Id);
    c360.obj["telegram_file_id"] = Json("fid-360");
    c360.obj["quality"] = Json("360p");
    CHECK(store.conveyorComplete(*owner, c360, t0).body.getStr("status") == "done",
          "conveyor completes retried task");
    Res empty = store.conveyorNext(*owner, t0);
    CHECK(!empty.body.getBool("claimed") && !empty.body.find("task")->isObj(),
          "conveyor empty queue claims nothing");
  }

  // ---- bot login: start / confirm / status, stranger forbidden ----
  {
    store.setTelegramAdminId(777001);
    Res start = store.botLoginStart(Json::object(), t0);
    std::string loginCode = start.body.getStr("code");
    CHECK(start.status == 201 && loginCode.size() == 16 &&
              start.body.getStr("deep_link") ==
                  "https://t.me/VideoSoboyBot?start=gosakino_" + loginCode,
          "bot-login start returns code + deep_link");
    CHECK(store.botLoginStatus(loginCode, t0).body.getStr("status") == "pending",
          "bot-login status pending before confirm");
    Json foreign = Json::object();
    foreign.obj["code"] = Json(loginCode);
    foreign.obj["telegram_id"] = Json((int64_t)999999);
    foreign.obj["name"] = Json("Чужой");
    CHECK(store.botLoginConfirm(foreign, t0).status == 403,
          "bot-login stranger telegram confirm forbidden");
    CHECK(store.botLoginStatus(loginCode, t0).body.getStr("status") == "pending",
          "bot-login code stays pending after stranger attempt");
    Json confirm = Json::object();
    confirm.obj["code"] = Json(loginCode);
    confirm.obj["telegram_id"] = Json((int64_t)777001);
    confirm.obj["name"] = Json("Гасан");
    Res confirmed = store.botLoginConfirm(confirm, t0);
    CHECK(confirmed.status == 200 && !confirmed.body.getStr("token").empty() &&
              confirmed.body.find("user")->getInt("id") == owner->id,
          "bot-login admin confirm links owner + session");
    auto byToken = store.auth(confirmed.body.getStr("token"), t0);
    CHECK(byToken && byToken->isOwner(), "bot-login token authenticates owner");
    auto byTelegram = store.userByTelegram(777001);
    CHECK(byTelegram && byTelegram->id == owner->id,
          "bot-login binds telegram id to owner account");
    Res st1 = store.botLoginStatus(loginCode, t0);
    CHECK(st1.body.getStr("status") == "confirmed" &&
              st1.body.getStr("token") == confirmed.body.getStr("token"),
          "bot-login status hands token out once");
    Res st2 = store.botLoginStatus(loginCode, t0);
    CHECK(st2.body.getStr("status") == "confirmed" && st2.body.find("token") == nullptr,
          "bot-login status second poll has no token");
    CHECK(store.botLoginConfirm(confirm, t0).status == 409,
          "bot-login confirm is single-use");

    // Linked owner may confirm even when a different admin id is configured.
    store.setTelegramAdminId(888002);
    Res start2 = store.botLoginStart(Json::object(), t0);
    Json confirm2 = Json::object();
    confirm2.obj["code"] = Json("gosakino_" + start2.body.getStr("code"));
    confirm2.obj["telegram_id"] = Json((int64_t)777001);
    CHECK(store.botLoginConfirm(confirm2, t0).status == 200,
          "bot-login linked owner confirm allowed");
    store.setTelegramAdminId(777001);

    Res start3 = store.botLoginStart(Json::object(), t0);
    std::string expCode = start3.body.getStr("code");
    CHECK(store.botLoginStatus(expCode, t0 + 601).body.getStr("status") == "expired",
          "bot-login status expired after 10 minutes");
    Json lateConfirm = Json::object();
    lateConfirm.obj["code"] = Json(expCode);
    lateConfirm.obj["telegram_id"] = Json((int64_t)777001);
    CHECK(store.botLoginConfirm(lateConfirm, t0 + 601).status == 410,
          "bot-login confirm expired code rejected");
    CHECK(store.botLoginStatus("deadbeefdeadbeef", t0).body.getStr("status") == "expired",
          "bot-login unknown code looks expired");
    // App-local code (TV QR / phone button): never registered via start.
    Json localForeign = Json::object();
    localForeign.obj["code"] = Json("ABCD2345");
    localForeign.obj["telegram_id"] = Json((int64_t)999999);
    CHECK(store.botLoginConfirm(localForeign, t0).status == 403,
          "bot-login local code stranger forbidden");
    CHECK(store.botLoginStatus("ABCD2345", t0).body.getStr("status") == "expired",
          "bot-login local code not stored after stranger");
    Json localConfirm = Json::object();
    localConfirm.obj["code"] = Json("gosakino_ABCD2345");
    localConfirm.obj["telegram_id"] = Json((int64_t)777001);
    localConfirm.obj["name"] = Json("Гасан");
    Res localConfirmed = store.botLoginConfirm(localConfirm, t0);
    CHECK(localConfirmed.status == 200 &&
              !localConfirmed.body.getStr("token").empty(),
          "bot-login admin confirms app-local QR code");
    Res localStatus = store.botLoginStatus("ABCD2345", t0);
    CHECK(localStatus.body.getStr("status") == "confirmed" &&
              localStatus.body.getStr("token") ==
                  localConfirmed.body.getStr("token"),
          "bot-login app polls local code confirmed + token once");
  }

  std::remove(dbPath.c_str());
  std::remove((dbPath + "-wal").c_str());
  std::remove((dbPath + "-shm").c_str());
  std::printf("\n%d passed, %d failed\n", g_pass, g_fail);
  return g_fail == 0 ? 0 : 1;
}
