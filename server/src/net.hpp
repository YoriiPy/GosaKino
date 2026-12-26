#pragma once
#include <functional>
#include <map>
#include <string>

namespace serii {

// Upstream HTTP/HTTPS client for (a) range proxying video in chunks and
// (b) Telegram Bot API calls. Video is never written to disk and never
// buffered whole: body bytes flow socket -> callback -> client socket.

struct UpstreamHead {
  int status = 0;
  std::map<std::string, std::string> headers;  // lower-cased keys
};

// Streams `url` (http/https, up to 3 redirects). Forwards Range verbatim.
// onHead is called once with the final status/headers BEFORE any body byte;
// return false from onHead to abort (e.g. upstream 5xx -> try reserve).
// onChunk receives body pieces (<=64 KiB). Returns false + error on failure
// before/at head; mid-body failures also return false (bytes already sent).
bool streamUrl(const std::string& url, const std::string& rangeHeader,
               const std::function<bool(const UpstreamHead&)>& onHead,
               const std::function<bool(const char* data, size_t len)>& onChunk,
               std::string& error);

// Small-body fetch (Telegram API JSON). Collects up to maxBytes.
bool fetchUrl(const std::string& url, const std::string& method, const std::string& body,
              const std::string& contentType, std::string& outBody, int& outStatus,
              std::string& error, size_t maxBytes = 4 * 1024 * 1024);

}  // namespace serii
