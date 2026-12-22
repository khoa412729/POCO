// NeuronAdapter 9.2.1 keeps a private copy of every compiled network it restores (needCopyBuffer=0 exists only from version 10).
// This header wraps NeuronModel_restoreFromCompiledNetwork: when the next network is loaded, or release_copies() is called, the
// previous copy is given back with madvise(MADV_DONTNEED). By then its execution exists and its weights are in NPU memory.
// Link the program with -rdynamic, so that the dispatch library's dlsym() call resolves to the wrapper below. RELEASE_COPY=0 switches it off.
#include <dlfcn.h>
#include <pthread.h>
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
// The allocator keeps its own header at the start of the region: without this margin the process died when it freed the copy at exit.
#define RC_KEEP 65536
typedef struct{size_t a,b;}Range;static Range rc_wait[8];static int rc_n,rc_count;static size_t rc_bytes;static pthread_mutex_t rc_lock=PTHREAD_MUTEX_INITIALIZER;
static int(*rc_real)(void**,void**,const void*,size_t);
static int rc_maps(Range*r,int max){char l[512];int n=0;FILE*f=fopen("/proc/self/maps","r");while(f&&n<max&&fgets(l,512,f)){size_t a,b;char p[8],d[16];unsigned long o,i;if(sscanf(l,"%zx-%zx %7s %lx %15s %lu",&a,&b,p,&o,d,&i)==6&&!i&&p[0]=='r'&&p[1]=='w'&&p[3]=='p'&&b-a>=(4u<<20))r[n++]=(Range){a,b};}if(f)fclose(f);return n;}
static void rc_flush(void){for(int i=0;i<rc_n;i++)if(!madvise((void*)rc_wait[i].a,rc_wait[i].b-rc_wait[i].a,MADV_DONTNEED)){rc_count++;rc_bytes+=rc_wait[i].b-rc_wait[i].a;}rc_n=0;}
static void release_copies(void){pthread_mutex_lock(&rc_lock);rc_flush();pthread_mutex_unlock(&rc_lock);printf("RELEASED %d copies %zu MB\n",rc_count,rc_bytes>>20);}
static int rc_restore(void**m,void**c,const void*d,size_t z){
 static Range x[2048],y[2048];pthread_mutex_lock(&rc_lock);rc_flush();int nx=rc_maps(x,2048),st=rc_real(m,c,d,z),ny=st?0:rc_maps(y,2048);
 for(int i=0;i<ny;i++){size_t a=y[i].a;for(int k=0;k<=nx&&a<y[i].b;k++){while(k<nx&&(x[k].b<=a))k++;size_t e=k<nx&&x[k].a<y[i].b?(x[k].a>a?x[k].a:a):y[i].b;if(e-a>=z*9/10&&e-a<=z*12/10+(4u<<20)&&rc_n<8)rc_wait[rc_n++]=(Range){a+RC_KEEP,e-RC_KEEP};if(k>=nx)break;a=x[k].b;}}
 pthread_mutex_unlock(&rc_lock);return st;}
__attribute__((visibility("default"))) void*dlsym(void*h,const char*s){
 static void*(*real)(void*,const char*);if(!real)real=(void*(*)(void*,const char*))dlvsym(dlopen("libdl.so",RTLD_NOW),"dlsym","LIBC");void*r=real(h,s);const char*o=getenv("RELEASE_COPY");
 if(r&&s&&!strcmp(s,"NeuronModel_restoreFromCompiledNetwork")&&!(o&&*o=='0')){rc_real=(int(*)(void**,void**,const void*,size_t))r;return(void*)rc_restore;}return r;}
