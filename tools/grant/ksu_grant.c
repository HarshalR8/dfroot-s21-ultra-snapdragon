// ksu_grant: manage /data/adb/ksu/.allowlist from the command line.
// Grant/revoke an app full root (su). Takes effect on the NEXT KernelSU load
// (the kko reads .allowlist at module init). Run as root.
//
//   ksu_grant list
//   ksu_grant add <uid> [package]     # grant app <uid> full root
//   ksu_grant rm  <uid>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "app_profile.h"

#define PATH "/data/adb/ksu/.allowlist"
#define MAGIC 0x7f4b5355u
#define VER   KSU_APP_PROFILE_VER   /* 4 */

static struct app_profile g[4096];
static int n;

static void load(void) {
    FILE *f = fopen(PATH, "rb"); if (!f) return;
    uint32_t m=0,v=0; if (fread(&m,4,1,f)!=1||m!=MAGIC){fclose(f);return;}
    if (fread(&v,4,1,f)!=1){fclose(f);return;}
    while (n < (int)(sizeof(g)/sizeof(g[0])) && fread(&g[n],sizeof(struct app_profile),1,f)==1) n++;
    fclose(f);
}
static void save(void) {
    FILE *f = fopen(PATH, "wb"); if (!f){perror("open .allowlist");exit(1);}
    uint32_t m=MAGIC, v=VER; fwrite(&m,4,1,f); fwrite(&v,4,1,f);
    for (int i=0;i<n;i++) fwrite(&g[i],sizeof(struct app_profile),1,f);
    fclose(f);
    system("chmod 0644 " PATH);
}
static int find(int uid){ for(int i=0;i<n;i++) if(g[i].curr_uid==uid) return i; return -1; }

int main(int argc, char **argv){
    load();
    if (argc>=2 && !strcmp(argv[1],"list")) {
        printf("%d entries in %s\n", n, PATH);
        for (int i=0;i<n;i++) printf("  uid=%d allow_su=%d key=%s\n", g[i].curr_uid, g[i].allow_su, g[i].key);
        return 0;
    }
    if (argc>=3 && !strcmp(argv[1],"rm")) {
        int uid=atoi(argv[2]); int i=find(uid);
        if (i<0){printf("uid %d not present\n",uid);return 0;}
        g[i]=g[--n]; save(); printf("removed uid %d (effective next load)\n",uid); return 0;
    }
    if (argc>=3 && !strcmp(argv[1],"add")) {
        int uid=atoi(argv[2]); const char *key = argc>=4?argv[3]:"cli.grant";
        int i=find(uid); if(i<0){ i=n++; memset(&g[i],0,sizeof(g[i])); }
        memset(&g[i],0,sizeof(g[i]));
        g[i].version = VER;
        strncpy(g[i].key, key, KSU_MAX_PACKAGE_NAME-1);
        g[i].curr_uid = uid;
        g[i].allow_su = true;
        g[i].rp_config.use_default = true;   /* default root profile = full root */
        /* profile_valid() rejects allow_su entries with an empty selinux_domain
         * (even when use_default is set), so a non-empty string is required.
         * The grant itself uses the global ksu_cred, so this value is only
         * validated, not applied. */
        strncpy(g[i].rp_config.profile.selinux_domain, "u:r:init:s0", KSU_SELINUX_DOMAIN-1);
        g[i].rp_config.profile.uid = 0;
        g[i].rp_config.profile.gid = 0;
        save();
        printf("granted uid %d (%s) full root (effective on next KernelSU load)\n", uid, key);
        return 0;
    }
    fprintf(stderr, "usage: ksu_grant list | add <uid> [pkg] | rm <uid>\n");
    return 2;
}
