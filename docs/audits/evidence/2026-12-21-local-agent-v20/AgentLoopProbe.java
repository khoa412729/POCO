package local.poco.research;
import android.app.Activity; import android.os.Bundle; import android.os.Process; import android.util.Log; import android.widget.TextView;
import com.google.mlkit.genai.prompt.*; import com.google.mlkit.genai.prompt.java.GenerativeModelFutures;
import com.google.mlkit.genai.common.*; import com.google.mlkit.genai.schema.tools.*;
import java.util.*; import java.util.concurrent.TimeUnit; import java.io.*; import java.nio.file.Files;
import org.json.JSONArray; import org.json.JSONObject;

/**
 * Research-only (v20). Data-driven local agent loop: goal, system text, tool declarations and loop options are read from
 * files/task_<run>.json, so new tasks and tool sets need no rebuild. Tool execution is delegated to an external dispatcher
 * through req20_/res20_ files (same transport as v18/v19). No INTERNET permission. Checkpoints every turn (ckpt_<run>.json)
 * and can resume in a new process from that checkpoint. Not a production component.
 */
public class AgentLoopProbe extends Activity {
 static final String TAG="POCO_AGENT20"; TextView view;
 void rec(String s){Log.i(TAG,s); runOnUiThread(()->view.append(s+"\n"));}
 @Override public void onCreate(Bundle b){super.onCreate(b);view=new TextView(this);view.setText("POCO AI Research v20 - data-driven local agent loop\n");setContentView(view);
  String run=getIntent().getStringExtra("run"); if(run==null||!run.matches("[a-f0-9]{32}")){rec("No experiment run ID");return;}
  new Thread(()->{try{JSONObject task=readJson(new File(getFilesDir(),"task_"+run+".json"));
    ModelConfig.Builder mb=new ModelConfig.Builder();mb.setReleaseStage(ModelReleaseStage.PREVIEW);mb.setPreference("FULL".equals(task.optString("model_pref","FAST"))?ModelPreference.FULL:ModelPreference.FAST);
    GenerationConfig.Builder gb=new GenerationConfig.Builder();gb.setModelConfig(mb.build());long t0=System.nanoTime();GenerativeModel model=Generation.INSTANCE.getClient(gb.build());
    rec("INIT_CLIENT_MS="+((System.nanoTime()-t0)/1000000));
    try{loop(model,run,task);}finally{model.close();}}catch(Throwable e){rec("ERROR="+e);}rec("ALL_DONE "+run);}).start();
 }
 static JSONObject readJson(File f)throws Exception{return new JSONObject(new String(Files.readAllBytes(f.toPath()),"UTF-8"));}
 void atomicWrite(File dest,String text)throws IOException{File tmp=new File(dest.getPath()+".tmp");Files.write(tmp.toPath(),text.getBytes("UTF-8"));if(!tmp.renameTo(dest))throw new IOException("rename "+dest);}
 static String argString(FunctionArgValue v){
  if(v instanceof FunctionArgValue.StringValue)return ((FunctionArgValue.StringValue)v).getValue();
  if(v instanceof FunctionArgValue.IntValue)return String.valueOf(((FunctionArgValue.IntValue)v).getValue());
  if(v instanceof FunctionArgValue.LongValue)return String.valueOf(((FunctionArgValue.LongValue)v).getValue());
  if(v instanceof FunctionArgValue.DoubleValue)return String.valueOf(((FunctionArgValue.DoubleValue)v).getValue());
  if(v instanceof FunctionArgValue.BoolValue)return String.valueOf(((FunctionArgValue.BoolValue)v).getValue());
  return String.valueOf(v);}
 static Map<String,Object> flat(JSONObject o)throws Exception{Map<String,Object> m=new LinkedHashMap<>();Iterator<String> it=o.keys();while(it.hasNext()){String k=it.next();Object v=o.get(k);m.put(k,(v instanceof JSONObject||v instanceof JSONArray)?v.toString():v);}return m;}
 static String clip(String s,int n){return s==null?"":(s.length()<=n?s:s.substring(0,n)+"...");}

