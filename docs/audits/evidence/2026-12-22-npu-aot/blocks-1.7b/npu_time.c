// Times one compiled block of layers (.tflite with NPU bytecode) on the phone's NPU. Inputs are fixed pseudo-random bytes: this measures time and memory, not answers.
// npu_time <compiled.tflite> <lib dir> <runs> [drop]: with "drop", give the runtime's private copy of the bytecode back to the system after loading, then compare the outputs of the same input before and after
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdbool.h>
#include <stdint.h>
#include <fcntl.h>
#include <unistd.h>
#include <time.h>
#include <sys/stat.h>
#include <sys/mman.h>
#include "release_copy.h"
typedef struct{int type;union{bool b;int64_t i;double r;const char*s;const void*p;};}Any;typedef struct{int tag;Any value;}Opt;typedef void*P;
typedef struct{int et;struct{unsigned rank:7,st:1;int32_t d[8];uint32_t s[8];}l;}RT;
int LiteRtCreateEnvironment(int,const Opt*,P*);int LiteRtCreateModelFromFd(P,int,size_t,size_t,P*);int LiteRtCreateOptions(P*);int LiteRtSetOptionsHardwareAccelerators(P,int);int LiteRtCreateCompiledModel(P,P,P,P*);
int LiteRtCompiledModelIsFullyAccelerated(P,bool*);const char*LiteRtGetStatusString(int);
int LiteRtGetModelSignature(P,size_t,P*);int LiteRtGetNumSignatureInputs(P,size_t*);int LiteRtGetNumSignatureOutputs(P,size_t*);int LiteRtGetSignatureInputTensorByIndex(P,size_t,P*);int LiteRtGetSignatureOutputTensorByIndex(P,size_t,P*);int LiteRtGetRankedTensorType(P,RT*);
int LiteRtGetCompiledModelInputBufferRequirements(P,size_t,size_t,P*);int LiteRtGetCompiledModelOutputBufferRequirements(P,size_t,size_t,P*);int LiteRtCreateManagedTensorBufferFromRequirements(P,const RT*,P,P*);int LiteRtGetTensorBufferSize(P,size_t*);int LiteRtLockTensorBuffer(P,void**,int);int LiteRtUnlockTensorBuffer(P);int LiteRtRunCompiledModel(P,size_t,size_t,P*,size_t,P*);
#define C(x) do{int st_=(x);if(st_){printf("ERROR %s status=%d %s\n",#x,st_,LiteRtGetStatusString(st_));fflush(stdout);_Exit(2);}}while(0)
static double ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec*1e3+t.tv_nsec/1e6;}
static long avail(void){char l[128];long v=0;FILE*f=fopen("/proc/meminfo","r");while(f&&fgets(l,128,f))if(sscanf(l,"MemAvailable: %ld",&v)==1)break;if(f)fclose(f);return v/1024;}
static void stage(const char*w){usleep(300000);char l[128];FILE*f=fopen("/proc/self/status","r");printf("STAGE %s avail_MB %ld",w,avail());while(f&&fgets(l,128,f)){long v;char k[32];if(sscanf(l,"%31[^:]: %ld",k,&v)==2&&(!strcmp(k,"RssAnon")||!strcmp(k,"RssFile")||!strcmp(k,"RssShmem")))printf(" %s %ld",k,v/1024);}if(f)fclose(f);puts("");}
static uint64_t sum(P*b,size_t n){uint64_t h=1469598103934665603ull;for(size_t i=0;i<n;i++){size_t z=0;void*p=0;C(LiteRtGetTensorBufferSize(b[i],&z));C(LiteRtLockTensorBuffer(b[i],&p,0));for(size_t k=0;k<z;k++)h=(h^((uint8_t*)p)[k])*1099511628211ull;C(LiteRtUnlockTensorBuffer(b[i]));}return h;}
static void drop(size_t want){char l[512];FILE*f=fopen("/proc/self/maps","r");while(f&&fgets(l,512,f)){size_t a,b;char pr[8];unsigned long off,ino;char dev[16];if(sscanf(l,"%zx-%zx %7s %lx %15s %lu",&a,&b,pr,&off,dev,&ino)==6&&!ino&&b-a>=want*9/10&&b-a<=want*12/10+(1<<22)){int r=madvise((void*)a,b-a,MADV_DONTNEED);printf("DROP %zu MB %s rc %d\n",(b-a)>>20,pr,r);}}if(f)fclose(f);}
static int cmp(const void*a,const void*b){double x=*(double*)a-*(double*)b;return x<0?-1:x>0;}
int main(int n,char**a){
 if(n<4)return 1;setvbuf(stdout,0,_IOLBF,0);int fd=open(a[1],O_RDONLY),N=atoi(a[3]);struct stat st;if(fd<0||fstat(fd,&st)||N<1||N>200){puts("ERROR input");return 1;}
 Opt o[]={{1,{8,{.s=a[2]}}}};P env=0,m=0,op=0,cm=0,sg=0,in[32],out[32];size_t ni=0,no=0;long m0=avail();C(LiteRtCreateEnvironment(1,o,&env));C(LiteRtCreateModelFromFd(env,fd,0,st.st_size,&m));C(LiteRtCreateOptions(&op));C(LiteRtSetOptionsHardwareAccelerators(op,1|4));
 stage("start");double t=ms();C(LiteRtCreateCompiledModel(env,m,op,&cm));double ld=ms()-t;stage("loaded");release_copies();stage("released");bool f=0;LiteRtCompiledModelIsFullyAccelerated(cm,&f);
 C(LiteRtGetModelSignature(m,0,&sg));C(LiteRtGetNumSignatureInputs(sg,&ni));C(LiteRtGetNumSignatureOutputs(sg,&no));if(ni>32||no>32)return 1;
 for(size_t i=0;i<ni;i++){P x,r;RT y;C(LiteRtGetSignatureInputTensorByIndex(sg,i,&x));C(LiteRtGetRankedTensorType(x,&y));C(LiteRtGetCompiledModelInputBufferRequirements(cm,0,i,&r));C(LiteRtCreateManagedTensorBufferFromRequirements(env,&y,r,&in[i]));size_t z=0;void*h=0;C(LiteRtGetTensorBufferSize(in[i],&z));C(LiteRtLockTensorBuffer(in[i],&h,1));{uint8_t*q=h;uint32_t r=2463534242u+(uint32_t)i;for(size_t k=0;k<z;k++){r^=r<<13;r^=r>>17;r^=r<<5;q[k]=(uint8_t)r;}}C(LiteRtUnlockTensorBuffer(in[i]));}
 for(size_t i=0;i<no;i++){P x,r;RT y;C(LiteRtGetSignatureOutputTensorByIndex(sg,i,&x));C(LiteRtGetRankedTensorType(x,&y));C(LiteRtGetCompiledModelOutputBufferRequirements(cm,0,i,&r));C(LiteRtCreateManagedTensorBufferFromRequirements(env,&y,r,&out[i]));}
 stage("buffers");double v[200];for(int k=0;k<N;k++){t=ms();C(LiteRtRunCompiledModel(cm,0,ni,in,no,out));v[k]=ms()-t;}double first=v[0];stage("ran");if(n>4){uint64_t h0=sum(out,no);C(LiteRtRunCompiledModel(cm,0,ni,in,no,out));uint64_t h1=sum(out,no);drop(st.st_size);stage("dropped");for(int k=0;k<N;k++)C(LiteRtRunCompiledModel(cm,0,ni,in,no,out));uint64_t h2=sum(out,no);printf("SAME repeat=%d after_drop=%d %016llx\n",h0==h1,h1==h2,(unsigned long long)h2);}posix_fadvise(fd,0,0,POSIX_FADV_DONTNEED);stage("file_cache_dropped");long m1=avail();qsort(v,N,sizeof*v,cmp);
 printf("SUM %016llx\n",(unsigned long long)sum(out,no));printf("TIME %s load_ms %.0f npu=%d in %zu out %zu runs %d first_ms %.1f min_ms %.1f median_ms %.1f max_ms %.1f avail_MB %ld->%ld\n",strrchr(a[1],'/')?strrchr(a[1],'/')+1:a[1],ld,f,ni,no,N,first,v[0],v[N/2],v[N-1],m0,m1);fflush(stdout);_Exit(0);}
