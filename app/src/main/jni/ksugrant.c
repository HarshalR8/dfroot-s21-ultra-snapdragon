// ksugrant.c — in-app (manager process) live root grant bridge.
//
// df.root is the crowned KernelSU manager, so its own process runs at the
// manager uid and the kernel auto-installs a control fd (anon_inode:[ksu_driver])
// into it. We find that fd and ioctl it:
//   SET_APP_PROFILE  -> grant/revoke, live + persistent + re-marks running procs
//   NEW_GET_ALLOW_LIST -> current allowed uids (for toggle state)
// No reboot, no app restart, no magic-reboot (that's only for root shells).
#include <jni.h>
#include <unistd.h>
#include <fcntl.h>
#include <string.h>
#include <stdlib.h>
#include <stdbool.h>
#include <stdint.h>
#include <dirent.h>
#include <sys/ioctl.h>
#include <linux/types.h>

#include <uapi/supercall.h>

// Find the auto-installed KSU control fd in our own fd table.
static int find_ksu_fd(void) {
    DIR *d = opendir("/proc/self/fd");
    if (!d) return -1;
    struct dirent *e;
    char link[64], target[256];
    int found = -1;
    while ((e = readdir(d)) != NULL) {
        if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
        snprintf(link, sizeof(link), "/proc/self/fd/%s", e->d_name);
        ssize_t n = readlink(link, target, sizeof(target) - 1);
        if (n <= 0) continue;
        target[n] = '\0';
        if (strstr(target, "ksu_driver") != NULL) {
            found = atoi(e->d_name);
            break;
        }
    }
    closedir(d);
    return found;
}

JNIEXPORT jint JNICALL
Java_df_root_Su_nativeKsuFd(JNIEnv *env, jclass clz) {
    (void)env; (void)clz;
    return find_ksu_fd();
}

JNIEXPORT jint JNICALL
Java_df_root_Su_nativeSet(JNIEnv *env, jclass clz, jint fd, jint uid,
                          jstring jpkg, jboolean allow) {
    (void)clz;
    const char *pkg = (*env)->GetStringUTFChars(env, jpkg, NULL);
    struct ksu_set_app_profile_cmd cmd;
    memset(&cmd, 0, sizeof(cmd));
    struct app_profile *p = &cmd.profile;
    p->version = KSU_APP_PROFILE_VER;
    strncpy(p->key, (pkg && *pkg) ? pkg : "df.grant", KSU_MAX_PACKAGE_NAME - 1);
    p->curr_uid = uid;
    p->allow_su = allow ? true : false;
    p->rp_config.use_default = true;
    // profile_valid() requires a non-empty selinux_domain for allow_su entries;
    // the grant uses the global ksu_cred, so the value is only validated.
    strncpy(p->rp_config.profile.selinux_domain, "u:r:init:s0",
            KSU_SELINUX_DOMAIN - 1);
    p->rp_config.profile.uid = 0;
    p->rp_config.profile.gid = 0;
    int rc = ioctl(fd, KSU_IOCTL_SET_APP_PROFILE, &cmd);
    if (pkg) (*env)->ReleaseStringUTFChars(env, jpkg, pkg);
    return rc;
}

JNIEXPORT jintArray JNICALL
Java_df_root_Su_nativeAllowed(JNIEnv *env, jclass clz, jint fd) {
    (void)clz;
    unsigned cap = 4096;
    size_t sz = sizeof(struct ksu_new_get_allow_list_cmd) + (size_t)cap * sizeof(__u32);
    struct ksu_new_get_allow_list_cmd *lc = calloc(1, sz);
    if (!lc) return NULL;
    lc->count = (__u16)cap;
    if (ioctl(fd, KSU_IOCTL_NEW_GET_ALLOW_LIST, lc) < 0) {
        free(lc);
        return NULL;
    }
    jintArray arr = (*env)->NewIntArray(env, lc->count);
    if (arr) (*env)->SetIntArrayRegion(env, arr, 0, lc->count, (const jint *)lc->uids);
    free(lc);
    return arr;
}
