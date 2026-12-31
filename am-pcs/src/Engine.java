package org.pcs.am;

import java.io.*;
import java.text.Normalizer;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.Pattern;

/** No host, account or network dependencies. Counts events, never collapses playlist occurrences. */
final class Engine {
    static final String[] WINDOWS={"3 天","1 周","2 周","3 周","1 个月","1.5 个月（45 天）","2 个月","3 个月","6 个月","9 个月","1 年","2 年","全部历史"};
    static final int ALL=12, NEW=13, OLD=14, NATIVE=-1;
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    static long since(int window,long now) {
        ZonedDateTime z=Instant.ofEpochMilli(now).atZone(ZONE);
        if(window==ALL) return 0;
        if(window<0 || window>=ALL) throw new IllegalArgumentException("window");
        int n=new int[]{3,7,14,21,-1,45,-2,-3,-6,-9,-12,-24}[window];
        return (n<0 ? z.minusMonths(-n) : z.minusDays(n)).toInstant().toEpochMilli();
    }
    static final DateTimeFormatter LOCAL=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss",Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);
    static long time(String raw) {
        String x=raw.trim();
        try {
            if(x.length()==19 && x.charAt(10)==' ')
                return LocalDateTime.parse(x,LOCAL).atZone(ZONE).toInstant().toEpochMilli();
            if(x.indexOf('T')>=0 || x.indexOf(' ')>=0) {
                String iso=x.replace(' ','T');
                try{return Instant.parse(iso).toEpochMilli();}
                catch(DateTimeException e){return LocalDateTime.parse(iso).atZone(ZONE).toInstant().toEpochMilli();}
            }
            long n=Long.parseLong(x);
            return n<100000000000L ? Math.multiplyExact(n,1000L) : n;
        } catch(RuntimeException e) {return -1;}
    }
    static final Pattern SEP=Pattern.compile("[\\p{P}\\p{Z}\\s]+");
    static final Pattern FEAT=Pattern.compile("(?i)\\s+\\((?:feat\\.?|ft\\.?|featuring)\\s+[^()]+\\)\\s*$");
    static String norm(String x){
        return SEP.matcher(Normalizer.normalize(x==null?"":x,Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT).replace("'","").replace("’","")).replaceAll(" ").trim();
    }
    static String key(String artist,String title){
        String a=norm(artist),t=norm(FEAT.matcher(title==null?"":title).replaceAll(""));
        return a.isEmpty()||t.isEmpty()?"":a+'\u001f'+t;
    }
    static String date(String x) {
        if(x==null)return "";
        x=x.trim();
        try {
            if(x.length()>=10 && (x.length()==10||x.charAt(10)=='T'||x.charAt(10)==' '))
                return LocalDate.parse(x.substring(0,10)).toString();
            if(x.length()==7)return YearMonth.parse(x).toString();
            if(x.length()==4 && !x.equals("0000"))return Year.parse(x).toString();
        }catch(DateTimeException ignored){}
        return "";
    }
    static final class Track {
        final String title,artist,key,date;
        Track(String a,String t,String d){
            key=key(a,t);title=norm(t);artist=norm(a);date=date(d);
        }
    }
    static final class Index {
        final HashMap<String,long[]> plays=new HashMap<>();
        int size,skipped,duplicates;
        static int lower(long[] v,long x){
            int l=0,h=v.length;
            while(l<h){int m=(l+h)>>>1;if(v[m]<x)l=m+1;else h=m;}
            return l;
        }
        int count(String k,long start,long end){
            long[] v=plays.get(k);
            return v==null?0:lower(v,end+1)-lower(v,start);
        }
    }
    static final class Builder {
        final Map<String,Set<Long>> rows=new HashMap<>();
        int bad,dup,n;
        void add(String a,String t,long ms){
            String k=key(a,t);
            if(ms<946684800000L||ms>4102444800000L||k.isEmpty()){bad++;return;}
            if(!rows.computeIfAbsent(k,x->new HashSet<>()).add(ms/1000*1000)){dup++;return;}
            if(++n>500000)throw new IllegalStateException("记录超过 50 万条");
        }
        Index freeze(){
            Index out=new Index();out.size=n;out.skipped=bad;out.duplicates=dup;
            for(Map.Entry<String,Set<Long>> e:rows.entrySet()){
                long[] a=new long[e.getValue().size()];int i=0;
                for(long x:e.getValue())a[i++]=x;
                Arrays.sort(a);out.plays.put(e.getKey(),a);
            }
            return out;
        }
    }
    static List<String> csv(String line){
        List<String> out=new ArrayList<>(); boolean quote=false;StringBuilder b=new StringBuilder();
        for(int i=0;i<line.length();i++){
            char c=line.charAt(i);
            if(c=='"'){
                if(quote && i+1<line.length() && line.charAt(i+1)=='"'){b.append(c);i++;}
                else quote=!quote;
            }else if(!quote && c==','){out.add(b.toString().trim());b.setLength(0);}
            else b.append(c);
        }
        if(quote)throw new IllegalArgumentException("引号不完整");
        out.add(b.toString().trim());return out;
    }
    static int col(List<String> h,String... keys){
        for(String k:keys)for(int i=0;i<h.size();i++)if(h.get(i).equalsIgnoreCase(k))return i;
        return -1;
    }
    static void readCsv(BufferedReader in,String first,Builder b)throws IOException{
        List<String> h=csv(first.replace("\ufeff",""));
        int ts=col(h,"timeMs","played_at","timestamp","time","playedAt","uts","ts");
        int a=col(h,"artist","artistName","artist_name"),t=col(h,"track","title","trackName","track_name"),e=col(h,"event");
        if(ts<0||a<0||t<0)throw new IOException("缺少播放时间、歌手或歌名");
        for(String line;(line=in.readLine())!=null;){
            if(line.trim().isEmpty())continue;
            try{
                List<String> r=csv(line);
                if(r.size()!=h.size()){b.bad++;continue;}
                if(e>=0&&!"scrobble".equalsIgnoreCase(r.get(e)))continue;
                b.add(r.get(a),r.get(t),time(r.get(ts)));
            }catch(IllegalArgumentException ex){b.bad++;}
        }
    }
    static final class Row {
        final int pos,count;final Track t;
        Row(int i,Track tr,int c){pos=i;t=tr;count=c;}
    }
    static final class Order {
        final List<Object> models;final int rows,hits;
        Order(List<Object> m,int n,int h){models=m;rows=n;hits=h;}
    }
    // Non-song entries (including placeholders and section headers) keep their exact slots.
    static Order order(List<?> src,Map<Object,Track> meta,Index idx,int mode,boolean byArtist,long now){
        ArrayList<Object> out=new ArrayList<>(src);
        if(mode==NATIVE)return new Order(out,0,0);
        boolean byDate=mode==NEW||mode==OLD;
        long start=byDate?0:since(mode,now);
        ArrayList<Row> rows=new ArrayList<>();int hits=0;
        for(int i=0;i<src.size();i++){
            Track t=meta.get(src.get(i));if(t==null)continue;
            int count=byDate?0:idx.count(t.key,start,now);
            if(byDate?!t.date.isEmpty():count>0)hits++;
            rows.add(new Row(i,t,count));
        }
        if(hits==0)return new Order(out,rows.size(),0);
        ArrayList<Row> sorted=new ArrayList<>(rows);
        sorted.sort((x,y)->{
            int c;
            if(byDate){
                String a=x.t.date,b=y.t.date;
                if(a.isEmpty()||b.isEmpty())return Boolean.compare(a.isEmpty(),b.isEmpty());
                c=mode==NEW?b.compareTo(a):a.compareTo(b);
            }else c=Integer.compare(y.count,x.count);
            if(c!=0)return c;
            c=byArtist?x.t.artist.compareTo(y.t.artist):x.t.title.compareTo(y.t.title);
            if(c!=0)return c;
            return byArtist?x.t.title.compareTo(y.t.title):x.t.artist.compareTo(y.t.artist);
        });
        for(int i=0;i<rows.size();i++)out.set(rows.get(i).pos,src.get(sorted.get(i).pos));
        return new Order(out,rows.size(),hits);
    }
}
