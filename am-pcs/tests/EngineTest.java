package org.pcs.am;
import java.io.*;
import java.time.*;
import java.util.*;
public class EngineTest {
    static int tests;
    static void check(boolean b){tests++;if(!b)throw new AssertionError("Check "+tests);}
    static Engine.Track t(String a,String n,String d){return new Engine.Track(a,n,d);}
    static void read(String csv,Engine.Builder b)throws Exception{
        BufferedReader r=new BufferedReader(new StringReader(csv));
        Engine.readCsv(r,r.readLine(),b);
    }
    public static void main(String[]args)throws Exception{
        long now=Instant.parse("2026-12-31T04:00:00Z").toEpochMilli();
        Engine.Builder b=new Engine.Builder();
        read("\ufeffplayed_at,artist,title\n2026-12-31 12:00:00,Artist,Z\n2026-12-31 12:00:01,Artist,Z\n2026-12-28 12:00:00,Artist,Z\n2026-12-28 11:59:59,Artist,Z\nbad,time,invalid\n2026-12-30 12:00:00,\"B, C\",\"Song \"\"x\"\"\"\n",b);
        read("timeHuman,timeMs,artist,track,album,event\nx,"+now+",ARTIST,Z,Single,scrobble\nx,"+(now-1000)+",Artist,Z,Album,love\n",b);
        Engine.Index idx=b.freeze();
        check(idx.size==5&&idx.duplicates==1&&idx.skipped==1);
        String k=Engine.key("Artist","Z");
        check(idx.count(k,Engine.since(0,now),now)==2);
        check(idx.count(k,0,now)==3);
        check(idx.count(Engine.key("B, C","Song \"x\""),0,now)==1);
        for(String v:new String[]{" (Live)"," - Remix"," (Taylor’s Version)"," (Acoustic)"," (Remastered)"})
            check(!k.equals(Engine.key("Artist","Z"+v)));
        check(k.equals(Engine.key("ARTIST","Z (feat. Other)")));
        check(Engine.since(4,now)==Engine.time("2026-11-30 12:00:00"));
        check(Engine.since(5,now)==now-45*86400000L);
        for(int i=1;i<=12;i++)check(Engine.since(i,now)<Engine.since(i-1,now));
        Object head=new Object(),a=new Object(),song=new Object(),album=new Object(),v=new Object(),blank=new Object();
        Map<Object,Engine.Track> m=new IdentityHashMap<>();
        m.put(a,t("X","A","2020"));m.put(song,t("Artist","Z","2021-01-01"));
        m.put(album,t("Artist","Z","2021-01-01"));m.put(v,t("Artist","Z - Live",""));
        List<Object> src=Collections.unmodifiableList(Arrays.asList(head,a,v,blank,song,album,song));
        Engine.Order r=Engine.order(src,m,idx,0,false,now);
        check(r.rows==5&&r.hits==3);
        check(r.models.equals(Arrays.asList(head,song,album,blank,song,a,v)));
        check(Engine.order(src,m,idx,0,true,now).models.get(5)==v);
        check(Engine.order(src,m,idx,Engine.OLD,false,now).models.get(1)==a);
        check(Engine.order(src,m,idx,Engine.NEW,false,now).models.get(6)==v);
        check(Engine.order(src,m,idx,-1,false,now).models.equals(src));
        check(Engine.order(src,m,new Engine.Index(),0,false,now).models.equals(src));
        check(Engine.date("2021-02-29").isEmpty() && Engine.date("2000-02").equals("2000-02"));
        check(src.get(1)==a);
        ArrayList<Object> big=new ArrayList<>();
        for(int j=0;j<2600;j++)big.add(src.get(j%7));
        for(int mode=0;mode<=14;mode++){
            List<Object> o=Engine.order(big,m,idx,mode,false,now).models;
            check(o.size()==big.size());
            for(Object z:src)check(Collections.frequency(o,z)==Collections.frequency(big,z));
            for(int i=0;i<big.size();i++)if(!m.containsKey(big.get(i)))check(big.get(i)==o.get(i));
        }
        System.out.println("PASS "+tests+" checks, 2600 positions, 15 modes");
    }
}
