/*
 * pinlock — keep critical daemons' pages resident so they survive screen-off.
 *
 * Why this exists:
 *   The DirtyFrag exploit leaves the page cache in an inconsistent state. While
 *   the phone is locked/idle the kernel reclaims clean file-backed (executable)
 *   pages of long-lived daemons; when those pages are later re-faulted from disk
 *   the read fails (I/O error / SIGBUS). On this device ueventd and vold die that
 *   way, and vold has init's `reboot_on_failure`, so the phone reboots. Confirmed
 *   from /sys/class/sec/sec_hw_param/extra_info (RR=KP, PANIC=init, SIGBUS/execv
 *   I/O error on ueventd + vold).
 *
 * What it does:
 *   mmap()s each given binary read-only (MAP_SHARED, so it references the very
 *   same page-cache pages the daemon's text mapping uses), then mlockall()s the
 *   whole address space (MCL_CURRENT|MCL_FUTURE). That moves those pages onto the
 *   unevictable LRU so vmscan can never reclaim them — the daemon therefore never
 *   re-faults its text from disk, so the corrupt refault never happens. mlockall
 *   also locks pinlock's own pages, so the pinner itself can't be reclaimed and
 *   SIGBUS. Costs only RAM (a few MB); the phone still suspends normally, so no
 *   battery impact.
 *
 * Usage:   pinlock <file> [file ...]
 *   Non-existent / unreadable paths are skipped, so passing a superset is safe.
 *   Stays resident forever (the locks hold only while this process lives); run it
 *   detached (setsid … &) as root after the exploit/mrun mounts. Writes its pid to
 *   /data/adb/ksu/pinlock.pid so a re-run can replace the old instance.
 *
 * Build:   aarch64 static, NDK r28:
 *   CC=<NDK>/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android35-clang
 *   $CC -static -O2 -o pinlock pinlock.c
 */
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <errno.h>
#include <signal.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/resource.h>

int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "usage: %s <file> [file ...]\n", argv[0]);
        return 2;
    }

    /* Survive the launching (exploit) shell going away. */
    signal(SIGHUP, SIG_IGN);
    signal(SIGPIPE, SIG_IGN);

    /* Root + CAP_IPC_LOCK bypasses RLIMIT_MEMLOCK, but lift it anyway. */
    struct rlimit rl = { RLIM_INFINITY, RLIM_INFINITY };
    setrlimit(RLIMIT_MEMLOCK, &rl);

    size_t total = 0;
    int mapped = 0;
    for (int i = 1; i < argc; i++) {
        int fd = open(argv[i], O_RDONLY | O_CLOEXEC);
        if (fd < 0) {
            fprintf(stderr, "pinlock: skip %s: open: %s\n", argv[i], strerror(errno));
            continue;
        }
        struct stat st;
        if (fstat(fd, &st) < 0 || st.st_size <= 0) {
            fprintf(stderr, "pinlock: skip %s: fstat\n", argv[i]);
            close(fd);
            continue;
        }
        size_t len = (size_t)st.st_size;
        /* MAP_SHARED PROT_READ: same physical page-cache pages as the daemon's
           own text mapping; read access is enough to pin them. */
        void *p = mmap(NULL, len, PROT_READ, MAP_SHARED, fd, 0);
        close(fd); /* the mapping holds its own reference */
        if (p == MAP_FAILED) {
            fprintf(stderr, "pinlock: skip %s: mmap: %s\n", argv[i], strerror(errno));
            continue;
        }
        fprintf(stderr, "pinlock: mapped %s (%zu KB)\n", argv[i], len / 1024);
        total += len;
        mapped++;
    }
    if (mapped == 0) {
        fprintf(stderr, "pinlock: nothing mapped, exiting\n");
        return 1;
    }

    /* Lock everything resident + unevictable: the daemon text pages above plus
       pinlock's own pages. Everything is already mapped, so MCL_CURRENT is
       enough (MCL_FUTURE would only inflate VmLck with the static binary's
       virtual reservation). */
    if (mlockall(MCL_CURRENT) < 0) {
        fprintf(stderr, "pinlock: mlockall: %s\n", strerror(errno));
        return 1;
    }
    fprintf(stderr, "pinlock: locked %d file(s), ~%zu KB resident\n",
            mapped, total / 1024);

    FILE *pf = fopen("/data/adb/ksu/pinlock.pid", "w");
    if (pf) {
        fprintf(pf, "%d\n", (int)getpid());
        fclose(pf);
    }

    /* Hold the locks for the lifetime of the (temporary) root session. */
    for (;;)
        pause();
    return 0;
}