 // ---- Turn records (serializable). k = user | model | tool
 static JSONObject userTurn(String text)throws Exception{return new JSONObject().put("k","user").put("text",text);}
 static int size(JSONObject t){return t.toString().length();}
 /** Render turns to Content. When over budget, the oldest complete steps are folded into one line each inside the first user message. */
 List<Content> render(JSONArray turns,int budget,JSONObject stats)throws Exception{
  int total=0;for(int i=0;i<turns.length();i++)total+=size(turns.getJSONObject(i));
  int fold=1; // index of first turn kept in full detail (turn 0 is the goal)
  StringBuilder folded=new StringBuilder();
  while(budget>0&&total>budget&&fold<turns.length()-1){
   JSONObject t=turns.getJSONObject(fold);total-=size(t);
   if("model".equals(t.getString("k"))){JSONArray cs=t.optJSONArray("calls");if(cs!=null)for(int i=0;i<cs.length();i++){JSONObject c=cs.getJSONObject(i);folded.append("- called ").append(c.getString("name")).append(clip(c.getJSONObject("args").toString(),120));
     // the paired tool turn is folded together
     JSONObject nxt=fold+1<turns.length()?turns.getJSONObject(fold+1):null;if(nxt!=null&&"tool".equals(nxt.getString("k"))){JSONArray rs=nxt.getJSONArray("responses");if(i<rs.length())folded.append(" -> ").append(clip(rs.getJSONObject(i).getJSONObject("result").toString(),160));}
     folded.append("\n");}
     else if(t.optString("text").length()>0)folded.append("- model said: ").append(clip(t.getString("text"),160)).append("\n");}
   else if("user".equals(t.getString("k"))&&fold>0){folded.append("- feedback: ").append(clip(t.getString("text"),200)).append("\n");}
   fold++;
   // keep model/tool pairs aligned: if the next kept turn is a tool turn, fold it too
   if(fold<turns.length()&&"tool".equals(turns.getJSONObject(fold).getString("k"))){total-=size(turns.getJSONObject(fold));fold++;}
  }
  stats.put("folded_turns",fold-1).put("kept_chars",total);
  List<Content> out=new ArrayList<>();
  String goal=turns.getJSONObject(0).getString("text");
  if(folded.length()>0)goal=goal+"\n\nProgress so far (earlier steps, compressed):\n"+folded;
  out.add(new Content.Builder().role(Content.Role.USER).text(goal).build());
  for(int i=fold;i<turns.length();i++){JSONObject t=turns.getJSONObject(i);String k=t.getString("k");
   if("user".equals(k)){out.add(new Content.Builder().role(Content.Role.USER).text(t.getString("text")).build());}
   else if("model".equals(k)){Content.Builder mc=new Content.Builder().role(Content.Role.MODEL);JSONArray cs=t.optJSONArray("calls");
    if(cs==null||cs.length()==0){mc.text(t.optString("text"));}
    else for(int j=0;j<cs.length();j++){JSONObject c=cs.getJSONObject(j);Map<String,FunctionArgValue> a=new LinkedHashMap<>();JSONObject ao=c.getJSONObject("args");Iterator<String> it=ao.keys();while(it.hasNext()){String key=it.next();a.put(key,new FunctionArgValue.StringValue(ao.getString(key)));}
     mc.addPart(new FunctionCallPart(new FunctionCall(c.getString("name"),a,c.getString("id"))));}
    out.add(mc.build());}
   else{Content.Builder uc=new Content.Builder().role(Content.Role.USER);JSONArray rs=t.getJSONArray("responses");for(int j=0;j<rs.length();j++){JSONObject r=rs.getJSONObject(j);uc.addPart(new FunctionResponsePart(r.getString("id"),r.getString("name"),flat(r.getJSONObject("result"))));}out.add(uc.build());}}
  return out;}

 JSONObject exchange(String run,int turn,String op,JSONObject args,int timeoutS)throws Exception{
  String nonce=UUID.randomUUID().toString();JSONObject out=new JSONObject().put("run",run).put("id",nonce).put("turn",turn).put("op",op).put("args",args);
  atomicWrite(new File(getFilesDir(),"req20_"+nonce+".json"),out.toString());
  File answer=new File(getFilesDir(),"res20_"+nonce+".json");long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(timeoutS);
  while(!answer.exists()&&System.nanoTime()<deadline)Thread.sleep(80);if(!answer.exists())throw new IOException("dispatcher timeout op="+op);
  return readJson(answer);}

