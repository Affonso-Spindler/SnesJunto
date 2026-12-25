#pragma once
#include <cstddef>
#include <cstdint>

// Saída de som em baixa latência. Tudo aqui é chamado pela thread de emulação.
namespace audio {
void start(int sampleRate);
void stop();
void write(const int16_t* stereo, size_t frames);
double fill();  // ocupação em relação ao alvo; 1.0 é o ideal
}
