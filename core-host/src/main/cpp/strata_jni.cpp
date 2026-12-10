/*
 * Thin JNI bridge between the Kotlin host and the Strata runtime (libstrata.so).
 *
 * libstrata.so exports plain C symbols (stratum_*), not Java_* entry points, so the JVM cannot call it
 * directly. This library is our own entry surface: every native method lives here and forwards to the
 * kernel through function pointers resolved with dlsym. That keeps the bridge independent of the
 * launcher package name and of the kernel's link-time artefacts (we never link libstrata.so).
 */
#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <sys/time.h>

#include <cstdio>
#include <ctime>
#include <mutex>
#include <string>
#include <vector>

/* The kernel's own published header, copied verbatim from
 * strata-runtime/include/strata/. Do not invent fields here: sizeof() is part of the
 * ABI contract and the asserts below fail the build if the copy drifts. */
#include <strata/strata.h>

#define LOG_TAG "StrataJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

/* Sizes the kernel validates against the struct_size / size fields we send. */
static_assert(sizeof(stratum_runtime_config) == 48, "stratum_runtime_config layout drifted");
static_assert(sizeof(stratum_jvm_config) == 48, "stratum_jvm_config layout drifted");
static_assert(sizeof(stratum_launch_desc) == 56, "stratum_launch_desc layout drifted");
static_assert(sizeof(stratum_caps) == 340, "stratum_caps layout drifted");

/* The kernel publishes function declarations but no pointer typedefs, so the bridge names the
 * shapes it resolves with dlsym. Keep these in sync with include/strata/strata.h: a signature
 * change there must hurt here at compile time, not at call time. */
typedef stratum_status (*stratum_runtime_init_fn)(const stratum_runtime_config* cfg);
typedef void (*stratum_runtime_shutdown_fn)(void);
typedef const char* (*stratum_runtime_abi_string_fn)(void);
typedef stratum_status (*stratum_jvm_boot_fn)(const stratum_jvm_config* cfg);
typedef stratum_status (*stratum_jvm_run_main_args_fn)(const stratum_launch_desc* desc,
                                                       int32_t* out_exit_code);
typedef stratum_status (*stratum_jvm_shutdown_fn)(void);

