package org.pcs.amcheck;
import android.app.*;
import android.os.Bundle;
public final class Runner extends Instrumentation {
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            org.pcs.ambridge.AndroidCheck.main(new String[]{getTargetContext().getCacheDir().getAbsolutePath()});
            result.putString("pcs","PASS_SQLITE_CSV_JSONL_ZIP");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable ex){
            result.putString("failure",android.util.Log.getStackTraceString(ex));
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
