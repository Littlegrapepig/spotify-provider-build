package org.pcs.ambridge;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** The privileged process has a constant read command. No caller input enters the shell.
 * No chmod, copying into shared storage, or SQLite connection to the original database. */
final class Snapshot {
    static final String COMMAND="set -e; cd -P /data/data/dev.piggy.pcsort/files; "
        +"case \"$PWD\" in /data/data/dev.piggy.pcsort/files|/data/user/0/dev.piggy.pcsort/files) ;; *) exit 17;; esac; "
        +"test -f pano.db; test ! -e pano.db-journal || test ! -s pano.db-journal; "
        +"for round in 1 2; do for f in pano.db pano.db-wal; do "
        +"test ! -L \"$f\"; if test -f \"$f\"; then "
        +"/system/bin/stat -c %s \"$f\"; /system/bin/cat \"$f\"; else echo 0; fi; "
        +"done; done";
    static long length(InputStream s)throws IOException{
        long size=0;
        for(int i=0;i<11;i++){
            int c=s.read();if(c==10&&i>0)return size;
            if(c<48||c>57)break;size=size*10+c-48;
        }
        throw new IOException("未读到文件，请确认 root 授权、PCS 包名及原库路径");
    }
    static void copy(File file)throws Exception{
        Process p=new ProcessBuilder("su","-c",COMMAND).start();
        Thread limit=new Thread(()->{
            try{if(!p.waitFor(45,TimeUnit.SECONDS))p.destroyForcibly();}
            catch(InterruptedException ignored){}
        });
        limit.setDaemon(true);limit.start();
        try(InputStream s=new BufferedInputStream(p.getInputStream())){
            p.getOutputStream().close();
            byte[][] hashes=new byte[2][];
            byte[] buf=new byte[32768];
            for(int pass=0;pass<2;pass++)for(int i=0;i<2;i++){
                long len=length(s);
                if(len>128L*1024*1024||i==0&&len<100)throw new IOException("库文件为空或超过 128 MiB");
                MessageDigest d=MessageDigest.getInstance("SHA-256");
                File f=i==0?file:new File(file.getPath()+"-wal");
                try(OutputStream out=pass==0&&len>0?new FileOutputStream(f):null){
                    while(len>0){
                        int n=s.read(buf,0,(int)Math.min(buf.length,len));
                        if(n<0)throw new EOFException();len-=n;
                        d.update(buf,0,n);if(out!=null)out.write(buf,0,n);
                    }
                }
                if(pass==0)hashes[i]=d.digest();
                else if(!Arrays.equals(hashes[i],d.digest()))throw new IOException("PCS 正在写入，请稍后重试");
            }
            if(s.read()!=-1||p.waitFor()!=0)throw new IOException("快照读取未完成");
        }finally{p.destroy();}
    }
    static String esc(String s){return "\""+s.replace("\"","\"\"").replace('\n',' ').replace('\r',' ')+"\"";}
    static String describe;
    static volatile String last="还未读取";
    static Map<String,List<String>> columns(SQLiteDatabase db){
        Map<String,List<String>> result=new LinkedHashMap<>();
        try(Cursor tables=db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND sql NOT LIKE 'CREATE VIRTUAL%' LIMIT 100",null)){
            while(tables.moveToNext()){
                String name=tables.getString(0);
                List<String> cols=new ArrayList<>();
                try(Cursor c=db.rawQuery("PRAGMA table_info("+Schema.quote(name)+")",null)){
                    while(c.moveToNext())cols.add(c.getString(1));
                }
                result.put(name,cols);
            }
        }
        return result;
    }
    static int write(SQLiteDatabase db,File out)throws Exception{
        try(Cursor ck=db.rawQuery("PRAGMA quick_check(1)",null)){
            if(!ck.moveToFirst()||!"ok".equals(ck.getString(0)))throw new IOException("快照不一致，请重试");
        }
        Map<String,List<String>> tables=columns(db);
        describe=tables.toString();if(describe.length()>2400)describe=describe.substring(0,2400);
        Schema.Match m=Schema.choose(tables);
        if(m==null)throw new IOException("未找到唯一逐次播放表。以下只列出表名和列名\n"+describe);
        int n=0;
        try(Cursor rows=db.rawQuery(m.select(),null);
            BufferedWriter w=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(out),StandardCharsets.UTF_8))){
            w.write("played_at,artist,title\n");
            while(rows.moveToNext()){
                if(rows.getPosition()>=500000)throw new IOException("记录超过 50 万条");
                if(m.event!=null&&!"scrobble".equalsIgnoreCase(rows.getString(3)))continue;
                if(rows.isNull(0)||rows.isNull(1)||rows.isNull(2))continue;
                String time=rows.getString(0).trim();
                if(time.matches("[0-9]{10,13}\\.0+"))time=time.split("\\.")[0];
                String a=rows.getString(1),t=rows.getString(2);
                if(a.length()>2048||t.length()>2048||time.length()>64)continue;
                w.write(esc(time)+","+esc(a)+","+esc(t)+"\n");n++;
            }
        }
        last=m.table+" · "+m.ts+" / "+m.artist+" / "+m.title+"\n读取 "+n+" 条候选记录";
        return n;
    }
    static synchronized ParcelFileDescriptor open(Context ctx)throws Exception{
        File dir=new File(ctx.getCacheDir(),"read_snapshot");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("私有缓存不可用");
        File db=new File(dir,"local.db"),csv=new File(dir,"events.csv");
        clean(dir);
        try{
            copy(db);
            SQLiteDatabase snap=SQLiteDatabase.openDatabase(db.getPath(),null,
                SQLiteDatabase.OPEN_READONLY|SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            try{write(snap,csv);}finally{snap.close();}
            return ParcelFileDescriptor.open(csv,ParcelFileDescriptor.MODE_READ_ONLY);
        }catch(Exception ex){
            last=ex instanceof IOException&&ex.getMessage()!=null?ex.getMessage():
                "读取失败，请检查是否为未加密的 SQLite 库，并在停止写入时重试";
            throw ex;
        }finally{clean(dir);}
    }
    static void clean(File dir){
        File[] fs=dir.listFiles();if(fs!=null)for(File f:fs)f.delete();
    }
}