namespace {

constexpr const char* kRuntimeLibrary = "libstrata.so";

/* Bridge-level failures, never returned by the kernel itself. */
constexpr int32_t kBridgeLibraryMissing = -100;
constexpr int32_t kBridgeSymbolMissing = -101;
constexpr int32_t kBridgeInvalidArgument = -102;

/*
 * Kernel log sink. The kernel logs through a plain function pointer, possibly from its own render or
 * JVM threads, so the file, the mutex and the flush all live here rather than in Kotlin. Without this
 * hook every native diagnostic would stop at logcat, which is exactly what made the first device
 * failure impossible to explain.
 */
std::mutex gLogMutex;
FILE* gLogFile = nullptr;
/* Optional second destination: the user-visible mirror the launcher also writes to. Kernel lines used
 * to stop at the private launch file, which is unreadable without root on a device, so a failed boot
 * left no native evidence anywhere the launcher could show. */
FILE* gMirrorFile = nullptr;

const char* levelName(int level) {
    switch (level) {
        case 2: return "verbose";
        case 3: return "debug";
        case 4: return "info";
        case 5: return "warn";
        case 6: return "error";
        default: return "log";
    }
}

void kernelLogSink(int level, const char* message) {
    if (message == nullptr) {
        return;
    }
    /* Keep logcat usable too: a bridge bug must never swallow the only copy of a message. */
    __android_log_print(level >= 5 ? ANDROID_LOG_WARN : ANDROID_LOG_INFO, "StrataKernel", "%s", message);
    std::lock_guard<std::mutex> guard(gLogMutex);
    if (gLogFile == nullptr) {
        return;
    }
    struct timeval now {};
    gettimeofday(&now, nullptr);
    struct tm localTime {};
    const time_t seconds = now.tv_sec;
    localtime_r(&seconds, &localTime);
    char stamp[32];
    strftime(stamp, sizeof(stamp), "%Y-%m-%d %H:%M:%S", &localTime);
    char line[1200];
    snprintf(line, sizeof(line), "%s.%03ld [kernel:%s] %s", stamp,
             static_cast<long>(now.tv_usec / 1000), levelName(level), message);
    if (gLogFile != nullptr) {
        fprintf(gLogFile, "%s\n", line);
        fflush(gLogFile);
    }
    if (gMirrorFile != nullptr) {
        fprintf(gMirrorFile, "%s\n", line);
        fflush(gMirrorFile);
    }
}

int32_t openLogFile(const std::string& path) {
    if (path.empty()) {
        return kBridgeInvalidArgument;
    }
    std::lock_guard<std::mutex> guard(gLogMutex);
    if (gLogFile != nullptr) {
        fflush(gLogFile);
        fclose(gLogFile);
        gLogFile = nullptr;
    }
    gLogFile = fopen(path.c_str(), "a");
    if (gLogFile == nullptr) {
        LOGE("cannot open the launch log at %s", path.c_str());
        return kBridgeInvalidArgument;
    }
    return 0;
}

int32_t openMirrorFile(const std::string& path) {
    std::lock_guard<std::mutex> guard(gLogMutex);
    if (gMirrorFile != nullptr) {
        fflush(gMirrorFile);
        fclose(gMirrorFile);
        gMirrorFile = nullptr;
    }
    if (path.empty()) {
        /* An empty path simply disables the mirror; the private file keeps working. */
        return 0;
    }
    gMirrorFile = fopen(path.c_str(), "a");
    if (gMirrorFile == nullptr) {
        LOGE("cannot open the mirror log at %s", path.c_str());
        return kBridgeInvalidArgument;
    }
    return 0;
}

/*
 * HotSpot writes System.err (and every uncaught stack trace, and ExceptionDescribe) to file
 * descriptor 2, which is /dev/null inside an Android app. A failed main therefore left no trace
 * anywhere: the launcher only sees the kernel's status code. Pointing fd 1 and 2 at a real file
 * before the VM boots makes those Java-side diagnostics readable on the device.
 */
int32_t redirectStdio(const std::string& path) {
    if (path.empty()) {
        return kBridgeInvalidArgument;
    }
    FILE* out = ::freopen(path.c_str(), "a", stdout);
    FILE* err = ::freopen(path.c_str(), "a", stderr);
    if (out == nullptr || err == nullptr) {
        LOGE("cannot redirect stdio to %s", path.c_str());
        return kBridgeInvalidArgument;
    }
    setvbuf(stdout, nullptr, _IOLBF, 0);
    setvbuf(stderr, nullptr, _IOLBF, 0);
    return 0;
}

struct Abi {
    void* handle = nullptr;
    stratum_runtime_init_fn runtimeInit = nullptr;
    stratum_runtime_shutdown_fn runtimeShutdown = nullptr;
    stratum_jvm_boot_fn jvmBoot = nullptr;
    stratum_jvm_run_main_args_fn jvmRunMainArgs = nullptr;
    stratum_jvm_shutdown_fn jvmShutdown = nullptr;
    stratum_runtime_abi_string_fn abiString = nullptr;
    int32_t error = 0;
};

Abi& abi() {
    static Abi instance;
    return instance;
}

/** Strings and the const char* array handed to the kernel; kept alive for the call. */
struct StringList {
    std::vector<std::string> storage;
    std::vector<char*> mutablePointers;
    std::vector<const char*> constPointers;

    void finish() {
        mutablePointers.reserve(storage.size());
        constPointers.reserve(storage.size());
        for (auto& value : storage) {
            mutablePointers.push_back(value.data());
            constPointers.push_back(value.c_str());
        }
    }

