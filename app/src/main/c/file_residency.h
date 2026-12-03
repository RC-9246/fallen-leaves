#ifndef FALLEN_FILE_RESIDENCY_H
#define FALLEN_FILE_RESIDENCY_H
#include "file_cache_common.h"
#ifdef __ANDROID__
#include <linux/mman.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <unistd.h>
#endif

enum { LEAF_PROFILE_BINS = 8, LEAF_PROFILE_HEADER = 8, LEAF_PROFILE_FIELDS = 16 };

// A read-only view includes both edge pages. The final page may be partial at EOF.
static inline int leaf_profile_window(int64_t size, int64_t requested, int64_t length, long page,
                                      off_t *start, size_t *span) {
    if (requested < 0 || requested >= size || length <= 0 || length > LEAF_SAMPLE_LIMIT || page <= 0)
        return 0;
    int64_t end = requested + (length > size - requested ? size - requested : length);
    *start = (off_t)(requested - requested % page);
    *span = (size_t)(end - *start);
    return 1;
}

static inline int leaf_profile(int fd, off_t start, size_t span, long page, int detailed,
                               int64_t values[LEAF_PROFILE_FIELDS]) {
    values[0] = start;
    values[1] = (int64_t)span;
    values[2] = page;
    for (int i = 3; i < LEAF_PROFILE_FIELDS; ++i) values[i] = -1;
    size_t pages = (span + page - 1) / page;
    size_t width = ((pages + LEAF_PROFILE_BINS - 1) / LEAF_PROFILE_BINS) * page;
    for (size_t pos = 0, i = 0; pos < span; pos += width, ++i) {
        size_t length = span - pos < width ? span - pos : width;
        int64_t count = leaf_sample(fd, start + (off_t)pos, length, (size_t)page);
        if (count < 0) return 0;
        values[LEAF_PROFILE_HEADER + i] = count;
    }
#if defined(__ANDROID__) && defined(SYS_cachestat)
    // Zygote seccomp can terminate an app for probing an unlisted syscall.
    // The standalone root helper may run outside that filter.
    if (detailed && prctl(PR_GET_SECCOMP, 0UL, 0UL, 0UL, 0UL) == 0) {
        struct cachestat_range range = {.off = (uint64_t)start, .len = (uint64_t)span};
        struct cachestat stat;
        if (syscall(SYS_cachestat, fd, &range, &stat, 0U) == 0) {
            values[3] = stat.nr_cache;
            values[4] = stat.nr_dirty;
            values[5] = stat.nr_writeback;
            values[6] = stat.nr_evicted;
            values[7] = stat.nr_recently_evicted;
        }
    }
#else
    (void)detailed;
#endif
    return 1;
}
#endif
