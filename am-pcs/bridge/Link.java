package org.pcs.ambridge;
import android.app.Activity;
import android.content.*;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.widget.*;

public final class Link extends Activity {
    TextView info;Button test,allow;
    boolean ok;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        boolean fromAm=Feed.APP.equals(getCallingPackage())&&"org.pcs.ambridge.CONNECT".equals(getIntent().getAction());
        float d=getResources().getDisplayMetrics().density;
        ScrollView scroll=new ScrollView(this);LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);int p=(int)(22*d);
        panel.setPadding(p,p*3,p,p*3);scroll.addView(panel);
        TextView heading=new TextView(this);heading.setTextSize(27);heading.setText("PCS Bridge");panel.addView(heading);
        TextView help=new TextView(this);help.setTextSize(15);
        help.setText("\n从本机 PCS 的 pano.db 提取时间、歌手、歌名。检测需要为本工具授予 root。仅在检测或已授权的 Apple Music 读取时运行。快照在本工具私有缓存内处理，用完删除。无联网权限。\n\n授权后 Apple Music 及其进程内其他插件也可能访问这些播放记录。请只使用可信插件。可随时在此撤销。\n");
        panel.addView(help);
        test=new Button(this);test.setText("检测原库");panel.addView(test);
        info=new TextView(this);info.setTextIsSelectable(true);info.setTextSize(15);info.setText(Snapshot.last);panel.addView(info);
        allow=new Button(this);allow.setEnabled(false);
        allow.setText(fromAm?"允许 Apple Music 读取并返回":"请从 AM 内的 PCS 设置发起连接");panel.addView(allow);
        test.setOnClickListener(v->{
            test.setEnabled(false);allow.setEnabled(false);info.setText("正在检查，请留意 root 授权弹窗…");
            new Thread(()->{
                ok=false;
                try(ParcelFileDescriptor fd=Snapshot.open(getApplicationContext())){ok=fd!=null;}
                catch(Exception ignored){}
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    info.setText(Snapshot.last);test.setEnabled(true);allow.setEnabled(fromAm&&ok);
                });
            },"pcs-check").start();
        });
        allow.setOnClickListener(v->{
            if(!fromAm||!ok)return;
            getSharedPreferences("consent",0).edit().putBoolean("allow",true).commit();
            setResult(RESULT_OK,new Intent().setData(Feed.URI).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION));
            finish();
        });
        Button revoke=new Button(this);revoke.setText("撤销 Apple Music 的读取授权");panel.addView(revoke);
        revoke.setOnClickListener(v->{
            getSharedPreferences("consent",0).edit().clear().commit();
            revokeUriPermission(Feed.URI,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            info.setText("已撤销。请重启 Apple Music 以清除内存里的旧计数。");
            allow.setEnabled(false);
        });
        setContentView(scroll);
    }
}
