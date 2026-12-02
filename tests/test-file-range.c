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
#include "../app/src/main/c/file_cache_common.h"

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
}

int main(void) {
    check(4096);
    check(16384);
    check(65536);
    puts("File cache intervals: base pages 4/16/64 KiB, EOF, overflow, and size limits passed.");
    return 0;
}
