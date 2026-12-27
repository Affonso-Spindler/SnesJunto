// Ponte entre o Kotlin e o núcleo Snes9x (API libretro). O núcleo usa estado global:
// tudo aqui deve ser chamado por uma única thread.
#include <jni.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <map>
#include <mutex>
#include <string>
#include <vector>
#include "audio_out.h"
#include "libretro.h"

namespace {

// Definido em libretro.cpp, fora do libretro.h.
constexpr unsigned kDeviceMultitap = (1 << 8) | RETRO_DEVICE_JOYPAD;

std::vector<uint8_t> g_rom;  // o núcleo pode ler a ROM no lugar: precisa viver até unload
std::map<std::string, std::string> g_options;
int16_t g_pads[5];  // porta libretro 0 = controle 1; 1 a 4 = multitap (o 5 fica sempre em 0)
std::mutex g_frameLock;  // o quadro é lido pela thread de desenho
std::vector<uint16_t> g_frame;
unsigned g_frameWidth = 0, g_frameHeight = 0;
bool g_frameFresh = false;
constexpr size_t kMaxPixels = 1024 * 512;  // igual a SnesCore.FRAME_BYTES / 2

bool g_initialized = false;
bool g_loaded = false;

void storeDefaults(const retro_core_options_v2* options) {
    if (!options || !options->definitions) return;
    g_options.clear();
    for (auto* d = options->definitions; d->key; ++d)
        if (d->default_value) g_options[d->key] = d->default_value;
}

bool onEnvironment(unsigned cmd, void* data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            *static_cast<unsigned*>(data) = 2;
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
            storeDefaults(static_cast<const retro_core_options_v2*>(data));
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
            storeDefaults(static_cast<const retro_core_options_v2_intl*>(data)->us);
            return true;
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            // Sempre os padrões do núcleo: os dois jogadores precisam da mesma configuração.
            auto* var = static_cast<retro_variable*>(data);
            auto it = g_options.find(var->key);
            if (it == g_options.end()) return false;
            var->value = it->second.c_str();
            return true;
        }
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
            return *static_cast<const retro_pixel_format*>(data) == RETRO_PIXEL_FORMAT_RGB565;
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
        case RETRO_ENVIRONMENT_SET_GEOMETRY:
            return true;
        default:
            return false;
    }
}

void onVideo(const void* data, unsigned width, unsigned height, size_t pitch) {
    if (!data || !width || !height || (size_t) width * height > kMaxPixels) return;
    std::lock_guard<std::mutex> lock(g_frameLock);
    g_frame.resize((size_t) width * height);
    for (unsigned y = 0; y < height; ++y)
        memcpy(&g_frame[(size_t) y * width], static_cast<const uint8_t*>(data) + y * pitch, width * 2);
    g_frameWidth = width;
    g_frameHeight = height;
    g_frameFresh = true;
}

size_t onAudio(const int16_t* samples, size_t frames) {
    audio::write(samples, frames);
    return frames;
}

void onAudioSample(int16_t left, int16_t right) {
    const int16_t pair[2] = {left, right};
    onAudio(pair, 1);
}

void onPoll() {}

int16_t onInput(unsigned port, unsigned device, unsigned, unsigned id) {
    if (port > 4 || (device & RETRO_DEVICE_MASK) != RETRO_DEVICE_JOYPAD) return 0;
    if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return g_pads[port];
    return id < 16 ? (g_pads[port] >> id) & 1 : 0;
}

void shutdown() {
    if (g_loaded) retro_unload_game();
    if (g_initialized) retro_deinit();
    g_loaded = g_initialized = false;
    std::fill(std::begin(g_pads), std::end(g_pads), 0);
    g_rom.clear();
}

std::vector<uint8_t> toVector(JNIEnv* env, jbyteArray array) {
    std::vector<uint8_t> out(env->GetArrayLength(array));
    env->GetByteArrayRegion(array, 0, (jsize) out.size(), reinterpret_cast<jbyte*>(out.data()));
    return out;
}

jbyteArray toArray(JNIEnv* env, const void* data, size_t size) {
    jbyteArray out = env->NewByteArray((jsize) size);
    if (out && size) env->SetByteArrayRegion(out, 0, (jsize) size, static_cast<const jbyte*>(data));
    return out;
}

std::vector<uint8_t> serialize() {
    if (!g_loaded) return {};
    std::vector<uint8_t> state(retro_serialize_size());
    if (!retro_serialize(state.data(), state.size())) state.clear();
    return state;
}

}  // namespace

#define FN(r, n) extern "C" JNIEXPORT r JNICALL Java_com_affonso_snesjunto_core_SnesCore_##n

