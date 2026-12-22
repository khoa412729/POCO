// Compiles one plain .tflite (one block of layers) for the phone's NPU with LiteRT's on-device compiler plugin and keeps the compiled file.
// npu_piece <in.tflite> <lib dir> <empty cache dir> <out.tflite>
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdbool.h>
#include <stdint.h>
#include <fcntl.h>
#include <unistd.h>
#include <ftw.h>
#include <time.h>
#include <sys/stat.h>
#include <sys/resource.h>
typedef struct{int type;union{bool b;int64_t i;double r;const char*s;const void*p;};}Any;typedef struct{int tag;Any value;}Opt;typedef void*P;
int LiteRtCreateEnvironment(int,const Opt*,P*);int LiteRtCreateModelFromFd(P,int,size_t,size_t,P*);int LiteRtCreateOptions(P*);int LiteRtSetOptionsHardwareAccelerators(P,int);int LiteRtCreateCompiledModel(P,P,P,P*);
int LiteRtCompiledModelIsFullyAccelerated(P,bool*);int LiteRtCompiledModelIsNonCpuFullyAccelerated(P,bool*);const char*LiteRtGetStatusString(int);
#define C(x) do{int st_=(x);if(st_){printf("ERROR %s status=%d %s\n",#x,st_,LiteRtGetStatusString(st_));fflush(stdout);_Exit(2);}}while(0)
static double ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec*1e3+t.tv_nsec/1e6;}
static char found[1024];static size_t fsz;static int walk(const char*p,const struct stat*s,int f,struct FTW*w){(void)w;if(f==FTW_F&&strstr(p,".tflite")&&(size_t)s->st_size>fsz){fsz=s->st_size;snprintf(found,sizeof found,"%s",p);}return 0;}
static void copy(int in,off_t o,size_t n,int out){static char b[1<<20];while(n){ssize_t r=pread(in,b,n<sizeof b?n:sizeof b,o);if(r<=0){puts("ERROR read");_Exit(3);}for(ssize_t p=0;p<r;){ssize_t w=write(out,b+p,r-p);if(w<=0){puts("ERROR write");_Exit(3);}p+=w;}o+=r;n-=r;}}
int main(int n,char**a){
 if(n<5)return 1;setvbuf(stdout,0,_IOLBF,0);int fd=open(a[1],O_RDONLY);struct stat st;if(fd<0||fstat(fd,&st)){puts("ERROR input");return 1;}
 Opt o[]={{0,{8,{.s=a[2]}}},{1,{8,{.s=a[2]}}},{18,{8,{.s=a[3]}}}};P env=0,m=0,op=0,cm=0;C(LiteRtCreateEnvironment(3,o,&env));C(LiteRtCreateModelFromFd(env,fd,0,st.st_size,&m));C(LiteRtCreateOptions(&op));C(LiteRtSetOptionsHardwareAccelerators(op,1|4));
 double t=ms();C(LiteRtCreateCompiledModel(env,m,op,&cm));struct rusage u;getrusage(RUSAGE_SELF,&u);bool f=0,g=0;LiteRtCompiledModelIsFullyAccelerated(cm,&f);LiteRtCompiledModelIsNonCpuFullyAccelerated(cm,&g);
 printf("COMPILE_MS %.0f cpu_s %ld peakRSS_MB %ld fully_accelerated=%d npu_only=%d\n",ms()-t,(long)(u.ru_utime.tv_sec+u.ru_stime.tv_sec),u.ru_maxrss/1024,f,g);
 nftw(a[3],walk,16,0);if(!fsz){puts("ERROR no cached compiled model");fflush(stdout);_Exit(4);}printf("CACHED %s %zu\n",found,fsz);
 int c=open(found,O_RDONLY),w=open(a[4],O_WRONLY|O_CREAT|O_TRUNC,0644);if(c<0||w<0){puts("ERROR open");_Exit(3);}copy(c,0,fsz,w);printf("WROTE %s %zu\n",a[4],fsz);fflush(stdout);_Exit(0);}
