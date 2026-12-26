#include "net.hpp"

#include <arpa/inet.h>
#include <netdb.h>
#include <openssl/err.h>
#include <openssl/ssl.h>
#include <sys/socket.h>
#include <unistd.h>

#include <algorithm>
#include <cstring>

#include "util.hpp"

namespace serii {
namespace {

struct Url {
  bool https = false;
  std::string host;
  int port = 80;
  std::string path = "/";  // path + query
};
bool parseUrl(const std::string& u, Url& out) {
  size_t pos = 0;
  if (startsWith(u, "https://")) { out.https = true; out.port = 443; pos = 8; }
  else if (startsWith(u, "http://")) { pos = 7; }
  else return false;
  size_t slash = u.find('/', pos);
  std::string authority = u.substr(pos, slash == std::string::npos ? std::string::npos : slash - pos);
  out.path = slash == std::string::npos ? "/" : u.substr(slash);
  auto colon = authority.rfind(':');
  if (colon != std::string::npos) {
    out.host = authority.substr(0, colon);
    try { out.port = std::stoi(authority.substr(colon + 1)); } catch (...) { return false; }
  } else out.host = authority;
  return !out.host.empty();
}

struct Conn {
  int fd = -1;
  SSL* ssl = nullptr;
  SSL_CTX* ctx = nullptr;
  std::string buf;  // leftover after headers
  ~Conn() {
    if (ssl) { SSL_shutdown(ssl); SSL_free(ssl); }
    if (ctx) SSL_CTX_free(ctx);
    if (fd >= 0) close(fd);
  }
  bool writeAll(const char* data, size_t len) {
    while (len > 0) {
      int n = ssl ? SSL_write(ssl, data, (int)len) : (int)send(fd, data, len, MSG_NOSIGNAL);
      if (n <= 0) return false;
      data += n; len -= (size_t)n;
    }
    return true;
  }
  bool writeAll(const std::string& s) { return writeAll(s.data(), s.size()); }
  // Read up to len into out (buf first). Returns bytes, 0 = EOF, -1 = error.
  int readSome(char* out, size_t len) {
    if (!buf.empty()) {
      size_t n = std::min(len, buf.size());
      std::memcpy(out, buf.data(), n);
      buf.erase(0, n);
      return (int)n;
    }
    int n = ssl ? SSL_read(ssl, out, (int)len) : (int)recv(fd, out, len, 0);
    if (n < 0 && ssl && SSL_get_error(ssl, n) == SSL_ERROR_ZERO_RETURN) return 0;
    return n;
  }
  // Read one CRLF/LF line (without terminator). false on EOF/error.
  bool readLine(std::string& line) {
    line.clear();
    while (true) {
      size_t nl = buf.find('\n');
      if (nl != std::string::npos) {
        line = buf.substr(0, nl);
        if (!line.empty() && line.back() == '\r') line.pop_back();
        buf.erase(0, nl + 1);
        return true;
      }
      char tmp[8192];
      int n = ssl ? SSL_read(ssl, tmp, sizeof(tmp)) : (int)recv(fd, tmp, sizeof(tmp), 0);
      if (n <= 0) return false;
      buf.append(tmp, (size_t)n);
      if (buf.size() > 256 * 1024) return false;  // header bomb guard
    }
  }
};

bool connectTo(const Url& url, Conn& c, std::string& error) {
  addrinfo hints{};
  hints.ai_socktype = SOCK_STREAM;
  hints.ai_family = AF_UNSPEC;
  addrinfo* res = nullptr;
  if (getaddrinfo(url.host.c_str(), std::to_string(url.port).c_str(), &hints, &res) != 0) {
    error = "dns_failed";
    return false;
  }
  for (addrinfo* ai = res; ai; ai = ai->ai_next) {
    c.fd = socket(ai->ai_family, ai->ai_socktype, ai->ai_protocol);
    if (c.fd < 0) continue;
    timeval tv{15, 0};
    setsockopt(c.fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(c.fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    if (connect(c.fd, ai->ai_addr, ai->ai_addrlen) == 0) break;
    close(c.fd);
    c.fd = -1;
  }
  freeaddrinfo(res);
  if (c.fd < 0) { error = "connect_failed"; return false; }
  if (url.https) {
    c.ctx = SSL_CTX_new(TLS_client_method());
    if (!c.ctx) { error = "tls_ctx"; return false; }
    SSL_CTX_set_default_verify_paths(c.ctx);
    c.ssl = SSL_new(c.ctx);
    SSL_set_fd(c.ssl, c.fd);
    SSL_set_tlsext_host_name(c.ssl, url.host.c_str());
    if (SSL_connect(c.ssl) != 1) { error = "tls_handshake"; return false; }
  }
  return true;
}

struct Response {
  UpstreamHead head;
  std::unique_ptr<Conn> conn;
  bool chunked = false;
  int64_t contentLength = -1;
};

bool requestOnce(const Url& url, const std::string& method, const std::string& body,
                 const std::string& contentType, const std::string& rangeHeader,
                 Response& resp, std::string& error) {
  resp.conn = std::make_unique<Conn>();
  if (!connectTo(url, *resp.conn, error)) return false;
  std::string req = method + " " + url.path + " HTTP/1.1\r\n";
  req += "Host: " + url.host + "\r\n";
  req += "User-Agent: Serii/1.0.0\r\nAccept: */*\r\nConnection: close\r\n";
  if (!rangeHeader.empty()) req += "Range: " + rangeHeader + "\r\n";
  if (!body.empty() || method == "POST") {
    req += "Content-Type: " + (contentType.empty() ? std::string("application/json") : contentType) + "\r\n";
    req += "Content-Length: " + std::to_string(body.size()) + "\r\n";
  }
  req += "\r\n";
  if (!resp.conn->writeAll(req)) { error = "write_failed"; return false; }
  if (!body.empty() && !resp.conn->writeAll(body)) { error = "write_failed"; return false; }
  std::string line;
  if (!resp.conn->readLine(line)) { error = "no_response"; return false; }
  // HTTP/1.1 206 Partial Content
  auto parts = split(line, ' ');
  if (parts.size() < 2) { error = "bad_status_line"; return false; }
  try { resp.head.status = std::stoi(parts[1]); } catch (...) { error = "bad_status"; return false; }
  while (resp.conn->readLine(line)) {
    if (line.empty()) break;
    auto colon = line.find(':');
    if (colon == std::string::npos) continue;
    resp.head.headers[toLower(trim(line.substr(0, colon)))] = trim(line.substr(colon + 1));
  }
  auto te = resp.head.headers.find("transfer-encoding");
  resp.chunked = te != resp.head.headers.end() && toLower(te->second).find("chunked") != std::string::npos;
  auto cl = resp.head.headers.find("content-length");
  if (cl != resp.head.headers.end()) {
    try { resp.contentLength = std::stoll(cl->second); } catch (...) { resp.contentLength = -1; }
  }
  return true;
}

// Pump body to onChunk honoring chunked / content-length / EOF.
bool pumpBody(Response& resp, const std::function<bool(const char*, size_t)>& onChunk,
              std::string& error) {
  Conn& c = *resp.conn;
  char tmp[65536];
  if (resp.chunked) {
    while (true) {
      std::string line;
      if (!c.readLine(line)) { error = "chunked_eof"; return false; }
      int64_t size = 0;
      try { size = std::stoll(line, nullptr, 16); } catch (...) { error = "bad_chunk"; return false; }
      if (size == 0) {  // trailers until empty line (best effort)
        std::string t;
        while (c.readLine(t) && !t.empty()) {}
        return true;
      }
      int64_t left = size;
      while (left > 0) {
        int n = c.readSome(tmp, (size_t)std::min<int64_t>(left, sizeof(tmp)));
        if (n <= 0) { error = "chunked_body_eof"; return false; }
        if (!onChunk(tmp, (size_t)n)) { error = "client_aborted"; return false; }
        left -= n;
      }
      std::string crlf;
      if (!c.readLine(crlf)) { error = "chunked_crlf"; return false; }
    }
  }
  int64_t left = resp.contentLength;  // -1: read to EOF
  while (left != 0) {
    size_t want = left > 0 ? (size_t)std::min<int64_t>(left, sizeof(tmp)) : sizeof(tmp);
    int n = c.readSome(tmp, want);
    if (n < 0) { error = "read_failed"; return false; }
    if (n == 0) break;
    if (!onChunk(tmp, (size_t)n)) { error = "client_aborted"; return false; }
    if (left > 0) left -= n;
  }
  return true;
}

std::string resolveRedirect(const Url& base, const std::string& loc) {
  if (startsWith(loc, "http://") || startsWith(loc, "https://")) return loc;
  std::string scheme = base.https ? "https://" : "http://";
  std::string authority = base.host + ":" + std::to_string(base.port);
  if (startsWith(loc, "//")) return (base.https ? "https:" : "http:") + loc;
  if (startsWith(loc, "/")) return scheme + authority + loc;
  std::string dir = base.path.substr(0, base.path.find_last_of('/') + 1);
  return scheme + authority + dir + loc;
}

bool requestFollow(const std::string& urlStr, const std::string& method, const std::string& body,
                   const std::string& contentType, const std::string& rangeHeader,
                   Response& resp, std::string& error) {
  std::string current = urlStr;
  for (int hop = 0; hop <= 3; hop++) {
    Url url;
    if (!parseUrl(current, url)) { error = "bad_url"; return false; }
    if (!requestOnce(url, method, body, contentType, rangeHeader, resp, error)) return false;
    int st = resp.head.status;
    if (st == 301 || st == 302 || st == 303 || st == 307 || st == 308) {
      auto it = resp.head.headers.find("location");
      if (it == resp.head.headers.end() || hop == 3) { error = "redirect_loop"; return false; }
      std::string next = resolveRedirect(url, it->second);
      resp.conn.reset();
      resp.head = UpstreamHead{};
      resp.chunked = false;
      resp.contentLength = -1;
      current = next;
      continue;
    }
    return true;
  }
  error = "redirect_loop";
  return false;
}
}  // namespace

bool streamUrl(const std::string& url, const std::string& rangeHeader,
               const std::function<bool(const UpstreamHead&)>& onHead,
               const std::function<bool(const char*, size_t)>& onChunk, std::string& error) {
  Response resp;
  if (!requestFollow(url, "GET", "", "", rangeHeader, resp, error)) return false;
  if (!onHead(resp.head)) { error = "rejected_at_head"; return false; }
  return pumpBody(resp, onChunk, error);
}

bool fetchUrl(const std::string& url, const std::string& method, const std::string& body,
              const std::string& contentType, std::string& outBody, int& outStatus,
              std::string& error, size_t maxBytes) {
  Response resp;
  if (!requestFollow(url, method, body, contentType, "", resp, error)) return false;
  outStatus = resp.head.status;
  outBody.clear();
  bool ok = pumpBody(resp,
                     [&](const char* d, size_t n) {
                       if (outBody.size() + n > maxBytes) return false;
                       outBody.append(d, n);
                       return true;
                     },
                     error);
  if (!ok && error == "client_aborted") error = "body_too_large";
  return ok;
}

}  // namespace serii
