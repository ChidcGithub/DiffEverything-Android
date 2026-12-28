// Pipe protocol with diff-core. Input is converted to 8-bit grayscale in Rust.
// No file path, URL or command argument is interpreted as an input image.
#include <tesseract/baseapi.h>
#include <vector>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <string>

int main(int argc, char** argv) {
    if (argc < 5 || std::string(argv[3]) != "-l") return 2;
    uint32_t size[2];
    if (fread(size, sizeof(uint32_t), 2, stdin) != 2) return 3;
    const auto w = size[0], h = size[1];
    if (!w || !h || w > 65535 || h > 65535 || uint64_t(w) * h > 100000000) return 4;
    std::vector<uint8_t> data(w * h);
    if (fread(data.data(), 1, data.size(), stdin) != data.size()) return 5;
    tesseract::TessBaseAPI api;
    std::string lang = argv[4];
    if (lang.empty() || lang.find_first_not_of("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_+-") != std::string::npos) return 6;
    if (api.Init(getenv("TESSDATA_PREFIX"), lang.c_str(), tesseract::OEM_LSTM_ONLY) != 0) return 7;
    api.SetPageSegMode(tesseract::PSM_SINGLE_BLOCK);
    api.SetImage(data.data(), w, h, 1, w);
    api.SetSourceResolution(200);
    std::unique_ptr<char[]> text(api.GetUTF8Text());
    if (!text) return 8;
    std::fputs(text.get(), stdout);
    return 0;
}
