#include <android/bitmap.h>
#include <ass/ass.h>
#include <jni.h>

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
#include <vector>

namespace {
constexpr int kMaxDimension = 2048;
constexpr int kMaxAssBytes = 1024 * 1024;
constexpr int kMaxFontBytes = 512 * 1024;
constexpr int kMaxEvents = 10000;
constexpr int kMaxImages = 1024;
// Bound composition work even if the authored frame has many overlapping masks.
constexpr int64_t kMaxMaskPixels = 24LL * 1024 * 1024;

struct Renderer {
    ASS_Library *library = ass_library_init();
    ASS_Renderer *renderer = nullptr;
    ASS_Track *track = nullptr;
    int width = 0;
    int height = 0;
    int storageWidth = 0;
    int storageHeight = 0;
    bool rendered = false;

    ~Renderer() {
        if (track) ass_free_track(track);
        if (renderer) ass_renderer_done(renderer);
        if (library) ass_library_done(library);
    }
};

bool readBytes(JNIEnv *env, jbyteArray data, int limit, std::vector<char> &output) {
    if (!data) return false;
    jsize size = env->GetArrayLength(data);
    if (size <= 0 || size > limit) return false;
    output.resize(size);
    env->GetByteArrayRegion(data, 0, size, reinterpret_cast<jbyte *>(output.data()));
    return !env->ExceptionCheck();
}

// ASS colors are RRGGBBAA with inverted alpha. Android RGBA_8888 stores
// premultiplied bytes. Blend masks in libass's returned drawing order.
void composite(uint8_t *pixels, const AndroidBitmapInfo &info, const ASS_Image &im) {
    const int left = std::max(0, im.dst_x);
    const int top = std::max(0, im.dst_y);
    const int right = static_cast<int>(std::min<int64_t>(info.width, int64_t(im.dst_x) + im.w));
    const int bottom = static_cast<int>(std::min<int64_t>(info.height, int64_t(im.dst_y) + im.h));
    if (left >= right || top >= bottom) return;

    const unsigned rgb[] = {im.color >> 24, (im.color >> 16) & 255, (im.color >> 8) & 255};
    const unsigned opacity = 255 - (im.color & 255);
    for (int y = top; y < bottom; ++y) {
        const auto *mask = im.bitmap + (y - im.dst_y) * size_t(im.stride) + (left - im.dst_x);
        auto *dst = pixels + y * size_t(info.stride) + left * 4;
        for (int x = left; x < right; ++x, ++mask, dst += 4) {
            const unsigned alpha = (*mask * opacity + 127) / 255;
            if (!alpha) continue;
            const unsigned remaining = 255 - alpha;
            for (int c = 0; c < 3; ++c)
                dst[c] = (rgb[c] * alpha + dst[c] * remaining + 127) / 255;
            dst[3] = alpha + (dst[3] * remaining + 127) / 255;
        }
    }
}

void ignoreMessage(int, const char *, va_list, void *) {}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_app_morphe_extension_youtube_patches_captions_NekoCapAssLayer_create(
        JNIEnv *env, jclass, jbyteArray input, jbyteArray font) {
    auto state = std::make_unique<Renderer>();
    if (!state->library) return 0;
    ass_set_message_cb(state->library, ignoreMessage, nullptr);
    ass_set_extract_fonts(state->library, 1);

    std::vector<char> bytes;
    if (readBytes(env, font, kMaxFontBytes, bytes))
        ass_add_font(state->library, "PlayfairDisplay.ttf", bytes.data(), bytes.size());
    if (!readBytes(env, input, kMaxAssBytes, bytes)) return 0;
    state->track = ass_read_memory(state->library, bytes.data(), bytes.size(), nullptr);
    if (!state->track || state->track->n_events <= 0 || state->track->n_events > kMaxEvents) return 0;
    state->renderer = ass_renderer_init(state->library);
    if (!state->renderer) return 0;
    ass_set_cache_limits(state->renderer, 0, 16);
    ass_set_fonts(state->renderer, "/system/fonts/Roboto-Regular.ttf", "Roboto",
                  ASS_FONTPROVIDER_NONE, nullptr, 1);
    return reinterpret_cast<jlong>(state.release());
}

extern "C" JNIEXPORT void JNICALL
Java_app_morphe_extension_youtube_patches_captions_NekoCapAssLayer_destroy(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Renderer *>(handle);
}

extern "C" JNIEXPORT jint JNICALL
Java_app_morphe_extension_youtube_patches_captions_NekoCapAssLayer_render(
        JNIEnv *env, jclass, jlong handle, jlong time, jobject target, jint storageWidth, jint storageHeight) {
    auto *state = reinterpret_cast<Renderer *>(handle);
    AndroidBitmapInfo info{};
    if (!state || AndroidBitmap_getInfo(env, target, &info) != ANDROID_BITMAP_RESULT_SUCCESS
        || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || !info.width || !info.height
        || info.width > kMaxDimension || info.height > kMaxDimension) return -1;

    bool resized = state->width != int(info.width) || state->height != int(info.height);
    if (resized) {
        state->width = info.width;
        state->height = info.height;
        ass_set_frame_size(state->renderer, state->width, state->height);
    }
    const bool storageChanged = state->storageWidth != storageWidth || state->storageHeight != storageHeight;
    if (storageChanged) {
        state->storageWidth = storageWidth;
        state->storageHeight = storageHeight;
        ass_set_storage_size(state->renderer, storageWidth, storageHeight);
    }
    int changed = 0;
    auto *images = ass_render_frame(state->renderer, state->track, time, &changed);
    if (!changed && !resized && !storageChanged && state->rendered) return 0;

    int count = 0;
    int64_t area = 0;
    for (auto *im = images; im; im = im->next) {
        area += int64_t(im->w) * im->h;
        if (++count > kMaxImages || area > kMaxMaskPixels) return -1;
    }
    state->rendered = true;
    if (!images) return 2;
    void *bitmap = nullptr;
    if (AndroidBitmap_lockPixels(env, target, &bitmap) != ANDROID_BITMAP_RESULT_SUCCESS) return -1;
    auto *pixels = static_cast<uint8_t *>(bitmap);
    std::memset(pixels, 0, size_t(info.stride) * info.height);
    for (auto *im = images; im; im = im->next) composite(pixels, info, *im);
    AndroidBitmap_unlockPixels(env, target);
    return 1;
}
