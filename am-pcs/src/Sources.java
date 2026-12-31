package org.pcs.am;

import android.content.*;
import android.net.Uri;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;

final class Sources {
    static final String[] LABEL={"PCS 历史","Pano 增量","Spotify 早期历史"};
    static final int LIMIT=96*1024*1024;
    final ContentResolver cr;
    Sources(ContentResolver r){cr=r;}
    static final class Bound extends FilterInputStream {
        long left=LIMIT;
        Bound(InputStream s){super(s);}
        public int read() throws IOException{
            if(left<=0)throw new IOException("文件过大");
            int n=super.read();if(n>=0)left--;return n;
        }
        public int read(byte[] b,int off,int len)throws IOException{
            if(left<=0)throw new IOException("文件过大");
            int n=super.read(b,off,(int)Math.min(len,left));if(n>0)left-=n;return n;
        }
        public void close(){} // outer try-with-resources owns the stream
    }
    static void readLog(InputStream input,Engine.Builder b)throws Exception{
        BufferedReader r=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8));
        String s;
        do{s=r.readLine();if(s==null)return;s=s.replace("\ufeff","").trim();}while(s.isEmpty());
        if(!s.startsWith("{")){Engine.readCsv(r,s,b);return;}
        do{
            if(s.trim().isEmpty())continue;
            try{
                JSONObject row=new JSONObject(s);
                if(!row.optString("event","scrobble").equalsIgnoreCase("scrobble"))continue;
                String stamp=row.optString("timeMs",row.optString("played_at",row.optString("timestamp","")));
                b.add(row.optString("artist",""),row.optString("track",row.optString("title","")),Engine.time(stamp));
            }catch(JSONException ex){b.bad++;}
        }while((s=r.readLine())!=null);
    }
    // Extended history is an optional fallback for the period before the first PCS/Pano event.
    static void spotify(InputStream stream,Engine.Builder b,long before)throws IOException{
        JsonReader r=new JsonReader(new InputStreamReader(stream,StandardCharsets.UTF_8));
        r.beginArray();
        while(r.hasNext()){
            r.beginObject();String artist="",track="",time="";long played=0;
            while(r.hasNext()){
                String k=r.nextName();
                if(r.peek()==JsonToken.NULL){r.nextNull();continue;}
                switch(k){
                    case "ts":time=r.nextString();break;
                    case "master_metadata_track_name":track=r.nextString();break;
                    case "master_metadata_album_artist_name":artist=r.nextString();break;
                    case "ms_played":played=r.nextLong();break;
                    default:r.skipValue();
                }
            }
            r.endObject();
            long ts=Engine.time(time);
            if(ts<before&&played>=30000&&!track.isEmpty())b.add(artist,track,ts);
        }
        r.endArray();
    }
    static void history(InputStream stream,Engine.Builder b,long before)throws IOException{
        BufferedInputStream magic=new BufferedInputStream(stream);magic.mark(4);
        boolean zip=magic.read()=='P'&&magic.read()=='K';magic.reset();
        if(!zip){spotify(new Bound(magic),b,before);return;}
        try(ZipInputStream z=new ZipInputStream(magic)){
            Bound bound=new Bound(z);int n=0,matched=0;
            for(ZipEntry e;(e=z.getNextEntry())!=null;){
                if(++n>1000)throw new IOException("ZIP 条目过多");
                String path=e.getName().toLowerCase(Locale.ROOT);
                if(path.contains("streaming_history_audio")&&path.endsWith(".json")){
                    spotify(bound,b,before);matched++;
                }
                byte[] tmp=new byte[8192];while(bound.read(tmp,0,tmp.length)!=-1){}
                z.closeEntry();
            }
            if(matched==0)throw new IOException("缺少扩展播放记录");
        }
    }
    Engine.Index load(String[] files)throws Exception{
        Engine.Builder b=new Engine.Builder();
        for(int i=0;i<files.length;i++){
            if(files[i].isEmpty())continue;
            Uri u=Uri.parse(files[i]);
            if(!"content".equals(u.getScheme()))throw new IOException("需要系统文档授权");
            try(InputStream stream=cr.openInputStream(u)){
                if(stream==null)throw new IOException();
                int prior=b.n,dup=b.dup,bad=b.bad;
                if(i<2)readLog(new Bound(stream),b);
                else{
                    long before=Long.MAX_VALUE;
                    for(Set<Long> s:b.rows.values())for(long x:s)before=Math.min(before,x);
                    history(stream,b,before);
                }
                if(b.n==prior&&dup==b.dup&&b.bad>bad)throw new IOException("未能解析记录");
            }catch(Exception ex){throw new IOException(LABEL[i]+" 读取失败，请检查格式或重新选择文件");}
        }
        return b.freeze();
    }
}
