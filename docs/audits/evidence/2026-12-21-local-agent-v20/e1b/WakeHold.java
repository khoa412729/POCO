// WakeHold <seconds> <dim|partial> <command run at the end>: runs as the shell user through app_process. Holds one Android wake lock
// (released by the system if this process dies), stops early when /data/local/tmp/wh_stop exists, always runs the end command.
import android.os.*;import java.lang.reflect.*;import java.io.*;
public class WakeHold{
 public static void main(String[] a)throws Exception{
  int s=Integer.parseInt(a[0]);boolean dim=a[1].equals("dim");int fl=dim?(6|0x10000000):1;File stop=new File("/data/local/tmp/wh_stop");stop.delete();
  IBinder b=(IBinder)Class.forName("android.os.ServiceManager").getMethod("getService",String.class).invoke(null,"power");
  Object pm=Class.forName("android.os.IPowerManager$Stub").getMethod("asInterface",IBinder.class).invoke(null,b);IBinder tok=new Binder();boolean ok=false;
  for(Method m:pm.getClass().getMethods())if(m.getName().equals("acquireWakeLock")){Class<?>[] p=m.getParameterTypes();Object[] v=new Object[p.length];int si=0,ii=0;String[] str={"poco-research","com.android.shell",null,null};
   for(int i=0;i<p.length;i++){if(p[i]==IBinder.class&&v[0]==null&&i==0)v[i]=tok;else if(p[i]==int.class)v[i]=ii++==0?fl:-1;else if(p[i]==String.class)v[i]=str[si++];else v[i]=null;}
   m.invoke(pm,v);ok=true;break;}
  System.out.println("HELD "+ok+" "+a[1]+" "+s+"s");System.out.flush();
  long end=SystemClock.elapsedRealtime()+s*1000L;while(SystemClock.elapsedRealtime()<end&&!stop.exists())Thread.sleep(500);
  boolean early=stop.exists();stop.delete();if(a.length>2&&a[2].length()>0){java.lang.Process q=new ProcessBuilder("sh","-c",a[2]).redirectErrorStream(true).start();int rc=q.waitFor();System.out.println("END_CMD rc="+rc);}
  System.out.println("DONE early="+early+" at "+new java.util.Date());System.out.flush();System.exit(0);
 }}