 void loop(GenerativeModel model,String run,JSONObject task)throws Exception{
  GenerativeModelFutures f=GenerativeModelFutures.from(model);
  JSONObject init=new JSONObject();
  init.put("model",f.getBaseModelName().get(30,TimeUnit.SECONDS)).put("app_internet",checkSelfPermission("android.permission.INTERNET")).put("run",run);
  try{init.put("token_limit",f.getTokenLimit().get(30,TimeUnit.SECONDS));}catch(Throwable e){init.put("token_limit_err",e.toString());}
  boolean sysOk=false;try{sysOk=f.isSystemPromptAvailable().get(30,TimeUnit.SECONDS);}catch(Throwable e){}
  boolean thinkOk=false;try{thinkOk=f.isThinkingModeAvailable().get(30,TimeUnit.SECONDS);}catch(Throwable e){}
  init.put("system_prompt_available",sysOk).put("thinking_available",thinkOk).put("task_keys",task.names());
  if(task.optBoolean("warmup",false)){long w=System.nanoTime();f.warmup().get(120,TimeUnit.SECONDS);init.put("warmup_ms",(System.nanoTime()-w)/1000000);}
  rec("INIT "+init);
  // ---- tools
  List<FunctionDeclaration> tools=new ArrayList<>();JSONArray ta=task.getJSONArray("tools");
  for(int i=0;i<ta.length();i++){JSONObject t=ta.getJSONObject(i);String name=t.getString("name"),desc=t.getString("description");JSONArray ps=t.optJSONArray("params");
   if(ps==null||ps.length()==0)tools.add(new FunctionDeclaration(name,desc));
   else{Map<String,FunctionSchema> props=new LinkedHashMap<>();List<String> req=new ArrayList<>();
    for(int j=0;j<ps.length();j++){JSONObject p=ps.getJSONObject(j);props.put(p.getString("name"),new FunctionSchema(FunctionType.STRING,p.getString("description")));if(p.optBoolean("required",true))req.add(p.getString("name"));}
    tools.add(new FunctionDeclaration(name,desc,new FunctionSchema(FunctionType.OBJECT,desc,props,req)));}}
  String goal=task.getString("goal"),system=task.optString("system","");
  int maxTurns=task.optInt("max_turns",40),turnTimeout=task.optInt("turn_timeout_s",90),toolTimeout=task.optInt("tool_timeout_s",60),budget=task.optInt("ctx_budget_chars",0);
  boolean verifyOnStop=task.optBoolean("verify_on_stop",true),stream=task.optBoolean("stream",false);
  JSONArray turns=new JSONArray();int startTurn=0;File ckpt=new File(getFilesDir(),"ckpt_"+run+".json");
  if(task.optBoolean("resume",false)&&ckpt.exists()){JSONObject c=readJson(ckpt);turns=c.getJSONArray("turns");startTurn=c.getInt("turn");
   turns.put(userTurn("The process was restarted. The log above is the saved progress; continue from the current state without repeating completed work, and verify before finishing."));rec("RESUMED turn="+startTurn+" turns="+turns.length());}
  else turns.put(userTurn(goal));
  long t0=System.nanoTime();long inferSum=0;
  for(int turn=startTurn;turn<startTurn+maxTurns;turn++){
   JSONObject stats=new JSONObject();List<Content> contents=render(turns,budget,stats);
   GenerateContentRequest.Builder rb=new GenerateContentRequest.Builder(contents);rb.setTools(tools);
   if(system.length()>0&&sysOk)rb.setSystemInstruction(new SystemInstruction(system));
   if(task.has("temperature"))rb.setTemperature((float)task.getDouble("temperature"));
   if(task.has("seed"))rb.setSeed(task.getInt("seed"));
   if(task.has("top_k"))rb.setTopK(task.getInt("top_k"));
   if(task.has("max_output_tokens"))rb.setMaxOutputTokens(task.getInt("max_output_tokens"));
   if(task.optBoolean("thinking",false)&&thinkOk)rb.setEnableThinking(true);
   GenerateContentRequest req=rb.build();
   long t=System.nanoTime();final long[] first={0};GenerateContentResponse r;
   if(stream){StreamingCallback cb=new StreamingCallback(){
     public void onNewText(String s){if(first[0]==0)first[0]=System.nanoTime();}
     public void onNewThought(String s){if(first[0]==0)first[0]=System.nanoTime();}
     public void onNewFunctionCall(FunctionCall c){if(first[0]==0)first[0]=System.nanoTime();}};
    r=f.generateContent(req,cb).get(turnTimeout,TimeUnit.SECONDS);}
   else r=f.generateContent(req).get(turnTimeout,TimeUnit.SECONDS);
   long inferMs=(System.nanoTime()-t)/1000000;inferSum+=inferMs;
   Candidate c=r.getCandidates().get(0);List<FunctionCall> calls=c.getFunctionCalls();UsageMetadata um=r.getUsageMetadata();
   JSONObject tr=new JSONObject().put("turn",turn).put("inference_ms",inferMs).put("ttft_ms",first[0]==0?JSONObject.NULL:(first[0]-t)/1000000).put("prompt_tokens",um==null?JSONObject.NULL:um.getPromptTokenCount()).put("output_tokens",um==null?JSONObject.NULL:um.getCandidatesTokenCount()).put("finish",c.getFinishReason()==null?JSONObject.NULL:c.getFinishReason()).put("ctx",stats).put("ncalls",calls==null?0:calls.size()).put("text",clip(c.getText(),400));
   if(calls!=null){JSONArray names=new JSONArray();for(FunctionCall fc:calls)names.put(fc.getName());tr.put("calls",names);}
   rec("TURN "+tr);
   if(calls==null||calls.isEmpty()){
    String text=c.getText()==null?"":c.getText();turns.put(new JSONObject().put("k","model").put("text",text));
    rec("FINAL_ATTEMPT="+text);
    if(!verifyOnStop){rec("FINAL="+text+" total_ms="+((System.nanoTime()-t0)/1000000)+" infer_ms="+inferSum);return;}
    JSONObject ret=exchange(run,turn,"verify_goal",new JSONObject(),toolTimeout);rec("GOAL_VERIFICATION="+ret);
    if(ret.optBoolean("complete")){rec("FINAL="+text+" total_ms="+((System.nanoTime()-t0)/1000000)+" infer_ms="+inferSum);return;}
    // Feedback is observed goal-verification evidence, not an externally selected next action.
    turns.put(userTurn("Original task: "+goal+"\nObserved goal verification: "+ret+"\nContinue working on unmet requirements using tools."));
   }else{
    JSONObject mt=new JSONObject().put("k","model").put("text",c.getText()==null?"":c.getText());JSONArray cj=new JSONArray(),rj=new JSONArray();
    for(FunctionCall fc:calls){JSONObject args=new JSONObject();for(Map.Entry<String,FunctionArgValue> e:fc.getArguments().entrySet())args.put(e.getKey(),argString(e.getValue()));
     String id=fc.getId()==null?UUID.randomUUID().toString():fc.getId();
     JSONObject ret;try{ret=exchange(run,turn,fc.getName(),args,toolTimeout);}catch(IOException ex){ret=new JSONObject().put("error",ex.getMessage());}
     cj.put(new JSONObject().put("id",id).put("name",fc.getName()).put("args",args));rj.put(new JSONObject().put("id",id).put("name",fc.getName()).put("result",ret));
     rec("TOOL turn="+turn+" "+fc.getName()+" -> "+clip(ret.toString(),300));}
    turns.put(mt.put("calls",cj));turns.put(new JSONObject().put("k","tool").put("responses",rj));
   }
   atomicWrite(ckpt,new JSONObject().put("run",run).put("turn",turn+1).put("turns",turns).toString());
   if(task.optInt("kill_after_turn",-1)==turn){rec("KILL_AFTER_TURN "+turn+" (research hook: simulated process death after checkpoint)");Process.killProcess(Process.myPid());}
  }
  rec("EXPERIMENT_TURN_BUDGET_REACHED infer_ms="+inferSum);
 }
}