FN(jboolean, load)(JNIEnv* env, jobject, jbyteArray rom) {
    shutdown();
    g_rom = toVector(env, rom);
    if (g_rom.empty()) return JNI_FALSE;

    // Reinicia o núcleo inteiro a cada jogo, para que a partida sempre parta do mesmo estado.
    retro_set_environment(onEnvironment);
    retro_set_video_refresh(onVideo);
    retro_set_audio_sample(onAudioSample);
    retro_set_audio_sample_batch(onAudio);
    retro_set_input_poll(onPoll);
    retro_set_input_state(onInput);
    retro_init();
    g_initialized = true;

    retro_game_info info{};
    info.data = g_rom.data();
    info.size = g_rom.size();
    g_loaded = retro_load_game(&info);
    if (!g_loaded) {
        shutdown();
        return JNI_FALSE;
    }
    retro_set_controller_port_device(0, RETRO_DEVICE_JOYPAD);
    retro_set_controller_port_device(1, RETRO_DEVICE_JOYPAD);
    return JNI_TRUE;
}

FN(void, unload)(JNIEnv*, jobject) { shutdown(); }

FN(void, runFrame)(JNIEnv*, jobject, jint p1, jint p2, jint p3, jint p4) {
    if (!g_loaded) return;
    g_pads[0] = (int16_t) p1;
    g_pads[1] = (int16_t) p2;
    g_pads[2] = (int16_t) p3;
    g_pads[3] = (int16_t) p4;
    g_pads[4] = 0;
    retro_run();
}

// Com o multitap na porta 2, o núcleo lê as portas libretro 1 a 4; sem ele, só a 1.
FN(void, setMultitap)(JNIEnv*, jobject, jboolean on) {
    if (!g_loaded) return;
    retro_set_controller_port_device(1, on ? kDeviceMultitap : RETRO_DEVICE_JOYPAD);
}

FN(jbyteArray, saveState)(JNIEnv* env, jobject) {
    auto state = serialize();
    return toArray(env, state.data(), state.size());
}

FN(jboolean, loadState)(JNIEnv* env, jobject, jbyteArray data) {
    if (!g_loaded) return JNI_FALSE;
    auto state = toVector(env, data);
    return retro_unserialize(state.data(), state.size()) ? JNI_TRUE : JNI_FALSE;
}

FN(jlong, stateHash)(JNIEnv*, jobject) {
    uint64_t hash = 0xcbf29ce484222325ULL;  // FNV-1a
    for (uint8_t b : serialize()) hash = (hash ^ b) * 0x100000001b3ULL;
    return (jlong) hash;
}

FN(jbyteArray, sram)(JNIEnv* env, jobject) {
    if (!g_loaded) return env->NewByteArray(0);
    return toArray(env, retro_get_memory_data(RETRO_MEMORY_SAVE_RAM), retro_get_memory_size(RETRO_MEMORY_SAVE_RAM));
}

FN(void, setSram)(JNIEnv* env, jobject, jbyteArray data) {
    if (!g_loaded) return;
    auto bytes = toVector(env, data);
    if (bytes.size() != retro_get_memory_size(RETRO_MEMORY_SAVE_RAM)) return;
    auto* sram = static_cast<uint8_t*>(retro_get_memory_data(RETRO_MEMORY_SAVE_RAM));
    std::copy(bytes.begin(), bytes.end(), sram);
}

FN(jdouble, fps)(JNIEnv*, jobject) {
    if (!g_loaded) return 0;
    retro_system_av_info info{};
    retro_get_system_av_info(&info);
    return info.timing.fps;
}

FN(jstring, coreVersion)(JNIEnv* env, jobject) {
    retro_system_info info{};
    retro_get_system_info(&info);
    return env->NewStringUTF(info.library_version);
}

FN(jint, copyFrame)(JNIEnv* env, jobject, jobject target) {
    auto* out = env->GetDirectBufferAddress(target);
    std::lock_guard<std::mutex> lock(g_frameLock);
    if (!g_frameFresh || !out || env->GetDirectBufferCapacity(target) < (jlong) g_frame.size() * 2) return 0;
    memcpy(out, g_frame.data(), g_frame.size() * 2);
    g_frameFresh = false;
    return (jint) (g_frameWidth << 16 | g_frameHeight);
}

FN(void, audioStart)(JNIEnv*, jobject) {
    if (!g_loaded) return;
    retro_system_av_info info{};
    retro_get_system_av_info(&info);
    audio::start((int) (info.timing.sample_rate + 0.5));
}

FN(void, audioStop)(JNIEnv*, jobject) { audio::stop(); }
FN(jdouble, audioFill)(JNIEnv*, jobject) { return audio::fill(); }
