// ksulive: grant/revoke app root LIVE, with no reboot and no app restart.
//
// Unlike ksu_grant (which only edits /data/adb/ksu/.allowlist, read by the
// module at load), this talks to the running module via its ioctl interface:
//   1. install a KSU fd via the reboot-magic supercall (no real reboot: the
//      real reboot magic doesn't match, the module's kprobe just hands us an
//      anon-inode fd),
//   2. ioctl SET_APP_PROFILE -> ksu_set_app_profile() updates the in-kernel
//      allowlist immediately, ksu_persistent_allow_list() writes the file, and
//      ksu_mark_running_process() re-marks already-running processes -- so the
//      grant is live for apps that are already open.
//
// Must run as root in a context that can issue the reboot syscall (the df.root
// exploit root channel; an app-seccomp'd shell would be SIGSYS'd on reboot).
//
//   ksulive list                 # allowed uids (from the live kernel list)
//   ksulive check <uid>          # is <uid> granted root right now?
//   ksulive add   <uid> [pkg]    # grant full root, live
//   ksulive rm    <uid> [pkg]    # revoke (allow_su=false), live
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdbool.h>
#include <stdint.h>
#include <unistd.h>
#include <errno.h>
#include <sys/ioctl.h>
#include <sys/syscall.h>
#include <linux/types.h>

#include <uapi/supercall.h>

// Ask the module to install a KSU control fd into our fd table.
static int ksu_fd(void) {
    int fd = -1;
    syscall(__NR_reboot, (long)KSU_INSTALL_MAGIC1, (long)KSU_INSTALL_MAGIC2,
            0L, (long)&fd);
    return fd;
}

static int set_profile(int fd, int uid, const char *pkg, bool allow) {
    struct ksu_set_app_profile_cmd cmd;
    memset(&cmd, 0, sizeof(cmd));
    struct app_profile *p = &cmd.profile;
    p->version = KSU_APP_PROFILE_VER;
    strncpy(p->key, (pkg && *pkg) ? pkg : "cli.grant", KSU_MAX_PACKAGE_NAME - 1);
    p->curr_uid = uid;
    p->allow_su = allow;
    p->rp_config.use_default = true;
    // profile_valid() rejects an allow_su entry with an empty selinux_domain
    // even with use_default; the grant itself uses the global ksu_cred, so the
    // value is only validated, not applied.
    strncpy(p->rp_config.profile.selinux_domain, "u:r:init:s0",
            KSU_SELINUX_DOMAIN - 1);
    p->rp_config.profile.uid = 0;
    p->rp_config.profile.gid = 0;
    return ioctl(fd, KSU_IOCTL_SET_APP_PROFILE, &cmd);
}

static int list(int fd) {
    unsigned cap = 1024;
    size_t sz = sizeof(struct ksu_new_get_allow_list_cmd) + cap * sizeof(__u32);
    struct ksu_new_get_allow_list_cmd *c = calloc(1, sz);
    if (!c) return 1;
    c->count = (__u16)cap;
    if (ioctl(fd, KSU_IOCTL_NEW_GET_ALLOW_LIST, c) < 0) {
        perror("ioctl GET_ALLOW_LIST");
        free(c);
        return 1;
    }
    printf("allowed=%u total=%u\n", c->count, c->total_count);
    for (unsigned i = 0; i < c->count; i++)
        printf("  uid=%u\n", c->uids[i]);
    free(c);
    return 0;
}

static int check(int fd, int uid) {
    struct ksu_uid_granted_root_cmd c;
    memset(&c, 0, sizeof(c));
    c.uid = uid;
    if (ioctl(fd, KSU_IOCTL_UID_GRANTED_ROOT, &c) < 0) {
        perror("ioctl UID_GRANTED_ROOT");
        return -1;
    }
    printf("uid=%d granted=%d\n", uid, c.granted);
    return c.granted;
}

int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr,
                "usage: ksulive list | check <uid> | add <uid> [pkg] | rm <uid> [pkg]\n");
        return 2;
    }
    int fd = ksu_fd();
    if (fd < 0) {
        fprintf(stderr, "ksulive: could not get KSU fd "
                        "(module not loaded, or not root/seccomp-restricted)\n");
        return 1;
    }

    // Test aid: assume the manager's uid AFTER grabbing the fd and WITHOUT any
    // further exec, so is_manager() passes for SET. (The real app is already the
    // manager uid in-process; it never needs this.)
    if (argc >= 3 && !strcmp(argv[1], "--as")) {
        uid_t mu = (uid_t)atoi(argv[2]);
        if (setresuid(mu, mu, mu) != 0) { perror("setresuid --as"); return 1; }
        argv += 2; argc -= 2;
    }

    int rc = 0;
    if (!strcmp(argv[1], "list")) {
        rc = list(fd);
    } else if (!strcmp(argv[1], "check") && argc >= 3) {
        rc = check(fd, atoi(argv[2])) >= 0 ? 0 : 1;
    } else if (!strcmp(argv[1], "add") && argc >= 3) {
        rc = set_profile(fd, atoi(argv[2]), argc >= 4 ? argv[3] : NULL, true);
        if (rc) perror("ioctl SET_APP_PROFILE");
        else printf("granted uid %d live\n", atoi(argv[2]));
    } else if (!strcmp(argv[1], "rm") && argc >= 3) {
        rc = set_profile(fd, atoi(argv[2]), argc >= 4 ? argv[3] : NULL, false);
        if (rc) perror("ioctl SET_APP_PROFILE");
        else printf("revoked uid %d live\n", atoi(argv[2]));
    } else {
        fprintf(stderr, "bad args\n");
        rc = 2;
    }
    close(fd);
    return rc;
}
