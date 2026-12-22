/*
 * The voice program. It runs inside the app's small Linux system, next to
 * sherpa-onnx, which it loads while running.
 *
 *   voice speak FOLDER SPEAKER LANGUAGE THREADS
 *       Reads one sentence per line, after its pace in percent and a tab. Writes, for each, a count of samples as four
 *       bytes and then the samples, 16 bits each, little endian. A count of -1 means
 *       that the sentence could not be spoken. The first thing it writes is the
 *       sample rate, once the model is loaded.
 *   voice unpack
 *       Turns a bzip2 stream into what is in it.
 */
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "sherpa-onnx/c-api/c-api.h"

static void *need(void *library, const char *name) {
    void *found = library ? dlsym(library, name) : NULL;
    if (!found) {
        const char *why = dlerror();
        fprintf(stderr, "%s: %s\n", name, why ? why : "missing");
        exit(3);
    }
    return found;
}

static int put(const void *data, size_t size) {
    return fwrite(data, 1, size, stdout) == size;
}

static int speak(const char *folder, int speaker, const char *language, int threads) {
    char library[4096], model[4096], voices[4096], tokens[4096], data[4096];
    snprintf(library, sizeof library, "%s/lib/libsherpa-onnx-c-api.so", folder);
    snprintf(model, sizeof model, "%s/model/model.onnx", folder);
    snprintf(voices, sizeof voices, "%s/model/voices.bin", folder);
    snprintf(tokens, sizeof tokens, "%s/model/tokens.txt", folder);
    snprintf(data, sizeof data, "%s/model/espeak-ng-data", folder);

    void *sherpa = dlopen(library, RTLD_NOW);
    __typeof__(&SherpaOnnxCreateOfflineTts) create = need(sherpa, "SherpaOnnxCreateOfflineTts");
    __typeof__(&SherpaOnnxOfflineTtsSampleRate) sample_rate = need(sherpa, "SherpaOnnxOfflineTtsSampleRate");
    __typeof__(&SherpaOnnxOfflineTtsGenerateWithConfig) generate = need(sherpa, "SherpaOnnxOfflineTtsGenerateWithConfig");
    __typeof__(&SherpaOnnxDestroyOfflineTtsGeneratedAudio) release = need(sherpa, "SherpaOnnxDestroyOfflineTtsGeneratedAudio");

    SherpaOnnxOfflineTtsConfig config;
    memset(&config, 0, sizeof config);
    config.model.kokoro.model = model;
    config.model.kokoro.voices = voices;
    config.model.kokoro.tokens = tokens;
    config.model.kokoro.data_dir = data;
    config.model.kokoro.length_scale = 1;
    config.model.kokoro.lang = language;
    config.model.num_threads = threads;
    config.model.provider = "cpu";
    config.max_num_sentences = 1;
    const SherpaOnnxOfflineTts *tts = create(&config);
    if (!tts) return 4;
    int32_t rate = sample_rate(tts);
    if (!put(&rate, sizeof rate) || fflush(stdout)) return 5;

    SherpaOnnxGenerationConfig how;
    memset(&how, 0, sizeof how);
    how.sid = speaker;
    how.speed = 1;
    how.silence_scale = 0.2f;
    char *line = NULL;
    size_t room = 0;
    ssize_t length;
    while ((length = getline(&line, &room, stdin)) > 0) {
        if (line[length - 1] == '\n') line[--length] = 0;
        char *words = strchr(line, '\t');
        int pace = atoi(line);
        how.speed = pace >= 50 && pace <= 200 ? pace / 100.0f : 1;
        words = words ? words + 1 : line;
        const SherpaOnnxGeneratedAudio *sound = *words ? generate(tts, words, &how, NULL, NULL) : NULL;
        int32_t count = sound && sound->samples && sound->n > 0 ? sound->n : -1;
        if (!put(&count, sizeof count)) return 5;
        for (int32_t i = 0; i < count; i++) {
            float value = sound->samples[i];
            int16_t sample = value >= 1 ? 32767 : value <= -1 ? -32768 : (int16_t) (value * 32767);
            if (!put(&sample, sizeof sample)) return 5;
        }
        if (sound) release(sound);
        if (fflush(stdout)) return 5;
    }
    return 0;
}

/* The part of bzlib.h that is needed. The library itself is in every Ubuntu. */
typedef struct {
    char *next_in;
    unsigned avail_in, total_in_low, total_in_high;
    char *next_out;
    unsigned avail_out, total_out_low, total_out_high;
    void *state, *(*bzalloc)(void *, int, int), (*bzfree)(void *, void *), *opaque;
} bz_stream;

static int unpack(void) {
    static char in[1 << 16], out[1 << 18];
    void *library = dlopen("libbz2.so.1.0", RTLD_NOW);
    int (*begin)(bz_stream *, int, int) = need(library, "BZ2_bzDecompressInit");
    int (*step)(bz_stream *) = need(library, "BZ2_bzDecompress");
    bz_stream stream;
    memset(&stream, 0, sizeof stream);
    if (begin(&stream, 0, 0)) return 4;
    for (;;) {
        if (!stream.avail_in) {
            stream.next_in = in;
            stream.avail_in = (unsigned) fread(in, 1, sizeof in, stdin);
            if (!stream.avail_in) return 6;
        }
        stream.next_out = out;
        stream.avail_out = sizeof out;
        int state = step(&stream);
        if (state != 0 && state != 4) return 7;
        if (!put(out, sizeof out - stream.avail_out)) return 5;
        if (state == 4) return fflush(stdout) ? 5 : 0;
    }
}

int main(int count, char **words) {
    if (count == 2 && !strcmp(words[1], "unpack")) return unpack();
    if (count == 6 && !strcmp(words[1], "speak")) {
        return speak(words[2], atoi(words[3]), words[4], atoi(words[5]));
    }
    fprintf(stderr, "voice speak FOLDER SPEAKER LANGUAGE THREADS, or voice unpack\n");
    return 2;
}
