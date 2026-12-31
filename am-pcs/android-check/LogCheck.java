package org.pcs.am;
import java.io.*;
import java.util.zip.*;
public class LogCheck {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void run(File csv)throws Exception{
        Engine.Builder b=new Engine.Builder();
        try(InputStream in=new FileInputStream(csv)){Sources.readLog(in,b);}
        check(b.n==1&&b.dup==1);
        String j="{\"timeMs\":1798531234000,\"artist\":\"A, B\",\"track\":\"Sample\",\"event\":\"scrobble\"}\n";
        Sources.readLog(new ByteArrayInputStream((j+j.replace("1234000","2456000")+j.replace("scrobble","love")).getBytes("UTF-8")),b);
        check(b.n==2&&b.dup==2);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ZipOutputStream out=new ZipOutputStream(bytes)){
            out.putNextEntry(new ZipEntry("Streaming_History_Audio_01.json"));
            String row="{\"ts\":\"2023-02-01T00:00:00Z\",\"ms_played\":60000,\"master_metadata_track_name\":\"Sample\",\"master_metadata_album_artist_name\":\"A, B\"}";
            out.write(("["+row+","+row.replace("60000","500")+","+row.replace("2023","2027")+"]").getBytes("UTF-8"));
            out.closeEntry();
        }
        Sources.history(new ByteArrayInputStream(bytes.toByteArray()),b,1798531234000L);
        check(b.n==3&&b.dup==2);
        check(b.freeze().count(Engine.key("A, B","Sample"),0,1798532456000L)==3);
        System.out.println("PASS Android CSV, Pano JSONL, extended ZIP, repeat import, cutoff and short plays");
    }
}
