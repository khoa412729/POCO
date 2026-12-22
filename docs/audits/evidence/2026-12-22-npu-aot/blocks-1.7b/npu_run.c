// Runs prompts through LiteRT-LM's C API from the Android shell.
// npu_run <model.litertlm> <backend: npu|cpu|gpu> <dispatch lib dir or -> <cache dir> <prompts file: "max_tokens<TAB>text" per line> [repeat]
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdbool.h>
#include <time.h>
#include "release_copy.h"
typedef void *P;
int litert_lm_get_api_version(int*,int*,int*);const char*litert_lm_get_last_error_message(void);int litert_lm_set_min_log_level(int);
int litert_lm_engine_settings_create(const char*,const char*,const char*,const char*,P*);int litert_lm_engine_settings_set_max_num_tokens(P,int);
int litert_lm_engine_settings_set_cache_dir(P,const char*);int litert_lm_engine_settings_set_litert_dispatch_lib_dir(P,const char*);int litert_lm_engine_settings_enable_benchmark(P);
int litert_lm_engine_create(P,P*);void litert_lm_engine_delete(P);void litert_lm_engine_settings_delete(P);
int litert_lm_session_config_create(P*);int litert_lm_session_config_set_max_output_tokens(P,int);
int litert_lm_conversation_config_create(P*);int litert_lm_conversation_config_set_session_config(P,P);int litert_lm_conversation_config_set_thinking_config(P,P);
int litert_lm_thinking_config_create(P*);int litert_lm_thinking_config_set_enable_thinking(P,bool);
int litert_lm_conversation_create(P,P,P*);void litert_lm_conversation_delete(P);int litert_lm_conversation_send_message(P,const char*,const char*,P,P*);
int litert_lm_json_response_get_string(P,const char**);void litert_lm_json_response_delete(P);int litert_lm_conversation_get_benchmark_info(P,P*);void litert_lm_benchmark_info_delete(P);
int litert_lm_benchmark_info_get_time_to_first_token(P,double*);int litert_lm_benchmark_info_get_prefill_tokens_per_sec_at(P,int,double*);int litert_lm_benchmark_info_get_decode_tokens_per_sec_at(P,int,double*);
int litert_lm_benchmark_info_get_prefill_token_count_at(P,int,size_t*);int litert_lm_benchmark_info_get_decode_token_count_at(P,int,size_t*);
static double ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec*1e3+t.tv_nsec/1e6;}
static void mem(const char*w){char l[256];FILE*f=fopen("/proc/self/status","r");while(f&&fgets(l,256,f))if(!strncmp(l,"VmRSS",5)||!strncmp(l,"VmHWM",5)||!strncmp(l,"RssAnon",7)){l[strcspn(l,"\n")]=0;printf("MEM %s %s\n",w,l);}if(f)fclose(f);}
#define C(x) do{int st_=(x);if(st_){printf("ERROR %s status=%d msg=%s\n",#x,st_,litert_lm_get_last_error_message());fflush(stdout);_Exit(2);}}while(0)
int main(int n,char**a){
 if(n<6)return 1;setvbuf(stdout,0,_IOLBF,0);int x=0,y=0,z=0,rep=n>6?atoi(a[6]):1;litert_lm_set_min_log_level(0);C(litert_lm_get_api_version(&x,&y,&z));printf("API %d.%d.%d backend=%s model=%s\n",x,y,z,a[2],a[1]);
 P s=0,e=0;double t=ms();C(litert_lm_engine_settings_create(a[1],a[2],0,0,&s));C(litert_lm_engine_settings_set_max_num_tokens(s,1024));C(litert_lm_engine_settings_set_cache_dir(s,a[4]));
 if(strcmp(a[3],"-"))C(litert_lm_engine_settings_set_litert_dispatch_lib_dir(s,a[3]));C(litert_lm_engine_settings_enable_benchmark(s));C(litert_lm_engine_create(s,&e));printf("INIT_MS %.0f\n",ms()-t);release_copies();mem("after_init");
 for(int r=0;r<rep;r++){FILE*f=fopen(a[5],"r");char l[4096],m[8192];int i=0;while(f&&fgets(l,sizeof l,f)){l[strcspn(l,"\n")]=0;char*q=strchr(l,'\t');if(!q)continue;*q++=0;
  P sc=0,cc=0,th=0,cv=0,rs=0,b=0;C(litert_lm_session_config_create(&sc));C(litert_lm_session_config_set_max_output_tokens(sc,atoi(l)));C(litert_lm_conversation_config_create(&cc));C(litert_lm_conversation_config_set_session_config(cc,sc));
  C(litert_lm_thinking_config_create(&th));C(litert_lm_thinking_config_set_enable_thinking(th,false));C(litert_lm_conversation_config_set_thinking_config(cc,th));C(litert_lm_conversation_create(e,cc,&cv));
  snprintf(m,sizeof m,"{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"%s\"}]}",q);t=ms();C(litert_lm_conversation_send_message(cv,m,"{}",0,&rs));double d=ms()-t;const char*j=0;C(litert_lm_json_response_get_string(rs,&j));
  double tt=-1,pp=-1,dd=-1;size_t np=0,nd=0;C(litert_lm_conversation_get_benchmark_info(cv,&b));litert_lm_benchmark_info_get_time_to_first_token(b,&tt);litert_lm_benchmark_info_get_prefill_tokens_per_sec_at(b,0,&pp);litert_lm_benchmark_info_get_decode_tokens_per_sec_at(b,0,&dd);
  litert_lm_benchmark_info_get_prefill_token_count_at(b,0,&np);litert_lm_benchmark_info_get_decode_token_count_at(b,0,&nd);
  printf("RUN r=%d i=%d total_ms=%.0f ttft_s=%.3f prefill_tps=%.1f decode_tps=%.1f prefill_tokens=%zu decode_tokens=%zu\nOUT r=%d i=%d %s\n",r,i,d,tt,pp,dd,np,nd,r,i,j);
  litert_lm_benchmark_info_delete(b);litert_lm_json_response_delete(rs);litert_lm_conversation_delete(cv);i++;}if(f)fclose(f);}
 mem("end");litert_lm_engine_delete(e);litert_lm_engine_settings_delete(s);puts("DONE");return 0;}
