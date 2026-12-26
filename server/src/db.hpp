#pragma once
// Minimal SQLite wrapper. Declares only the C API we use, so the project
// builds against the system libsqlite3 runtime even without -dev headers.
// If sqlite3 dev headers are installed they are NOT required.
#include <cstdint>
#include <map>
#include <mutex>
#include <optional>
#include <stdexcept>
#include <string>
#include <variant>
#include <vector>

struct sqlite3;
struct sqlite3_stmt;
extern "C" {
int sqlite3_open(const char* filename, sqlite3** db);
int sqlite3_close(sqlite3* db);
int sqlite3_exec(sqlite3* db, const char* sql, int (*cb)(void*, int, char**, char**),
                 void* arg, char** errmsg);
int sqlite3_prepare_v2(sqlite3* db, const char* sql, int nbyte, sqlite3_stmt** stmt,
                       const char** tail);
int sqlite3_bind_text(sqlite3_stmt* stmt, int idx, const char* text, int n,
                      void (*destructor)(void*));
int sqlite3_bind_int64(sqlite3_stmt* stmt, int idx, int64_t value);
int sqlite3_bind_double(sqlite3_stmt* stmt, int idx, double value);
int sqlite3_bind_null(sqlite3_stmt* stmt, int idx);
int sqlite3_step(sqlite3_stmt* stmt);
int sqlite3_finalize(sqlite3_stmt* stmt);
int sqlite3_column_count(sqlite3_stmt* stmt);
const char* sqlite3_column_name(sqlite3_stmt* stmt, int idx);
const unsigned char* sqlite3_column_text(sqlite3_stmt* stmt, int idx);
int sqlite3_column_type(sqlite3_stmt* stmt, int idx);
int64_t sqlite3_last_insert_rowid(sqlite3* db);
int sqlite3_changes(sqlite3* db);
const char* sqlite3_errmsg(sqlite3* db);
void sqlite3_free(void* p);
}

namespace serii {

using Param = std::variant<std::nullptr_t, int64_t, double, std::string>;
using Row = std::map<std::string, std::optional<std::string>>;

class Db {
 public:
  explicit Db(const std::string& path) {
    if (sqlite3_open(path.c_str(), &db_) != 0) {
      std::string msg = db_ ? sqlite3_errmsg(db_) : "open failed";
      if (db_) sqlite3_close(db_);
      throw std::runtime_error("sqlite open: " + msg);
    }
    // Memory diet for MemoryMax=200M: 2 MiB page cache, no mmap, temp
    // b-trees on disk (swap/file, slow but tiny RAM), small WAL.
    exec("PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;"
         "PRAGMA cache_size=-2048; PRAGMA mmap_size=0; PRAGMA temp_store=FILE;"
         "PRAGMA synchronous=NORMAL; PRAGMA wal_autocheckpoint=256;");
  }
  ~Db() { if (db_) sqlite3_close(db_); }
  Db(const Db&) = delete;
  Db& operator=(const Db&) = delete;

  // Serialize all access: one connection, small family load (<=5 accounts).
  std::unique_lock<std::recursive_mutex> lock() { return std::unique_lock<std::recursive_mutex>(mu_); }

  void exec(const std::string& sql) {
    char* err = nullptr;
    if (sqlite3_exec(db_, sql.c_str(), nullptr, nullptr, &err) != 0) {
      std::string msg = err ? err : sqlite3_errmsg(db_);
      if (err) sqlite3_free(err);
      throw std::runtime_error("sqlite exec: " + msg + " | " + sql.substr(0, 120));
    }
  }

  std::vector<Row> query(const std::string& sql, const std::vector<Param>& params = {}) {
    sqlite3_stmt* stmt = prepare(sql, params);
    std::vector<Row> out;
    int rc;
    while ((rc = sqlite3_step(stmt)) == 100 /*SQLITE_ROW*/) {
      Row row;
      int cols = sqlite3_column_count(stmt);
      for (int i = 0; i < cols; i++) {
        const char* name = sqlite3_column_name(stmt, i);
        if (sqlite3_column_type(stmt, i) == 5 /*SQLITE_NULL*/) row[name] = std::nullopt;
        else {
          const unsigned char* t = sqlite3_column_text(stmt, i);
          row[name] = t ? std::string((const char*)t) : std::string("");
        }
      }
      out.push_back(std::move(row));
    }
    sqlite3_finalize(stmt);
    if (rc != 101 /*SQLITE_DONE*/) throw std::runtime_error(std::string("sqlite step: ") + sqlite3_errmsg(db_));
    return out;
  }

  // Returns rows changed.
  int run(const std::string& sql, const std::vector<Param>& params = {}) {
    sqlite3_stmt* stmt = prepare(sql, params);
    int rc = sqlite3_step(stmt);
    sqlite3_finalize(stmt);
    if (rc != 101 && rc != 100) throw std::runtime_error(std::string("sqlite run: ") + sqlite3_errmsg(db_) + " | " + sql.substr(0, 120));
    return sqlite3_changes(db_);
  }

  int64_t lastId() { return sqlite3_last_insert_rowid(db_); }

  std::optional<Row> one(const std::string& sql, const std::vector<Param>& params = {}) {
    auto rows = query(sql, params);
    if (rows.empty()) return std::nullopt;
    return rows[0];
  }

 private:
  sqlite3_stmt* prepare(const std::string& sql, const std::vector<Param>& params) {
    sqlite3_stmt* stmt = nullptr;
    if (sqlite3_prepare_v2(db_, sql.c_str(), -1, &stmt, nullptr) != 0)
      throw std::runtime_error(std::string("sqlite prepare: ") + sqlite3_errmsg(db_) + " | " + sql.substr(0, 160));
    for (size_t i = 0; i < params.size(); i++) {
      int idx = (int)i + 1;
      std::visit(
          [&](auto&& v) {
            using T = std::decay_t<decltype(v)>;
            if constexpr (std::is_same_v<T, std::nullptr_t>) sqlite3_bind_null(stmt, idx);
            else if constexpr (std::is_same_v<T, int64_t>) sqlite3_bind_int64(stmt, idx, v);
            else if constexpr (std::is_same_v<T, double>) sqlite3_bind_double(stmt, idx, v);
            else sqlite3_bind_text(stmt, idx, v.c_str(), (int)v.size(), (void (*)(void*))-1 /*SQLITE_TRANSIENT*/);
          },
          params[i]);
    }
    return stmt;
  }
  sqlite3* db_ = nullptr;
  std::recursive_mutex mu_;
};

inline std::string colStr(const Row& r, const std::string& k, const std::string& def = "") {
  auto it = r.find(k);
  return (it == r.end() || !it->second) ? def : *it->second;
}
inline int64_t colInt(const Row& r, const std::string& k, int64_t def = 0) {
  auto it = r.find(k);
  if (it == r.end() || !it->second || it->second->empty()) return def;
  try { return std::stoll(*it->second); } catch (...) { return def; }
}
inline double colNum(const Row& r, const std::string& k, double def = 0) {
  auto it = r.find(k);
  if (it == r.end() || !it->second || it->second->empty()) return def;
  try { return std::stod(*it->second); } catch (...) { return def; }
}
inline bool colNull(const Row& r, const std::string& k) {
  auto it = r.find(k);
  return it == r.end() || !it->second;
}

}  // namespace serii
