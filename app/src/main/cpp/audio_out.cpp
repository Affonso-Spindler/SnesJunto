#include "audio_out.h"
#include <oboe/Oboe.h>
#include <algorithm>
#include <atomic>
#include <memory>

namespace {

constexpr uint32_t kCapacity = 8192;  // quadros estéreo; potência de 2
int16_t g_ring[kCapacity * 2];
std::atomic<uint32_t> g_written{0}, g_read{0};
std::atomic<bool> g_lost{false};
uint32_t g_target = 1280;  // cerca de 40 ms
int g_rate = 32040;

class Output : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream*, void* data, int32_t frames) override {
        auto* out = static_cast<int16_t*>(data);
        const uint32_t read = g_read.load(std::memory_order_relaxed);
        const uint32_t ready = g_written.load(std::memory_order_acquire) - read;
        const uint32_t n = std::min<uint32_t>(ready, (uint32_t) frames);
        for (uint32_t i = 0; i < n; ++i) {
            const uint32_t at = (read + i) % kCapacity;
            out[i * 2] = g_ring[at * 2];
            out[i * 2 + 1] = g_ring[at * 2 + 1];
        }
        std::fill(out + n * 2, out + frames * 2, (int16_t) 0);
        g_read.store(read + n, std::memory_order_release);
        return oboe::DataCallbackResult::Continue;
    }
    // Acontece, por exemplo, ao conectar um fone: o próximo write reabre.
    void onErrorAfterClose(oboe::AudioStream*, oboe::Result) override { g_lost = true; }
};

auto g_output = std::make_shared<Output>();
std::shared_ptr<oboe::AudioStream> g_stream;

void open() {
    g_lost = false;
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Shared)
        ->setUsage(oboe::Usage::Game)
        ->setFormat(oboe::AudioFormat::I16)
        ->setFormatConversionAllowed(true)
        ->setChannelCount(2)
        ->setChannelConversionAllowed(true)
        ->setSampleRate(g_rate)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setDataCallback(g_output)
        ->setErrorCallback(g_output);
    if (builder.openStream(g_stream) != oboe::Result::OK) { g_stream.reset(); return; }
    if (g_stream->requestStart() != oboe::Result::OK) { g_stream->close(); g_stream.reset(); }
}

}  // namespace

namespace audio {

void start(int sampleRate) {
    stop();
    g_rate = sampleRate;
    g_target = (uint32_t) sampleRate / 25;
    g_read = 0;
    g_written = 0;
    // Começa com silêncio no nível alvo, para não estalar no início.
    std::fill(std::begin(g_ring), std::end(g_ring), (int16_t) 0);
    g_written = g_target;
    open();
}

void stop() {
    if (!g_stream) return;
    g_stream->stop();
    g_stream->close();
    g_stream.reset();
}

void write(const int16_t* stereo, size_t frames) {
    if (g_lost && g_stream) { g_stream.reset(); open(); }
    const uint32_t written = g_written.load(std::memory_order_relaxed);
    const uint32_t room = kCapacity - (written - g_read.load(std::memory_order_acquire));
    const uint32_t n = std::min<uint32_t>(room, (uint32_t) frames);
    for (uint32_t i = 0; i < n; ++i) {
        const uint32_t at = (written + i) % kCapacity;
        g_ring[at * 2] = stereo[i * 2];
        g_ring[at * 2 + 1] = stereo[i * 2 + 1];
    }
    g_written.store(written + n, std::memory_order_release);
}

double fill() {
    if (!g_stream) return 1.0;  // sem som, não interfere no ritmo
    return (double) (g_written.load() - g_read.load()) / g_target;
}

}  // namespace audio
