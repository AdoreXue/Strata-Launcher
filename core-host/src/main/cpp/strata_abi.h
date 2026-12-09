/*
 * Local mirror of the Strata runtime C ABI (stratum_* symbols, ABI 1.0.0).
 *
 * The launcher does not link against libstrata.so: the bridge resolves every symbol with dlsym at
 * runtime, so this header only has to describe the memory layout the kernel expects. Field order and
 * struct sizes are part of the ABI - the static_asserts at the bottom fail the build if they drift.
 *
 * Replace this file with include/strata/strata.h once the kernel repository is vendored here.
 */
#ifndef STRATA_ABI_H_
#define STRATA_ABI_H_

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef int32_t stratum_status;

#define STRATUM_OK 0
#define STRATUM_LAUNCH_DESC_VERSION 1u

typedef void (*stratum_log_fn)(int level, const char* tag, const char* message);

typedef struct stratum_runtime_config {
    uint32_t size;                  /* caller fills sizeof(stratum_runtime_config) */
    const char* native_library_dir; /* APK nativeLibraryDir, absolute */
    const char* files_dir;
    const char* cache_dir;
    int32_t api_level;              /* Build.VERSION.SDK_INT */
    stratum_log_fn log_sink;        /* may be NULL, then android log is used */
} stratum_runtime_config;

typedef struct stratum_jvm_config {
    uint32_t size;                  /* caller fills sizeof(stratum_jvm_config) */
    const char* jre_dir;            /* extracted JRE root, absolute */
    const char* class_path;         /* -Djava.class.path, may be NULL or "" */
    char* const* vm_args;           /* extra -X/-D arguments, may be NULL */
    uint32_t vm_arg_count;
    int32_t max_heap_mb;            /* <= 0 uses the JVM default */
    int32_t initial_heap_mb;
    int32_t active_processors;
} stratum_jvm_config;

typedef struct stratum_launch_desc {
    uint32_t size;                  /* sizeof(stratum_launch_desc) */
    uint32_t desc_version;          /* STRATUM_LAUNCH_DESC_VERSION */
    const char* main_class;
    const char* const* argv;        /* may be NULL when argc == 0 */
    uint32_t argc;
    uint32_t flags;                 /* must be 0 */
    const char* const* prop_keys;   /* applied with System.setProperty before main */
    const char* const* prop_values;
    uint32_t prop_count;
    uint32_t reserved0;             /* must be 0 */
} stratum_launch_desc;

typedef struct stratum_caps {
    uint32_t size;                  /* sizeof(stratum_caps) */
    int32_t api_level;
    int32_t has_adpf;
    int32_t gl_es_major;
    int32_t gl_es_minor;
    char renderer[128];
    char vendor[128];
    char gl_version[64];
} stratum_caps;

typedef stratum_status (*stratum_runtime_init_fn)(const stratum_runtime_config* config);
typedef stratum_status (*stratum_runtime_shutdown_fn)(void);
typedef stratum_status (*stratum_runtime_caps_fn)(stratum_caps* caps);
typedef stratum_status (*stratum_jvm_boot_fn)(const stratum_jvm_config* config);
typedef stratum_status (*stratum_jvm_run_main_args_fn)(const stratum_launch_desc* desc,
                                                       int32_t* out_exit_code);
typedef stratum_status (*stratum_jvm_shutdown_fn)(void);
typedef const char* (*stratum_runtime_abi_string_fn)(void);

#ifdef __cplusplus
} /* extern "C" */
#endif

#if defined(__LP64__)
static_assert(sizeof(stratum_runtime_config) == 48, "stratum_runtime_config layout changed");
static_assert(sizeof(stratum_jvm_config) == 48, "stratum_jvm_config layout changed");
static_assert(sizeof(stratum_launch_desc) == 56, "stratum_launch_desc layout changed");
static_assert(sizeof(stratum_caps) == 340, "stratum_caps layout changed");
#endif

#endif /* STRATA_ABI_H_ */
