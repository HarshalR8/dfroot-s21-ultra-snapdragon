#include <unistd.h>
#include <stdlib.h>
#include <stdio.h>
int main(int argc,char**argv){
    int uid=atoi(argv[1]);
    setresgid(uid,uid,uid); setgroups(0,NULL); setresuid(uid,uid,uid);
    execvp(argv[2],&argv[2]);
    perror("exec"); return 127;
}
