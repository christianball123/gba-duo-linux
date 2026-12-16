/* GBADuo for Linux: Android's log calls go to stderr. */
#pragma once
#include <stdio.h>
#include <stdarg.h>
#include <stdlib.h>
#ifdef __cplusplus
extern "C" {
#endif
enum { ANDROID_LOG_UNKNOWN = 0, ANDROID_LOG_DEFAULT, ANDROID_LOG_VERBOSE, ANDROID_LOG_DEBUG, ANDROID_LOG_INFO,
       ANDROID_LOG_WARN, ANDROID_LOG_ERROR, ANDROID_LOG_FATAL, ANDROID_LOG_SILENT };
static inline int __android_log_print(int prio, const char* tag, const char* fmt, ...) {
    static const char levels[] = "??VDIWEFS";
    if (prio < ANDROID_LOG_INFO && !getenv("GBADUO_DEBUG")) return 0;
    va_list ap;
    va_start(ap, fmt);
    fprintf(stderr, "%c/%s: ", levels[prio & 7], tag ? tag : "");
    int n = vfprintf(stderr, fmt, ap);
    fputc('\n', stderr);
    va_end(ap);
    return n;
}
#ifdef __cplusplus
}
#endif
