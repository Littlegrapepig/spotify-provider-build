package org.pcs.ambridge;
import android.content.*;
import android.net.Uri;
import android.database.Cursor;
import android.os.ParcelFileDescriptor;
import java.io.*;
public final class Feed extends ContentProvider {
    static final String APP="com.apple.android.music";
    static final Uri URI=Uri.parse("content://org.pcs.ambridge.data/events");
    public boolean onCreate(){return true;}
    public String getType(Uri u){return URI.equals(u)?"text/csv":null;}
    public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
        if(!"r".equals(mode)||!URI.equals(u)||!APP.equals(getCallingPackage())||
            !getContext().getSharedPreferences("consent",0).getBoolean("allow",false))
            throw new FileNotFoundException();
        try{return Snapshot.open(getContext());}
        catch(Exception ex){throw new FileNotFoundException("请在 PCS Bridge 内检测");}
    }
    public Cursor query(Uri u,String[] p,String s,String[] args,String sort){return null;}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
}
