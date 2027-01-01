#pragma once
#include <cstdint>
#include <string>
#include <vector>

namespace pocketpc {

// Streaming FIPS 180-4 SHA-256 implementation (no external crypto dep needed).
class Sha256 {
public:
    Sha256();
    void update(const uint8_t* data, size_t len);
    std::string finalizeHex();

    static std::string hashBytes(const uint8_t* data, size_t len);
    static std::string hashFile(const std::string& path, bool* ok = nullptr, uint64_t* bytesRead = nullptr);

private:
    void transform(const uint8_t block[64]);
    uint32_t state_[8];
    uint64_t bitLen_;
    uint8_t buffer_[64];
    size_t bufferLen_;
};

} // namespace pocketpc
