#include <unistd.h>
#include <stdlib.h>
#include <stdio.h>
#include <grp.h>
#include <errno.h>
#include <string.h>
#include <sys/prctl.h>
int main(int argc,char**argv){
    uid_t uid=atoi(argv[1]);
    int ng=setgroups(0,NULL); if(ng) fprintf(stderr,"setgroups: %s\n",strerror(errno));
    int rg=setresgid(uid,uid,uid); if(rg) fprintf(stderr,"setresgid: %s\n",strerror(errno));
    int ru=setresuid(uid,uid,uid); if(ru) fprintf(stderr,"setresuid: %s\n",strerror(errno));
    fprintf(stderr,"after: uid=%d euid=%d (wanted %d)\n",getuid(),geteuid(),uid);
    execvp(argv[2],&argv[2]);
    perror("exec"); return 127;
}
