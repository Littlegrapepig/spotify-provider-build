package org.pcs.am;
import java.util.*;
public class AdapterTest {
    public static class Row {String L,M; Row(String s){L=s;M="X";}}
    public static class Song {
        String n;Song(String s){n=s;}
        public Song getAttributes(){return this;}
        public String getArtistName(){return "X";}
        public String getName(){return n;}
        public String getReleaseDate(){return "B".equals(n)?"2007":"2026-12-10";}
    }
    static class Controller { public void addModels(List<?> models){} }
    static class Playlist extends Controller{}
    static void verify(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[]args)throws Exception{
        Adapter a=new Adapter(Row.class);
        verify(Adapter.method(Playlist.class,"addModels",List.class).getDeclaringClass()==Controller.class);
        Row x=new Row("A"),y=new Row("B"),z=new Row("B");
        Object header=new Object();long now=System.currentTimeMillis();
        List<Object> in=Collections.unmodifiableList(Arrays.asList(header,x,y,null,z));
        a.capture(new Song("A"),x);a.capture(new Song("B"),y);a.capture(new Song("B"),z);
        Engine.Builder b=new Engine.Builder();b.add("X","B",now);
        Engine.Index count=b.freeze();
        verify(a.apply(in,count,false,now)==in);
        a.mode=Engine.ALL;
        verify(a.apply(in,count,false,now).equals(Arrays.asList(header,y,z,null,x)));
        a.mode=Engine.NEW;
        verify(a.apply(in,count,false,now).equals(in));
        a.mode=Engine.OLD;
        verify(a.apply(in,count,false,now).equals(Arrays.asList(header,y,z,null,x)));
        a.mode=Engine.NATIVE;verify(a.apply(in,count,false,now)==in&&in.get(1)==x);
        System.out.println("PASS inherited method, fake host, duplicate models, null, header, native restoration");
    }
}