    bool empty() const { return constPointers.empty(); }
    uint32_t count() const { return static_cast<uint32_t>(constPointers.size()); }
    const char* const* constData() const { return empty() ? nullptr : constPointers.data(); }
    char* const* mutableData() const { return empty() ? nullptr : mutablePointers.data(); }
};

std::string toStd(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return {};
    }
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return {};
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

void readList(JNIEnv* env, jobjectArray array, StringList* out) {
    if (array == nullptr) {
        return;
    }
    const jsize count = env->GetArrayLength(array);
    out->storage.reserve(static_cast<size_t>(count));
    for (jsize index = 0; index < count; ++index) {
        auto element = static_cast<jstring>(env->GetObjectArrayElement(array, index));
        out->storage.push_back(toStd(env, element));
        if (element != nullptr) {
            env->DeleteLocalRef(element);
        }
    }
    out->finish();
}

int32_t resolveAbi() {
    Abi& state = abi();
    if (state.handle != nullptr && state.jvmBoot != nullptr) {
        return 0;
    }
    if (state.error != 0) {
        return state.error;
    }
    if (state.handle == nullptr) {
        /* System.loadLibrary("strata") already mapped the library, so prefer the loaded copy. */
        state.handle = dlopen(kRuntimeLibrary, RTLD_NOW | RTLD_NOLOAD);
        if (state.handle == nullptr) {
            state.handle = dlopen(kRuntimeLibrary, RTLD_NOW | RTLD_LOCAL);
        }
    }
    if (state.handle == nullptr) {
        LOGE("libstrata.so is not loaded: %s", dlerror());
        state.error = kBridgeLibraryMissing;
        return state.error;
    }

    state.runtimeInit =
            reinterpret_cast<stratum_runtime_init_fn>(dlsym(state.handle, "stratum_runtime_init"));
    state.runtimeShutdown = reinterpret_cast<stratum_runtime_shutdown_fn>(
            dlsym(state.handle, "stratum_runtime_shutdown"));
    state.jvmBoot = reinterpret_cast<stratum_jvm_boot_fn>(dlsym(state.handle, "stratum_jvm_boot"));
    state.jvmRunMainArgs = reinterpret_cast<stratum_jvm_run_main_args_fn>(
            dlsym(state.handle, "stratum_jvm_run_main_args"));
    state.jvmShutdown =
            reinterpret_cast<stratum_jvm_shutdown_fn>(dlsym(state.handle, "stratum_jvm_shutdown"));
    state.abiString = reinterpret_cast<stratum_runtime_abi_string_fn>(
            dlsym(state.handle, "stratum_runtime_abi_string"));

    if (state.runtimeInit == nullptr || state.jvmBoot == nullptr ||
        state.jvmRunMainArgs == nullptr || state.jvmShutdown == nullptr) {
        LOGE("libstrata.so does not export the expected C ABI");
        state.error = kBridgeSymbolMissing;
        return state.error;
    }
    LOGI("strata C ABI resolved");
    return 0;
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_strata_launcher_core_jni_StrataNative_nativeRuntimeInit(
        JNIEnv* env, jobject, jstring nativeLibraryDir, jstring filesDir, jstring cacheDir,
        jint apiLevel) {
    const int32_t resolved = resolveAbi();
    if (resolved != 0) {
        return resolved;
    }
    const std::string libraryDir = toStd(env, nativeLibraryDir);
    const std::string files = toStd(env, filesDir);
    const std::string cache = toStd(env, cacheDir);

    stratum_runtime_config config{};
    config.size = sizeof(stratum_runtime_config);
    config.native_library_dir = libraryDir.c_str();
    config.files_dir = files.c_str();
    config.cache_dir = cache.c_str();
    config.api_level = static_cast<int32_t>(apiLevel);
    /* Non-null even before a trace file exists: the sink itself decides whether it can write. */
    config.log_sink = &kernelLogSink;
    return abi().runtimeInit(&config);
}

JNIEXPORT jint JNICALL
Java_com_strata_launcher_core_jni_StrataNative_nativeRuntimeShutdown(JNIEnv*,
                                                                                   jobject) {
    Abi& state = abi();
    if (state.runtimeShutdown == nullptr) {
        return 0;
    }
    /* stratum_runtime_shutdown returns void: it reports nothing, so there is nothing to forward. */
    state.runtimeShutdown();
    return 0;
}

JNIEXPORT jint JNICALL Java_com_strata_launcher_core_jni_StrataNative_nativeJvmBoot(
        JNIEnv* env, jobject, jstring jreDir, jstring classPath, jobjectArray vmArgs,
        jint maxHeapMb, jint initialHeapMb, jint activeProcessors) {
    const int32_t resolved = resolveAbi();
    if (resolved != 0) {
        return resolved;
    }
    const std::string jre = toStd(env, jreDir);
    const std::string classpath = toStd(env, classPath);
    StringList arguments;
    readList(env, vmArgs, &arguments);

    stratum_jvm_config config{};
    config.size = sizeof(stratum_jvm_config);
    config.jre_dir = jre.c_str();
    config.class_path = classpath.c_str();
    config.vm_args = arguments.mutableData();
    config.vm_arg_count = arguments.count();
    config.max_heap_mb = static_cast<int32_t>(maxHeapMb);
    config.initial_heap_mb = static_cast<int32_t>(initialHeapMb);
    config.active_processors = static_cast<int32_t>(activeProcessors);
    return abi().jvmBoot(&config);
}

JNIEXPORT jint JNICALL
Java_com_strata_launcher_core_jni_StrataNative_nativeJvmRunMainArgs(
        JNIEnv* env, jobject, jstring mainClass, jobjectArray argv, jobjectArray propertyKeys,
        jobjectArray propertyValues, jintArray outExitCode) {
    const int32_t resolved = resolveAbi();
    if (resolved != 0) {
        return resolved;
    }
    const std::string entryPoint = toStd(env, mainClass);
    StringList arguments;
    readList(env, argv, &arguments);
    StringList keys;
    readList(env, propertyKeys, &keys);
    StringList values;
    readList(env, propertyValues, &values);

    int32_t exitCode = -1;
    stratum_launch_desc desc{};
    desc.size = sizeof(stratum_launch_desc);
    desc.desc_version = STRATUM_LAUNCH_DESC_VERSION;
    desc.main_class = entryPoint.c_str();
    desc.argv = arguments.constData();
    desc.argc = arguments.count();
    desc.flags = 0;
    desc.prop_keys = keys.constData();
    desc.prop_values = values.constData();
    desc.prop_count = keys.count() < values.count() ? keys.count() : values.count();
    desc.reserved0 = 0;

    const int32_t status = abi().jvmRunMainArgs(&desc, &exitCode);
    if (outExitCode != nullptr && env->GetArrayLength(outExitCode) > 0) {
        const jint value = static_cast<jint>(exitCode);
        env->SetIntArrayRegion(outExitCode, 0, 1, &value);
    }
    return status;
}

JNIEXPORT jint JNICALL
Java_com_strata_launcher_core_jni_StrataNative_nativeJvmShutdown(JNIEnv*, jobject) {
    Abi& state = abi();
    if (state.jvmShutdown == nullptr) {
        return 0;
    }
    return state.jvmShutdown();
}

JNIEXPORT jint JNICALL Java_com_strata_launcher_core_jni_StrataNative_nativeStartFileLog(
        JNIEnv* env, jobject, jstring path) {
    return openLogFile(toStd(env, path));
}

JNIEXPORT jint JNICALL Java_com_strata_launcher_core_jni_StrataNative_nativeStartMirrorLog(
        JNIEnv* env, jobject, jstring path) {
    return openMirrorFile(toStd(env, path));
}

JNIEXPORT jint JNICALL Java_com_strata_launcher_core_jni_StrataNative_nativeRedirectStdio(
        JNIEnv* env, jobject, jstring path) {
    return redirectStdio(toStd(env, path));
}

JNIEXPORT jstring JNICALL
Java_com_strata_launcher_core_jni_StrataNative_nativeAbiString(JNIEnv* env, jobject) {
    if (resolveAbi() != 0) {
        return nullptr;
    }
    Abi& state = abi();
    if (state.abiString == nullptr) {
        return nullptr;
    }
    const char* value = state.abiString();
    if (value == nullptr) {
        return nullptr;
    }
    return env->NewStringUTF(value);
}

}  // extern "C"
