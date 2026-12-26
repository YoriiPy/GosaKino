#include "telegram.hpp"

#include <chrono>
#include <cstdio>

#include "net.hpp"

namespace serii {

TelegramBot::TelegramBot(Store& store, std::string token, int64_t reserveChannelId,
                         int64_t adminTelegramId, std::string apiBase, bool poll)
    : store_(store), token_(std::move(token)), apiBase_(std::move(apiBase)),
      poll_(poll), reserveChannelId_(reserveChannelId),
      adminTelegramId_(adminTelegramId) {
  if (adminTelegramId_ != 0) store_.setTelegramAdminId(adminTelegramId_);
}
TelegramBot::~TelegramBot() { stop(); }

void TelegramBot::start() {
  // poll_=false: token only resolves file_id for streaming; long polling
  // would steal updates from the real video bot sharing this token.
  if (!enabled() || running_ || !poll_) return;
  running_ = true;
  thread_ = std::thread(&TelegramBot::loop, this);
  notifyThread_ = std::thread(&TelegramBot::notifyLoop, this);
  std::fprintf(stderr,
               "[gosakino] telegram bot started (reserve channel %lld, admin id %s)\n",
               (long long)reserveChannelId_,
               adminTelegramId_ != 0 ? "configured" : "not set: linked owner only");
}
void TelegramBot::stop() {
  running_ = false;
  if (thread_.joinable()) thread_.join();
  if (notifyThread_.joinable()) notifyThread_.join();
}

std::optional<Json> TelegramBot::api(const std::string& method, const Json& params, int /*timeoutSec*/) {
  std::string body, error;
  int status = 0;
  std::string url = apiBase_ + "/bot" + token_ + "/" + method;
  if (!fetchUrl(url, "POST", params.dump(), "application/json", body, status, error)) {
    std::fprintf(stderr, "[serii] telegram %s failed: %s\n", method.c_str(), error.c_str());
    return std::nullopt;
  }
  auto j = Json::parse(body);
  if (!j || !j->getBool("ok")) {
    std::fprintf(stderr, "[serii] telegram %s not ok (http %d)\n", method.c_str(), status);
    return std::nullopt;
  }
  const Json* result = j->find("result");
  return result ? std::optional<Json>(*result) : std::nullopt;
}

bool TelegramBot::sendMessage(int64_t chatId, const std::string& text) {
  if (!enabled()) return false;
  Json p = Json::object();
  p.obj["chat_id"] = Json(chatId);
  p.obj["text"] = Json(text);
  return api("sendMessage", p).has_value();
}

std::optional<std::string> TelegramBot::fileDownloadUrl(const std::string& fileId) {
  if (!enabled()) return std::nullopt;
  Json p = Json::object();
  p.obj["file_id"] = Json(fileId);
  auto r = api("getFile", p);
  if (!r) return std::nullopt;
  std::string path = r->getStr("file_path");
  if (path.empty()) return std::nullopt;
  // Local Bot API (--local) returns an absolute path on this server:
  // stream it from disk, no 20 MB cloud limit, video stays in Telegram
  // storage and is only read through range requests.
  if (!path.empty() && path[0] == '/') return "file://" + path;
  return apiBase_ + "/file/bot" + token_ + "/" + path;
}

void TelegramBot::loop() {
  int64_t offset = 0;
  try { offset = std::stoll(store_.kvGet("telegram_offset", "0")); } catch (...) {}
  while (running_) {
    Json p = Json::object();
    p.obj["offset"] = Json(offset);
    p.obj["timeout"] = Json((int64_t)25);
    Json allowed = Json::array();
    allowed.arr.push_back(Json("message"));
    allowed.arr.push_back(Json("channel_post"));
    p.obj["allowed_updates"] = allowed;
    auto r = api("getUpdates", p);
    if (!r || !r->isArr()) {
      std::this_thread::sleep_for(std::chrono::seconds(3));
      continue;
    }
    for (auto& upd : r->arr) {
      offset = upd.getInt("update_id") + 1;
      store_.kvSet("telegram_offset", std::to_string(offset));
      try { handleUpdate(upd); } catch (const std::exception& e) {
        std::fprintf(stderr, "[serii] telegram update error: %s\n", e.what());
      }
    }
  }
}

void TelegramBot::notifyLoop() {
  while (running_) {
    try {
      for (auto& row : store_.dueTelegramNotifications()) {
        std::string text = colStr(row, "title");
        if (!colStr(row, "body").empty()) text += "\n" + colStr(row, "body");
        if (sendMessage(colInt(row, "telegram_chat_id"), text))
          store_.markNotificationSent(colInt(row, "id"));
      }
    } catch (const std::exception& e) {
      std::fprintf(stderr, "[serii] notify loop error: %s\n", e.what());
    }
    for (int i = 0; i < 30 && running_; i++)
      std::this_thread::sleep_for(std::chrono::seconds(1));
  }
}

void TelegramBot::handleUpdate(const Json& update) {
  const Json* msg = update.find("channel_post");
  bool isChannel = msg != nullptr;
  if (!msg) msg = update.find("message");
  if (!msg || !msg->isObj()) return;
  const Json* chat = msg->find("chat");
  int64_t chatId = chat ? chat->getInt("id") : 0;
  if (chatId == 0) return;
  // Admin check is by Telegram USER id (from.id), not by chat id: in a group
  // they differ, and only the admin may upload episodes into GosaKino.
  const Json* from = msg->find("from");
  int64_t fromId = from ? from->getInt("id") : 0;
  bool fromReserve = isChannel && reserveChannelId_ != 0 && chatId == reserveChannelId_;
  const char* kRefusal =
      "Отказ: серии в GosaKino принимает только админ. "
      "Файл или ссылка от других аккаунтов в каталог не попадают.";

  // Video/document: admin DM (or the owner-configured reserve channel).
  const Json* file = msg->find("video");
  if (!file) file = msg->find("document");
  if (file && file->isObj()) {
    if (isChannel && !fromReserve) return;  // foreign channels ignored
    if (!fromReserve && !store_.isTelegramAdmin(fromId)) {
      sendMessage(chatId, kRefusal);
      return;
    }
    Json in = Json::object();
    in.obj["file_id"] = Json(file->getStr("file_id"));
    in.obj["file_name"] = Json(file->getStr("file_name"));
    in.obj["caption"] = Json(msg->getStr("caption"));
    in.obj["file_size"] = Json(file->getInt("file_size"));
    in.obj["mime"] = Json(file->getStr("mime_type", "video/mp4"));
    in.obj["chat_id"] = Json(chatId);
    in.obj["message_id"] = Json(msg->getInt("message_id"));
    in.obj["sender_telegram_id"] = Json(fromId);
    in.obj["from_reserve_channel"] = Json(fromReserve);
    // Reserve channel = reserve copy; a file from the admin is the main one.
    in.obj["is_reserve"] = Json(fromReserve);
    Res r = store_.ingestTelegramFile(in);
    if (!isChannel) {
      if (r.status < 400) {
        char buf[512];
        std::snprintf(buf, sizeof(buf),
                      "Готово: серия добавлена в каталог GosaKino (сезон %lld, серия %lld, "
                      "file_id сохранён, видео не скачивалось).",
                      (long long)r.body.getInt("season"), (long long)r.body.getInt("episode"));
        sendMessage(chatId, buf);
      } else if (r.status == 403) {
        sendMessage(chatId, kRefusal);
      } else {
        sendMessage(chatId,
                    "Не разобрал серию. Подпись или имя файла должны содержать S02E05, "
                    "например: Название S02E05");
      }
    }
    return;
  }

  std::string text = trim(msg->getStr("text"));
  if (text.empty()) return;
  if (text[0] == '/') { handleCommand(chatId, fromId, text); return; }

  // Plain message with a link + SxxExx = episode upload by link (admin only).
  if (!extractFirstUrl(text).empty() && parseEpisodeName(text).ok) {
    if (!store_.isTelegramAdmin(fromId)) {
      sendMessage(chatId, kRefusal);
      return;
    }
    Json in = Json::object();
    in.obj["text"] = Json(text);
    in.obj["sender_telegram_id"] = Json(fromId);
    Res r = store_.ingestTelegramLink(in);
    if (r.status < 400) {
      char buf[512];
      std::snprintf(buf, sizeof(buf),
                    "Готово: серия по ссылке добавлена в каталог GosaKino "
                    "(сезон %lld, серия %lld).",
                    (long long)r.body.getInt("season"), (long long)r.body.getInt("episode"));
      sendMessage(chatId, buf);
    } else {
      sendMessage(chatId, "Не получилось добавить серию по ссылке: " + r.body.getStr("error"));
    }
  }
}

void TelegramBot::handleCommand(int64_t chatId, int64_t fromId, const std::string& text) {
  auto parts = split(text, ' ');
  std::string cmd = toLower(parts[0]);
  auto at = cmd.find('@');
  if (at != std::string::npos) cmd = cmd.substr(0, at);
  auto user = store_.userByTelegram(chatId);

  if (cmd == "/start" || cmd == "/help") {
    sendMessage(chatId,
                "GosaKino — домашний онлайн-кинотеатр.\n"
                "/link КОД — привязать аккаунт (код в приложении)\n"
                "/catalog — сериалы\n/continue — продолжить просмотр\n"
                "/fav — избранное\n/later — посмотреть позже\n/whoami — кто я\n"
                "Владелец: /invite — код приглашения на сутки.\n"
                "Админ: /admin — как закидывать серии файлом или ссылкой.");
    return;
  }
  if (cmd == "/link") {
    if (parts.size() < 2) { sendMessage(chatId, "Использование: /link КОД"); return; }
    Res r = store_.linkTelegramByCode(parts[1], chatId);
    sendMessage(chatId, r.status < 400 ? "Готово: аккаунт " + r.body.getStr("username") + " привязан."
                                       : "Код неверный или истёк (живёт 10 минут).");
    return;
  }
  if (cmd == "/admin" || cmd == "/add") {
    if (!store_.isTelegramAdmin(fromId)) {
      sendMessage(chatId,
                  "Отказ: админ-меню GosaKino и загрузка серий — только для админа.");
      return;
    }
    if (cmd == "/admin") {
      sendMessage(chatId,
                  "Админ GosaKino. Как закинуть серию:\n"
                  "• Файл: пришли видео с подписью «Название S01E01» — в каталог "
                  "ляжет file_id, видео останется на серверах Telegram.\n"
                  "• Ссылка: пришли «Название S01E01 https://...» одним сообщением "
                  "или /add Название S01E01 https://...\n"
                  "• Качество и озвучка подхватятся из подписи: 1080p, дубляж, субтитры.\n"
                  "От других Telegram-аккаунтов бот серии не принимает — отказ.");
      return;
    }
    // /add Название S01E01 https://...
    std::string rest = trim(text.substr(parts[0].size()));
    Json in = Json::object();
    in.obj["text"] = Json(rest);
    in.obj["sender_telegram_id"] = Json(fromId);
    Res r = store_.ingestTelegramLink(in);
    sendMessage(chatId, r.status < 400
                            ? "Готово: серия по ссылке добавлена в каталог GosaKino."
                            : "Не разобрал. Формат: /add Название S01E01 https://...");
    return;
  }
  if (!user || !user->active()) {
    sendMessage(chatId, "Сначала привяжи аккаунт: код в приложении, затем /link КОД.");
    return;
  }
  if (cmd == "/whoami") {
    sendMessage(chatId, user->username + " (" + user->role + ")");
  } else if (cmd == "/catalog") {
    Res r = store_.listShows("");
    std::string out = "Каталог:\n";
    const Json* shows = r.body.find("shows");
    if (shows) for (auto& s : shows->arr) out += "• " + s.getStr("title") + "\n";
    if (shows && shows->arr.empty()) out += "пусто";
    sendMessage(chatId, out);
  } else if (cmd == "/continue") {
    Res r = store_.continueWatching(*user);
    std::string out = "Продолжить:\n";
    const Json* cont = r.body.find("continue");
    if (cont) for (auto& c : cont->arr) {
      char buf[256];
      std::snprintf(buf, sizeof(buf), "• %s S%02lldE%02lld — %lld%%\n", c.getStr("show_title").c_str(),
                    (long long)c.getInt("season_number"), (long long)c.getInt("episode_number"),
                    (long long)c.getNum("percent"));
      out += buf;
    }
    if (cont && cont->arr.empty()) out += "ничего не начато";
    sendMessage(chatId, out);
  } else if (cmd == "/fav" || cmd == "/later") {
    std::string list = cmd == "/fav" ? "favorites" : "later";
    Res r = store_.getList(*user, list);
    std::string out = cmd == "/fav" ? "Избранное:\n" : "Посмотреть позже:\n";
    const Json* items = r.body.find(list);
    if (items) for (auto& s : items->arr) out += "• " + s.getStr("title") + "\n";
    if (items && items->arr.empty()) out += "пусто";
    sendMessage(chatId, out);
  } else if (cmd == "/invite") {
    Res r = store_.createInvite(*user);
    sendMessage(chatId, r.status < 400
                            ? "Код приглашения (сутки, одноразовый): " + r.body.getStr("invite_code")
                            : "Не получилось: " + r.body.getStr("error"));
  } else {
    sendMessage(chatId, "Не знаю такую команду. /help");
  }
}

}  // namespace serii
