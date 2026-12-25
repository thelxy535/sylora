#include <android/bitmap.h>
#include <jni.h>
#include <mochi2d.h>
#include <array>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <strings.h>

namespace {
// All package reads happen synchronously in open(). No pathname is opened by native code.
struct Archive {
    JNIEnv *env = nullptr;
    jobject zip = nullptr;
    jmethodID bytes = nullptr;
    jmethodID bitmap = nullptr;

    jobject get(jmethodID method, const char *path) const {
        if (!env || !path || env->ExceptionCheck()) return nullptr;
        const auto length = std::strlen(path);
        if (length > 1024) return nullptr;
        auto key = env->NewByteArray(length);
        if (!key) return nullptr;
        env->SetByteArrayRegion(key, 0, length, reinterpret_cast<const jbyte *>(path));
        auto result = env->CallObjectMethod(zip, method, key);
        env->DeleteLocalRef(key);
        return env->ExceptionCheck() ? nullptr : result;
    }

    static int32_t read(const char *path, const void **data, size_t *size, void *user) {
        auto *source = static_cast<Archive *>(user);
        auto array = static_cast<jbyteArray>(source->get(source->bytes, path));
        if (!array) return 0;
        auto *env = source->env;
        *size = env->GetArrayLength(array);
        auto *copy = static_cast<jbyte *>(std::malloc(*size));
        if (copy) env->GetByteArrayRegion(array, 0, *size, copy);
        env->DeleteLocalRef(array);
        *data = copy;
        return copy != nullptr;
    }
};

struct Pixels {
    JNIEnv *env;
    jobject bitmap;
    AndroidBitmapInfo info{};
    void *address = nullptr;
    Pixels(JNIEnv *e, jobject image) : env(e), bitmap(image) {
        if (AndroidBitmap_getInfo(env, bitmap, &info) == ANDROID_BITMAP_RESULT_SUCCESS &&
            info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) {
            AndroidBitmap_lockPixels(env, bitmap, &address);
        }
    }
    ~Pixels() { if (address) AndroidBitmap_unlockPixels(env, bitmap); }
};

// The first six entries mirror PortraitSlot, followed by body and head taps.
constexpr const char *names[][4] = {
    {"Neutral", "Normal", "日常"}, {"Replying", "Talk", "回复中"},
    {"Happy", "Smile", "开心"}, {"Sad", "Cry", "难过"},
    {"Anxious", "Worried", "不安"}, {"Tired", "Sleepy", "疲惫"},
    {"TapBody", "Tap", "触摸"}, {"TapHead", "Head", "摸头"}
};
int action(const char *name) {
    for (int i = 0; i < std::size(names); ++i) {
        for (auto label : names[i]) if (label && !strcasecmp(name, label)) return i;
    }
    return -1;
}

struct Avatar {
    Archive archive;
    m2d_package *package = nullptr;
    m2d_instance *instance = nullptr;
    m2d_animator *animator = nullptr;
    m2d_renderer *renderer = nullptr;
    std::array<m2d_texture *, 16> textures{};
    const m2d_expression *expressions[6]{};
    const m2d_motion *motions[std::size(names)]{};
    double mouth = 0;
    int current = -1;
    size_t used = 0;

    ~Avatar() {
        m2d_renderer_destroy(renderer);
        for (auto *texture : textures) m2d_texture_destroy(texture);
        m2d_animator_destroy(animator);
        m2d_instance_destroy(instance);
        m2d_package_destroy(package);
    }

    static void *allocate(size_t n, size_t alignment, void *user) {
        auto &bytes = static_cast<Avatar *>(user)->used;
        if (n > 160 * 1024 * 1024 - bytes) return nullptr;
        void *block = nullptr;
        if (posix_memalign(&block, alignment, n) != 0) return nullptr;
        bytes += n;
        return block;
    }
    static void release(void *p, size_t n, size_t, void *user) {
        static_cast<Avatar *>(user)->used -= n;
        std::free(p);
    }

    void loadActions(const m2d_settings *settings) {
        for (int i = 0; i < m2d_settings_expression_count(settings); ++i) {
            const char *name = m2d_settings_expression_name(settings, i);
            int slot = action(name);
            if (slot >= 0 && slot < 6 && !expressions[slot]) {
                m2d_package_named_expression(package, name, &expressions[slot], nullptr);
            }
        }
        for (int i = 0; i < m2d_settings_motion_group_count(settings); ++i) {
            const char *name = m2d_settings_motion_group_name(settings, i);
            const bool idle = !strcasecmp(name, "Idle");
            const int slot = action(name);
            if (!idle && (slot < 0 || motions[slot])) continue;
            m2d_motion_entry entry{};
            if (m2d_settings_motion(settings, i, 0, &entry) != M2D_OK) continue;
            const m2d_motion *clip = nullptr;
            if (m2d_package_motion(package, entry.file, &clip, nullptr) != M2D_OK) continue;
            if (idle) {
                m2d_idle_motion loop{clip, nullptr, entry.fade_in, entry.fade_out};
                m2d_animator_set_idle_motions(animator, &loop, 1);
            } else motions[slot] = clip;
        }
    }

