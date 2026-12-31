package org.pcs.am;

import java.lang.reflect.*;
import java.util.*;

/** The host adapter reads identities while rows are built. Only the argument passed to
 * addModels changes. The paging cache, listeners and track objects stay intact. */
final class Adapter {
    final IdentityHashMap<Object,Engine.Track> meta=new IdentityHashMap<>();
    final Class<?> row;
    volatile int mode=Engine.NATIVE;
    volatile String info="等待歌单加载";
    Adapter(Class<?> row){this.row=row;}
    static Method method(Class<?> c,String name,Class<?>... args)throws NoSuchMethodException{
        for(;c!=null;c=c.getSuperclass()){
            try{Method m=c.getDeclaredMethod(name,args);m.setAccessible(true);return m;}
            catch(NoSuchMethodException ignored){}
        }
        throw new NoSuchMethodException(name);
    }
    static Object get(Object o,String name){
        if(o==null)return null;
        try{return o.getClass().getMethod(name).invoke(o);}catch(Exception ignored){return null;}
    }
    static String str(Object o){return o instanceof CharSequence?o.toString().trim():"";}
    static String field(Object o,String name){
        for(Class<?> c=o.getClass();c!=null;c=c.getSuperclass()){
            try{Field f=c.getDeclaredField(name);f.setAccessible(true);return str(f.get(o));}
            catch(Exception ignored){}
        }
        return "";
    }
    synchronized void capture(Object entity,Object model){
        if(entity==null||model==null)return;
        String type=str(get(entity,"getType"));
        String kind=entity.getClass().getSimpleName();
        if(!row.isInstance(model)&&!kind.equals("Song")&&!kind.equals("LibrarySong")
            &&!type.equals("songs")&&!type.equals("library-songs"))return;
        Object a=get(entity,"getAttributes");
        String name=str(get(a,"getName")),artist=str(get(a,"getArtistName"));
        if(name.isEmpty())name=str(get(entity,"getTitle"));
        if(name.isEmpty())name=field(model,"L");
        if(artist.isEmpty())artist=field(model,"M");
        Object d=get(a,"getReleaseDate");
        if(d==null)d=get(entity,"getReleaseDate");
        String date=d instanceof Date?((Date)d).toInstant().atZone(java.time.ZoneOffset.UTC).toLocalDate().toString():str(d);
        if(!name.isEmpty()&&!artist.isEmpty())meta.put(model,new Engine.Track(artist,name,date));
    }
    synchronized List<?> apply(List<?> list,Engine.Index index,boolean artist,long now){
        if(list.size()>50000){info="列表过长，保留原序";return list;}
        IdentityHashMap<Object,Engine.Track> live=new IdentityHashMap<>();
        for(Object item:list){
            if(item==null)continue;
            Engine.Track t=meta.get(item);
            if(t==null&&row.isInstance(item)){
                String title=field(item,"L"),who=field(item,"M");
                if(!title.isEmpty()&&!who.isEmpty())t=new Engine.Track(who,title,"");
            }
            if(t!=null)live.put(item,t);
        }
        meta.clear();meta.putAll(live);
        int selected=mode;
        if(selected==Engine.NATIVE){info="原序 · 已识别 "+live.size()+" 行";return list;}
        Engine.Order o=Engine.order(list,live,index,selected,artist,now);
        info=(selected>=Engine.NEW?"有日期 ":"有播放 ")+o.hits+" / "+o.rows+" 行"+(o.hits==0?" · 已保留原序":"");
        return o.hits>0?o.models:list;
    }
}
