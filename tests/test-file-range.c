// cc -std=gnu11 -Wall -Wextra -Werror tests/test-file-range.c -o /tmp/leaf-range-test
#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <sys/mman.h>
#ifdef __APPLE__
#define st_mtim st_mtimespec
#define st_ctim st_ctimespec
#define mincore(address, len, vec) (mincore)(address, len, (char *)(vec))
#endif
#include "../app/src/main/c/file_residency.h"

static void check(long page) {
    off_t start = -1;
    size_t span = 0;
    int64_t size = 10LL * page + 99;
    assert(leaf_page_range(size, page - 1, 2LL * page + 3, page, &start, &span));
    assert(start == page && span == 2ULL * page);
    assert(leaf_page_range(size, 9LL * page, 2LL * page, page, &start, &span));
    assert(start == 9LL * page && span == (size_t)page);
    assert(!leaf_page_range(size, 10LL * page, page, page, &start, &span));
    assert(!leaf_page_range(size, size, page, page, &start, &span));
    assert(!leaf_page_range(size, -1, page, page, &start, &span));
    assert(!leaf_page_range(size, 0, 0, page, &start, &span));
    assert(!leaf_page_range(size, 0, LEAF_SAMPLE_LIMIT + 1, page, &start, &span));
    assert(!leaf_page_range(INT64_MAX, INT64_MAX - 1, page, page, &start, &span));
    int64_t end = INT64_MAX - INT64_MAX % page;
    assert(leaf_page_range(INT64_MAX, end - page, 3LL * page, page, &start, &span));
    assert(start == end - page && span == (size_t)page);
    assert(leaf_profile_window(size, page-1, 2, page, &start, &span));
    assert(start == 0 && span == (size_t)page + 1);
    assert(leaf_profile_window(size, size-1, LEAF_SAMPLE_LIMIT, page, &start, &span));
    assert(start == 10LL*page && span == 99);
    assert(leaf_profile_window(1, 0, 1024, page, &start, &span) && start == 0 && span == 1);
    assert(leaf_profile_window(INT64_MAX, INT64_MAX-1, LEAF_SAMPLE_LIMIT, page, &start, &span));
    assert(start == end && span == (size_t)(INT64_MAX-end));
    assert(!leaf_profile_window(size, size, 1, page, &start, &span));
    assert(!leaf_profile_window(size, 0, LEAF_SAMPLE_LIMIT+1, page, &start, &span));
}

int main(void) {
    check(4096);
    check(16384);
    check(65536);
    puts("File cache intervals: base pages 4/16/64 KiB, EOF, overflow, and size limits passed.");
    return 0;
}