    bool open(JNIEnv *env, jobject zip, const char *manifest) {
        auto cls = env->GetObjectClass(zip);
        archive = {env, zip, env->GetMethodID(cls, "readEntry", "([B)[B"),
                   env->GetMethodID(cls, "decodeTexture", "([B)Landroid/graphics/Bitmap;")};
        if (env->ExceptionCheck()) return false;
        m2d_file_source source{};
        source.user = &archive;
        source.read = Archive::read;
        source.release = [](const void *p, size_t, void *) { std::free(const_cast<void *>(p)); };
        m2d_allocator allocator{allocate, release, this};
        m2d_package_limits limits{32 << 20, 96 << 20};
        if (m2d_package_open_with_limits(&source, manifest, 0, &limits, &allocator, &package, nullptr) != M2D_OK) return false;
        auto *settings = m2d_package_settings(package);
        auto *model = m2d_package_model(package);
        const int count = m2d_settings_texture_count(settings);
        if (count < 1 || count > textures.size() || !m2d_model_drawable_count(model)) return false;
        for (int i = 0; i < count; ++i) {
            char *key = m2d_package_resolve(package, m2d_settings_texture(settings, i));
            auto image = archive.get(archive.bitmap, key);
            m2d_free_string(key);
            if (!image) return false;
            {
                Pixels src(env, image);
                if (!src.address || m2d_texture_create(src.address, src.info.width, src.info.height,
                    src.info.stride, &allocator, &textures[i], nullptr) != M2D_OK) return false;
            }
            env->DeleteLocalRef(image);
        }
        if (m2d_instance_create(model, &instance, nullptr) != M2D_OK ||
            m2d_animator_create(model, settings, m2d_package_physics(package), m2d_package_pose(package),
                                nullptr, &animator, nullptr) != M2D_OK) return false;
        loadActions(settings);
        // Optional: models without LipSync or ParamMouthOpenY still support all other animation.
        m2d_animator_set_live_lip_sync(animator, [](double, void *user) {
            return static_cast<Avatar *>(user)->mouth;
        }, M2D_LIP_SYNC_MAX, nullptr, this);
        archive = {};
        m2d_renderer_options options{512, 256, 1};
        return !env->ExceptionCheck() && m2d_renderer_create(model, textures.data(), count, &options,
                                                            &renderer, nullptr) == M2D_OK;
    }

    bool render(Pixels &out, double dt, int slot, float x, float y, bool tap, float level) {
        if (!out.address || slot < 0 || slot >= 6) return false;
        mouth = level;
        m2d_animator_set_look_target(animator, x, y);
        const bool changed = current != slot;
        if (changed) {
            if (expressions[slot]) m2d_animator_start_expression(animator, expressions[slot]);
            else m2d_animator_clear_expression(animator, 0.25);
            current = slot;
        }
        const auto *touch = y > 0.28f && motions[7] ? motions[7] : motions[6];
        const auto *motion = tap && touch ? touch : changed ? motions[slot] : nullptr;
        if (motion) {
            m2d_motion_start start;
            m2d_motion_start_default(&start);
            start.priority = 3;
            m2d_animator_start_motion(animator, motion, &start, nullptr);
        }
        return m2d_animator_update(animator, instance, dt, nullptr, nullptr) == M2D_OK &&
               m2d_renderer_draw(renderer, instance, nullptr, out.info.width, out.info.height,
                                 out.address, out.info.stride, nullptr) == M2D_OK;
    }
};
} // namespace

#define AVATAR(name) Java_com_companion_cc_data_theme_NativeAvatar_##name
extern "C" JNIEXPORT jlong JNICALL AVATAR(open)(JNIEnv *env, jobject, jobject zip, jbyteArray path) {
    try {
        char manifest[1025]{};
        const auto length = env->GetArrayLength(path);
        if (length > 1024) return 0;
        env->GetByteArrayRegion(path, 0, length, reinterpret_cast<jbyte *>(manifest));
        auto avatar = std::make_unique<Avatar>();
        if (avatar->open(env, zip, manifest)) return reinterpret_cast<jlong>(avatar.release());
    } catch (const std::exception &) { /* Failed allocations are reported as an unusable model. */ }
    return 0;
}
extern "C" JNIEXPORT jboolean JNICALL AVATAR(frame)(JNIEnv *env, jobject, jlong handle, jobject image,
        jdouble dt, jint slot, jfloat x, jfloat y, jboolean tap, jfloat mouth) {
    try {
        Pixels buffer(env, image);
        return reinterpret_cast<Avatar *>(handle)->render(buffer, dt, slot, x, y, tap, mouth);
    } catch (const std::exception &) { return false; }
}
extern "C" JNIEXPORT void JNICALL AVATAR(close)(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Avatar *>(handle);
}
