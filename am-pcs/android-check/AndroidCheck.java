package org.pcs.ambridge;
import java.io.*;
import android.database.sqlite.SQLiteDatabase;
import java.util.zip.*;

public class AndroidCheck {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception {
        File dir=new File(args[0]), f=new File(dir,"source.db"), csv=new File(dir,"test.csv");
        SQLiteDatabase db=SQLiteDatabase.openOrCreateDatabase(f,(SQLiteDatabase.CursorFactory)null);
        db.enableWriteAheadLogging();
        db.execSQL("CREATE TABLE plays(timeMs INTEGER, artist_name TEXT, title TEXT, event TEXT, opaque TEXT)");
        db.execSQL("INSERT INTO plays VALUES(1798531234000, 'A, B', 'Sample', 'scrobble', 'NEVER_EXPORT')");
        db.execSQL("INSERT INTO plays VALUES(1798531234000, 'A, B', 'Sample', 'scrobble', 'NEVER_EXPORT')");
        db.execSQL("INSERT INTO plays VALUES(1798531235000, 'A, B', 'Sample', 'love', 'NEVER_EXPORT')");
        db.execSQL("CREATE TABLE pending_scrobbles(artist TEXT, track TEXT, timestamp INTEGER)");
        File copy=new File(dir,"copy.db");
        for(String suffix:new String[]{"","-wal"}){
            File src=new File(f.getPath()+suffix);
            if(src.exists())java.nio.file.Files.copy(src.toPath(),new File(copy.getPath()+suffix).toPath());
        }
        SQLiteDatabase snapshot=SQLiteDatabase.openDatabase(copy.getPath(),null,SQLiteDatabase.OPEN_READONLY|SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        check(Snapshot.write(snapshot,csv)==2);
        snapshot.close();db.close();
        check(!new String(java.nio.file.Files.readAllBytes(csv.toPath()),"UTF-8").contains("NEVER_EXPORT"));
        System.out.println("PASS Android SQLite snapshot, read-only query, filtered events and columns");
        org.pcs.am.LogCheck.run(csv);
    }
}
