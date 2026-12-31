package org.pcs.am;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.graphics.Rect;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import dev.amenhancer.plugin.api.*;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class Plugin extends AmppPlugin {
    static final String ROOT="com.apple.android.music.";
    static final int PICK=0x6ace;
    static final String BRIDGE="org.pcs.ambridge";
    final Handler main=new Handler(Looper.getMainLooper());
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    final AtomicInteger revision=new AtomicInteger();
    final Map<Object,Adapter> adapters=new WeakHashMap<>();
    final IdentityHashMap<View,Panel> pages=new IdentityHashMap<>();
    PluginContext env;
    SharedPreferences prefs;
    Class<?> controller,row;
    Method rebuild;
    volatile boolean artist,closed;
    volatile Engine.Index index=new Engine.Index();
    WeakReference<Activity> last=new WeakReference<>(null);
    WeakReference<TextView> status=new WeakReference<>(null);
    int pending=-1;
    String note="请选择播放记录";
    String hookStatus="";
    Class<?> host(String name)throws Exception{return Class.forName(name,false,env.getHostClassLoader());}
    synchronized Adapter state(Object c){
        Adapter a=adapters.get(c);
        if(a==null){a=new Adapter(row);adapters.put(c,a);}
        return a;
    }
    interface Event {void go(PluginObservation e)throws Exception;}
    void watch(Method m,Event event){
        env.getHooks().observe(m,new PluginObserver(){
            public void after(PluginObservation e){
                if(!closed&&e.getThrowable()==null)try{event.go(e);}catch(Exception ignored){}
            }
        });
    }
    @Override public void onLoad(PluginContext ctx)throws Exception{
        env=ctx;
        if(!ROOT.equals(ctx.getHostPackageName()+".")||ctx.getHostVersionCode()!=1635)
            throw new PluginUnsupportedException("仅支持 Apple Music 7.1.0 (1635)");
        prefs=ctx.getApplication().getSharedPreferences("org.pcs.am.files.v1",Context.MODE_PRIVATE);
        artist=prefs.getBoolean("artist",false);
        Class<?> act=host(ROOT+"common.MainActivity");
        controller=host(ROOT+"collection.mediaapi.controller.PlaylistPageController");
        Class<?> rv=host("androidx.recyclerview.widget.RecyclerView");
        Class<?> entity=host(ROOT+"mediaapi.models.MediaEntity");
        row=host("ln3");
        rebuild=Adapter.method(controller,"requestForcedModelBuild");
        Method add;
        try{add=Adapter.method(controller,"addModels",List.class);}
        catch(NoSuchMethodException ex){throw new PluginUnsupportedException("此版歌单没有 addModels(List)，未修改歌单");}
        watch(Adapter.method(act,"onResume"),e->{
            if(act.isInstance(e.getReceiver()))last=new WeakReference<>((Activity)e.getReceiver());
        });
        watch(Adapter.method(act,"onActivityResult",int.class,int.class,Intent.class),e->{
            if(!act.isInstance(e.getReceiver()))return;
            Object[] a=e.getArguments();
            result((int)a[0],(int)a[1],(Intent)a[2]);
        });
        watch(Adapter.method(controller,"onAttachedToRecyclerView",rv),e->{
            Object c=e.getReceiver();
            if(!controller.isInstance(c))return;
            View v=(View)e.getArguments()[0];main.post(()->attach(v,c));
        });
        watch(Adapter.method(controller,"onDetachedFromRecyclerView",rv),e->{
            Object c=e.getReceiver();
            if(!controller.isInstance(c))return;
            View v=(View)e.getArguments()[0];main.post(()->detach(v,c));
        });
        watch(Adapter.method(controller,"buildItemModel",int.class,entity),e->{
            Object c=e.getReceiver();
            if(controller.isInstance(c))state(c).capture(e.getArguments()[1],e.getResult());
        });
        ctx.getHooks().hook(add,false,new PluginHook(){
            public void before(PluginCall call){
                Object c=call.getReceiver();
                if(closed||!controller.isInstance(c))return;
                Object[] args=call.getArguments();
                if(!(args[0] instanceof List))return;
                try{args[0]=state(c).apply((List<?>)args[0],index,artist,System.currentTimeMillis());}
                catch(RuntimeException ex){state(c).info="无法匹配歌单，已保留原序";}
            }
        });
        try{
            watch(MenuInflater.class.getDeclaredMethod("inflate",int.class,Menu.class),e->{
                if(Looper.myLooper()==Looper.getMainLooper())offer((Menu)e.getArguments()[1]);
            });
        }catch(Exception ignored){}
        hookStatus="歌单接口已登记";
        ctx.onClose(this::stop);
    }
    @Override public void onStart(){main.post(()->refresh(false));}
    @Override public void onStop(){stop();}
    synchronized void stop(){
        if(closed)return;
        closed=true;worker.shutdownNow();adapters.clear();
        main.post(()->{for(Panel p:pages.values())p.remove();pages.clear();status.clear();last.clear();});
    }
    static int dp(Context c,int n){return Math.round(c.getResources().getDisplayMetrics().density*n);}
    static Activity activity(Context c){
        while(c instanceof ContextWrapper){
            if(c instanceof Activity)return (Activity)c;
            Context base=((ContextWrapper)c).getBaseContext();if(c==base)break;c=base;
        }
        return null;
    }
    void attach(View v,Object c){
        if(closed)return;
        Activity a=activity(v.getContext());if(a==null)a=last.get();
        if(a==null||a.isDestroyed())return;
        Panel prev=pages.remove(v);if(prev!=null)prev.remove();
        Panel p=new Panel(v,c,a);pages.put(v,p);p.install();
        if(filesBound()&&state(c).mode!=Engine.NATIVE)refresh(false);
    }
    void detach(View v,Object c){
        Panel p=pages.get(v);if(p==null||p.c!=c)return;
        pages.remove(v);p.remove();
        synchronized(this){adapters.remove(c);}
    }
    final class Panel implements ViewTreeObserver.OnGlobalLayoutListener {
        final View v;final Object c;final Activity a;final Button b;final FrameLayout parent;
        Panel(View v,Object c,Activity a){
            this.v=v;this.c=c;this.a=a;
            View root=a.findViewById(android.R.id.content);
            parent=root instanceof FrameLayout?(FrameLayout)root:null;
            b=new Button(a);b.setAllCaps(false);b.setTextSize(12);b.setText("PCS");
            b.setContentDescription("PCS 歌单排序，长按恢复原序");
            b.setPadding(0,0,0,0);b.setVisibility(View.GONE);
            b.setOnClickListener(x->choose(this));
            b.setOnLongClickListener(x->{set(this,Engine.NATIVE);return true;});
        }
        void install(){
            if(parent==null)return;
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(a,58),dp(a,44),Gravity.END|Gravity.BOTTOM);
            lp.setMarginEnd(dp(a,6));lp.bottomMargin=dp(a,174);
            parent.addView(b,lp);parent.getViewTreeObserver().addOnGlobalLayoutListener(this);
            onGlobalLayout();
        }
        boolean visible(){
            Rect r=new Rect();
            return !closed&&!a.isDestroyed()&&v.isAttachedToWindow()&&v.isShown()&&v.getGlobalVisibleRect(r)&&r.height()>dp(a,115);
        }
        public void onGlobalLayout(){
            int vis=visible()?View.VISIBLE:View.GONE;if(b.getVisibility()!=vis)b.setVisibility(vis);
        }
        void remove(){
            if(parent!=null){
                if(parent.getViewTreeObserver().isAlive())parent.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                parent.removeView(b);
            }
        }
        void build(){
            if(closed||pages.get(v)!=this)return;
            try{rebuild.invoke(c);}catch(Exception ex){toast("刷新失败，请退出歌单后重进");}
        }
    }
    void offer(Menu menu){
        if(menu==null||menu.findItem(0x5f504353)!=null)return;
        for(Panel p:pages.values()){
            if(!p.visible())continue;
            for(int i=0;i<menu.size();i++){
                MenuItem item=menu.getItem(i);
                String title=String.valueOf(item.getTitle()).trim().toLowerCase(Locale.ROOT);
                if(!(title.equals("排序")||title.equals("排序方式")||title.equals("sort")||title.equals("sort by")))continue;
                Menu target=item.hasSubMenu()?item.getSubMenu():menu;
                if(target!=null)target.add(Menu.NONE,0x5f504353,Menu.NONE,"PCS 歌单排序")
                    .setOnMenuItemClickListener(z->{if(p.visible())choose(p);return true;});
                return;
            }
        }
    }
    void set(Panel p,int mode){
        if(closed)return;
        if(mode>=0&&mode<Engine.NEW&&!filesBound()){files(p.a);return;}
        state(p.c).mode=mode;p.b.setText(mode<0?"PCS":"PCS ✓");
        if(mode<0||mode>=Engine.NEW)p.build();else refresh(true);
    }
    void choose(Panel p){
        if(!p.visible())return;
        Adapter a=state(p.c);
        String[] m={"恢复 Apple Music 原序","按播放次数排序","发行日期 · 新到旧","发行日期 · 旧到新",
            "同次数按"+(artist?"歌名":"艺人")+"排序（切换）","播放记录与诊断"};
        new AlertDialog.Builder(p.a).setTitle("PCS  ·  "+a.info).setItems(m,(d,i)->{
            if(i==0)set(p,-1);
            if(i==1)new AlertDialog.Builder(p.a).setTitle("最近播放次数 · 从高到低")
                .setSingleChoiceItems(Engine.WINDOWS,a.mode>=0&&a.mode<13?a.mode:-1,(z,k)->{z.dismiss();set(p,k);}).show();
            if(i==2||i==3)set(p,i==2?Engine.NEW:Engine.OLD);
            if(i==4){artist=!artist;prefs.edit().putBoolean("artist",artist).apply();p.build();toast(artist?"同次数按艺人":"同次数按歌名");}
            if(i==5)files(p.a);
        }).setNegativeButton("取消",null).show();
    }
    String[] paths(){
        String[] r=new String[3];
        for(int i=0;i<3;i++)r[i]=prefs.getString("uri"+i,"");
        return r;
    }
    boolean filesBound(){for(String p:paths())if(!p.isEmpty())return true;return false;}
    void toast(String s){if(!closed)Toast.makeText(env.getApplication(),s,Toast.LENGTH_LONG).show();}
    String summary(){
        String s=hookStatus+"\n"+note;
        for(Panel p:pages.values())if(p.visible())s+="\n"+state(p.c).info;
        String[] x=paths();
        for(int i=0;i<3;i++)if(!x[i].isEmpty())s+="\n✓ "+(x[i].startsWith("content://"+BRIDGE+".")?"PCS 原库桥接":Sources.LABEL[i]);
        return s;
    }
    void update(){TextView t=status.get();if(t!=null)t.setText(summary());}
    void refresh(boolean tell){
        if(closed)return;
        final int r=revision.incrementAndGet();final String[] x=paths();
        if(!filesBound()){
            index=new Engine.Index();note="尚未连接播放记录";update();return;
        }
        note="正在读取本地记录…";update();
        worker.execute(()->{
            if(r!=revision.get()||closed)return;
            try{
                Engine.Index data=new Sources(env.getApplication().getContentResolver()).load(x);
                main.post(()->{
                    if(closed||r!=revision.get())return;
                    index=data;note="有效 "+data.size+" 次 · 重复 "+data.duplicates+" · 跳过 "+data.skipped;
                    for(Panel p:new ArrayList<>(pages.values())){
                        int m=state(p.c).mode;
                        if(m>=0&&m<Engine.NEW)p.build();
                    }
                    update();if(tell)toast(note);
                });
            }catch(Exception ex){
                main.post(()->{
                    if(closed||r!=revision.get())return;
                    note="读取失败，请检查授权或文件格式。当前保留 "+index.size+" 次记录";update();if(tell)toast(note);
                });
            }
        });
    }
    void pick(Activity a,int slot){
        if(a==null||a.isDestroyed()){toast("请在歌单页点 PCS 连接文件");return;}
        Intent i;
        if(slot==3)i=new Intent("org.pcs.ambridge.CONNECT").setClassName(BRIDGE,BRIDGE+".Link");
        else i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        pending=slot;
        try{a.startActivityForResult(i,PICK+slot);}
        catch(RuntimeException ex){pending=-1;toast(slot==3?"请先安装 PCS Bridge APK":"未能打开系统文件选择器");}
    }
    void result(int request,int result,Intent data){
        if(pending<0||request!=PICK+pending)return;
        int slot=pending;pending=-1;
        if(result!=Activity.RESULT_OK||data==null||data.getData()==null)return;
        Uri u=data.getData();if(!"content".equals(u.getScheme()))return;
        if(slot==3&&!u.toString().equals("content://"+BRIDGE+".data/events"))return;
        try{env.getApplication().getContentResolver().takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
        catch(SecurityException ex){toast("未获得持续读取权限，重启后可能需要重选");}
        int pos=slot==3?0:slot;
        prefs.edit().putString("uri"+pos,u.toString()).apply();
        index=new Engine.Index();refresh(true);
    }
    void files(Activity a){
        if(a==null||closed)return;
        new AlertDialog.Builder(a).setTitle(summary()).setItems(new String[]{
            "连接 PCS 原库 · 需安装桥接 APK","选择 PCS 历史 CSV（替换原库来源）","选择 Pano 增量 CSV / JSONL",
            "补入更早的 Spotify 扩展记录 ZIP / JSON","重新读取","断开所有来源并恢复原序"},(d,i)->{
                if(i<4)pick(a,new int[]{3,0,1,2}[i]);
                else if(i==4)refresh(true);
                else{
                    revision.incrementAndGet();pending=-1;
                    prefs.edit().remove("uri0").remove("uri1").remove("uri2").apply();
                    index=new Engine.Index();
                    for(Panel p:new ArrayList<>(pages.values()))set(p,Engine.NATIVE);
                    note="已断开，不会删除任何原文件";update();toast(note);
                }
        }).setNegativeButton("返回",null).show();
    }
    @Override public PluginSettingsSession createSettings(Context ctx){
        LinearLayout layout=new LinearLayout(ctx);layout.setOrientation(LinearLayout.VERTICAL);
        int pad=dp(ctx,16);layout.setPadding(pad,pad,pad,pad);
        TextView title=new TextView(ctx);title.setTextSize(17);layout.addView(title);
        status=new WeakReference<>(title);update();
        Button link=new Button(ctx);link.setText("播放记录与诊断");
        link.setOnClickListener(x->{Activity a=activity(ctx);if(a==null)a=last.get();if(a!=null)files(a);else toast("请在歌单页点 PCS");});
        layout.addView(link);
        TextView help=new TextView(ctx);
        help.setText("打开原歌单，点 PCS 选择时间范围。长按恢复原序。仅排序当前已加载歌曲，未加载部分由 Apple Music 管理。编辑、移动或删除歌曲前请先恢复原序。");
        layout.addView(help);
        return new PluginSettingsSession(){
            public View getView(){return layout;}
            public void close(){link.setOnClickListener(null);if(status.get()==title)status.clear();}
        };
    }
}
