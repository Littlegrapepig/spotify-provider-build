package dev.kifranei.ampp.media

import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.*
import android.media.*
import android.media.session.*
import android.os.*
import android.view.*
import android.widget.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.nativeCanvas
import dev.amenhancer.plugin.api.PluginContext
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.nio.file.*
import kotlin.math.*

internal object ResumeRule {
    fun eligible(saved:String, current:String, age:Long, length:Long, duration:Long, at:Long, now:Long, touched:Boolean) =
        !touched && saved.isNotBlank() && saved==current && age in 0..86400000L &&
        duration>5000 && abs(length-duration)<1500 && at in 1000..(duration-1800) && now>=0 && now+550<at
}

internal object Bridge {
    private const val red=0xfffa233b.toInt()
    private val main=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private var session=WeakReference<Any>(null)
    private var media=WeakReference<MediaSession>(null)
    private lateinit var ctx:PluginContext
    private lateinit var opts:MediaSettings
    private var running=false
    private var touched=false
    private var restoring=false
    private var first=0L
    private var attempts=0
    private var lastTry=0L
    private var old:List<String>?=null
    private var last=""
    private var standalone=false
    private val tone=mutableStateOf(0xffffa7b6.toInt())
    private val route=mutableStateOf("手机" to 0)
    private var art=WeakReference<Bitmap>(null)
    private var nextRoute=0L
    private val file get()=File(ctx.dataDirectory,"bridge.resume")
    private fun log(s:String,t:Throwable?=null){ctx.log("Bridge "+s,t)}
    private val methods=mutableMapOf<Pair<Class<*>,String>,java.lang.reflect.Method>()
    private fun read(o:Any?,name:String):Any? {
        if(o==null)return null
        return methods.getOrPut(o.javaClass to name){
            o.javaClass.declaredMethods.first{it.name==name && it.parameterCount==0}.apply{isAccessible=true}
        }.invoke(o)
    }
    fun start(c:PluginContext, config:MediaSettings):String {
        ctx=c; opts=config; running=true
        val scope=PluginScope()
        val loaders=listOfNotNull(c.javaClass.classLoader,PluginContext::class.java.classLoader,c.hostClassLoader,javaClass.classLoader)
        fun type(n:String)=loaders.firstNotNullOfOrNull{runCatching{Class.forName(n,false,it)}.getOrNull()}
        fun observe(m:java.lang.reflect.Method,fn:(Any)->Unit)=runCatching {
            check(MediaRuntime.observeMethod(m,object:PluginMethodHook(){
                override fun afterHookedMethod(param:MethodHookParam){
                    if(param.throwable==null)param.thisObject?.let(fn)
                }
            },scope))
        }.onFailure{log(m.name,it)}.isSuccess
        val host=type("dev.amenhancer.module.hook.StandalonePlayerSession")
        standalone=host!=null
        val clock=host?.declaredMethods?.firstOrNull{it.name=="publish" && it.parameterCount==1}?.let{
            observe(it){v->session=WeakReference(v)}
        }==true
        host?.declaredMethods?.filter{it.name in listOf("next","previous","seekTo","swipeTrack")}?.forEach{
            observe(it){if(!restoring)touched=true}
        }
        observe(MediaSession::class.java.getDeclaredMethod("setPlaybackState",PlaybackState::class.java)){
            val m=it as MediaSession
            main.post{if(running)media=WeakReference(m)}
        }
        val icons=type("dev.amenhancer.player.PlayerIconsKt")?.declaredMethods?.firstOrNull{
            it.name.startsWith("Icon") && it.parameterTypes.getOrNull(1)==Modifier::class.java &&
                it.parameterTypes.first().simpleName=="Glyph"
        }?.let{m->runCatching{
            MediaRuntime.hookMethod(m,object:PluginMethodHook(){
                override fun beforeHookedMethod(param:MethodHookParam){
                    val name=(param.args[0] as? Enum<*>)?.name?:return
                    val output=name=="Output" && opts.iosControls
                    if(!output && !(opts.monetMode.isEnabled && (name.startsWith("Play") || name.startsWith("Pause"))))return
                    val mod=param.args[1] as? Modifier?:return
                    param.args[1]=mod.drawWithContent {
                        val canvas=drawContext.canvas.nativeCanvas
                        val w=size.width;val h=size.height
                        if(!running||w<1||h<1)drawContent()
                        else if(output) drawRoute(canvas,w,h,route.value)
                        else {
                            val id=canvas.saveLayer(0f,0f,w,h,null)
                            try{drawContent();canvas.drawColor(tone.value,PorterDuff.Mode.SRC_IN)}
                            finally{canvas.restoreToCount(id)}
                        }
                    }
                }
            },scope)
        }.onFailure{log("icon",it)}.getOrDefault(false)}==true
        val accent=runCatching{
            val field=checkNotNull(type("dev.amenhancer.player.PlayerMoreActionsSheetKt")).getDeclaredField("MoreActionAccentBlue")
            field.isAccessible=true
            val before=field.getLong(null)
            val after=red.toLong() shl 32
            if(before ushr 32==0xff0a84ffL) {
                field.setLong(null,after)
                scope.onClose{runCatching{field.setLong(null,before)}}
            }
            field.getLong(null)==after
        }.getOrDefault(false)
        observe(Dialog::class.java.getDeclaredMethod("show")){o->
            val d=o as Dialog
            if(opts.playerGlass)main.postDelayed({if(running && d.isShowing)runCatching{polish(d)}},100)
        }
        observe(Activity::class.java.getDeclaredMethod("onResume")){o->
            val a=o as Activity
            if(a.packageName==c.hostPackageName) watch(a.window.decorView)
        }
        val timerClass=type("com.apple.android.music.playback.SleepTimer")
        timerClass?.declaredMethods?.filter{it.name in listOf("cleanup","setTimerEndofEntity","setTimer","stopPlayback")}?.forEach{method->
            runCatching{
                MediaRuntime.observeMethod(method,object:PluginMethodHook(){
                    override fun afterHookedMethod(param:MethodHookParam){
                        if(param.throwable!=null)return
                        val ms=if(method.name=="setTimer")param.args.firstOrNull() as? Long else null
                        main.post{
                            if(running){
                                if(ms!=null && ms>0)setTimer(0,ms)
                                else if(deadline>0)setTimer(0)
                            }
                        }
                    }
                },scope)
            }
        }
        runCatching{
            val listener=checkNotNull(type("com.apple.android.music.playback.SleepTimer\$PredefinedTimerListener"))
            MediaRuntime.hookMethod(listener.getDeclaredMethod("onPlaybackStateChanged",Integer.TYPE),object:PluginMethodHook(){
                override fun beforeHookedMethod(param:MethodHookParam){
                    if(deadline>System.currentTimeMillis() && param.args.firstOrNull()==1)param.result=null
                }
            },scope)
        }.onFailure{log("timer listener unavailable",it)}
        scope.activate()
        c.onClose{scope.close();main.post{running=false;main.removeCallbacksAndMessages(null);io.shutdown()}}
        io.execute{
            val saved=runCatching{file.readLines().takeIf{it.size==4}}.getOrNull()
            val timer=runCatching{File(c.dataDirectory,"bridge.timer").readText().trim().toLong()}.getOrDefault(0L)
            main.post{if(running){old=saved;if(timer>System.currentTimeMillis())deadline=timer;tick.run()}}
        }
        return "Bridge · clock=$clock · icon=$icons · menuRed=$accent".also{log(it)}
    }
    private val tick=object:Runnable{
        override fun run(){
            if(!running)return
            runCatching{update()}.onFailure{if(!warned){warned=true;log("clock",it)}}
            runCatching{timerTick()}
            if(SystemClock.elapsedRealtime()>=nextRoute){
                nextRoute=SystemClock.elapsedRealtime()+1600
                runCatching{updateRoute()}
            }
            main.postDelayed(this,500)
        }
    }
    private var warned=false
    private fun update(){
        val s=session.get()?.takeUnless{runCatching{it.javaClass.getDeclaredField("closed").apply{isAccessible=true}.getBoolean(it)}.getOrDefault(false)}
        val mc=media.get()?.takeIf{it.isActive}?.controller
        val state=runCatching{read(s,"getState")}.getOrNull()
        val meta=mc?.metadata
        val ps=mc?.playbackState
        val id=if(state!=null)read(state,"getMediaId")?.toString()?.takeIf{it.isNotBlank()&&it!="0"}
            ?:listOf(read(state,"getTitle"),read(state,"getArtist"),read(state,"getAlbum")).joinToString("|").takeIf{it.length>3}
        else meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?:meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.plus("|"+meta.getString(MediaMetadata.METADATA_KEY_ARTIST))
        if(id.isNullOrBlank())return
        val key=java.util.UUID.nameUUIDFromBytes(id.toByteArray()).toString()
        val now=SystemClock.elapsedRealtime()
        if(opts.monetMode==MonetMode.SYSTEM && Build.VERSION.SDK_INT>=31)tone.value=ctx.application.getColor(android.R.color.system_accent1_200)
        if(opts.monetMode==MonetMode.COVER && standalone){
            val b=runCatching{read(read(state,"getArtwork"),"getBitmap") as? Bitmap}.getOrNull()
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)?:meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            if(b!=null && b!==art.get() && !b.isRecycled){
                art=WeakReference(b)
                runCatching{sample(b)}
            }
        }
        val duration=if(state!=null)(read(s,"durationMs") as? Number)?.toLong()?:return
            else meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?:return
        val pos=if(state!=null)(read(s,"positionMs") as Number).toLong()
            else {
                if(ps==null || ps.state !in listOf(PlaybackState.STATE_PLAYING,PlaybackState.STATE_PAUSED))return
                ps.position+if(ps.state==PlaybackState.STATE_PLAYING && ps.lastPositionUpdateTime>0)
                    ((now-ps.lastPositionUpdateTime)*ps.playbackSpeed).toLong() else 0L
            }
        if(duration<=0 || pos !in 0..duration || read(state,"isBuffering")==true)return
        val saved=old
        if(saved!=null){
            if(saved[0]!=key && !touched && now-first<5000 && first!=0L)return
            if(first==0L)first=now
            val at=saved[2].toLongOrNull()?:0L
            if(!touched && now-first<1250)return
            if(ResumeRule.eligible(saved[0],key,System.currentTimeMillis()-(saved[3].toLongOrNull()?:0),
                    saved[1].toLongOrNull()?:0,duration,at,pos,touched)){
                if(now-lastTry<1600)return
                if(attempts<2){
                    lastTry=now;attempts++;restoring=true
                    try{
                        if(state!=null && s!=null)s.javaClass.getDeclaredMethod("seekTo",Long::class.javaPrimitiveType).invoke(s,at)
                        else mc?.transportControls?.seekTo(at)
                    }finally{restoring=false}
                    return
                }
                log("restore not confirmed")
            }
            old=null
        }
        if(pos==0L && read(state,"isPlaying")==false && !touched)return
        val line="$key\n$duration\n$pos"
        if(line==last)return
        last=line
        val data=line+"\n"+System.currentTimeMillis()
        io.execute{runCatching{
            val tmp=File(file.parentFile,"bridge.resume.tmp")
            tmp.writeText(data)
            Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        }.onFailure{log("save",it)}}
    }
    private fun sample(b:Bitmap){
        
        if(b.config==Bitmap.Config.HARDWARE){
            io.execute{runCatching{
                val cp=b.copy(Bitmap.Config.ARGB_8888,false)?:return@runCatching
                try{val c=color(cp);main.post{if(art.get()===b)tone.value=c}}finally{cp.recycle()}
            }}
        }else tone.value=color(b)
    }
    private fun color(b:Bitmap,x:Bitmap=Bitmap.createBitmap(12,12,Bitmap.Config.ARGB_8888)):Int{
        Canvas(x).drawBitmap(b,null,Rect(0,0,12,12),Paint(Paint.FILTER_BITMAP_FLAG))
        val hsv=FloatArray(3);val bins=FloatArray(24)
        for(i in 0..143){
            Color.colorToHSV(x.getPixel(i%12,i/12),hsv)
            bins[(hsv[0]/15).toInt().coerceIn(0,23)]+=hsv[1]*hsv[2]
        }
        val j=bins.indices.maxByOrNull{bins[it]}?:0
        return if(bins[j]<0.2f)Color.WHITE else Color.HSVToColor(floatArrayOf(j*15f+7f,.38f,1f))
    }
    private fun updateRoute(){
        val app=ctx.application
        val m=app.getSystemService(Context.MEDIA_ROUTER_SERVICE) as android.media.MediaRouter
        val r=m.getSelectedRoute(android.media.MediaRouter.ROUTE_TYPE_LIVE_AUDIO)
        val am=app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val selected=if(Build.VERSION.SDK_INT>=33)runCatching{am.getAudioDevicesForAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).firstOrNull()}.getOrNull() else null
        val type=selected?.type?:0
        val label=r.name?.toString().orEmpty()
        val kind=when{
            r.playbackType==android.media.MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE->3
            type in listOf(3,4,11,12,22)->1
            type in listOf(7,8,23,26,27,30)||r.deviceType==3->2
            else->0
        }
        val name=if(kind in 1..2 && (label.isBlank()||r==m.defaultRoute))selected?.productName?.toString()?:label else label
        route.value=name.ifBlank{if(kind==0)Build.MODEL else "Audio"} to kind
    }
    private fun drawRoute(c:Canvas,w:Float,h:Float,pair:Pair<String,Int>){
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.WHITE;strokeWidth=w*.074f;style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND}
        val k=c.save()
        try{
            c.scale(w,h);paint.strokeWidth=.066f
            when(pair.second){
                1,2->{
                    c.drawArc(.22f,.02f,.78f,.57f,180f,180f,false,paint)
                    for(x in listOf(.22f,.68f))c.drawRoundRect(x,.29f,x+.1f,.52f,.04f,.04f,paint)
                    if(pair.second==2)c.drawCircle(.5f,.38f,.028f,paint)
                }
                3->{c.drawRoundRect(.15f,.03f,.85f,.47f,.05f,.05f,paint);c.drawLine(.39f,.57f,.61f,.57f,paint)}
                else->{c.drawRoundRect(.34f,.01f,.66f,.55f,.05f,.05f,paint);c.drawLine(.46f,.46f,.54f,.46f,paint)}
            }
        }finally{c.restoreToCount(k)}
        paint.style=Paint.Style.FILL;paint.textAlign=Paint.Align.CENTER;paint.textSize=h*.43f
        val t=android.text.TextPaint(paint)
        val name=android.text.TextUtils.ellipsize(pair.first,t,w*3.4f,android.text.TextUtils.TruncateAt.END)
        c.drawText(name.toString(),w/2,h*1.09f,paint)
    }
    @Volatile private var deadline=0L
    private var recent=20
    private fun nativeTimer(ms:Long){
        runCatching{
            val type=ctx.hostClassLoader.loadClass("com.apple.android.music.playback.SleepTimer")
            val instance=type.getDeclaredMethod("getInstance",Application::class.java).apply{isAccessible=true}.invoke(null,ctx.application)
            if(ms>0)type.getDeclaredMethod("setTimer",java.lang.Long.TYPE).apply{isAccessible=true}.invoke(instance,ms)
            else type.getDeclaredMethod("cleanup").apply{isAccessible=true}.invoke(instance)
        }.onFailure{log("native timer fallback",it)}
    }
    private fun setTimer(minutes:Int,ms:Long=minutes*60000L){
        if(minutes>0)recent=minutes
        deadline=if(ms>0)System.currentTimeMillis()+ms else 0L
        val value=deadline
        io.execute{runCatching{File(ctx.dataDirectory,"bridge.timer").writeText(value.toString())}}
    }
    private fun timerTick(){
        if(deadline<=0 || System.currentTimeMillis()<deadline)return
        val mc=media.get()?.takeIf{it.isActive}?.controller
        val s=session.get()
        if(mc!=null)mc.transportControls.pause()
        else if(s!=null){
            if(read(read(s,"getState"),"isPlaying")==true)s.javaClass.getDeclaredMethod("togglePlayPause").invoke(s)
        }else return
        setTimer(0)
    }
    fun bind(title:TextView,dialog:Dialog){
        title.text="睡眠定时 · 自定义"+if(deadline>0)"（剩余 "+max(0,(deadline-System.currentTimeMillis()+59999)/60000)+" 分）" else ""
        title.setOnClickListener{
            val a=title.context
            val field=EditText(a).apply{inputType=android.text.InputType.TYPE_CLASS_NUMBER;setText(recent.toString());selectAll()}
            val d=AlertDialog.Builder(a).setTitle("自定义睡眠时间（1–720 分钟）").setView(field)
                .setPositiveButton("开始",null).setNegativeButton("返回",null)
                .setNeutralButton("关闭定时"){_,_->nativeTimer(0);setTimer(0);dialog.dismiss()}.show()
            d.getButton(-1).setOnClickListener{
                val n=field.text.toString().toIntOrNull()
                if(n==null||n !in 1..720)field.error="1–720"
                else{nativeTimer(n*60000L);setTimer(n);d.dismiss();dialog.dismiss();Toast.makeText(a,"$n 分钟后暂停",Toast.LENGTH_SHORT).show()}
            }
        }
    }
    private fun walk(v:View,fn:(View)->Unit){
        fn(v)
        if(v is ViewGroup)for(i in 0 until v.childCount)walk(v.getChildAt(i),fn)
    }
    private fun name(v:View)=if(v.id<=0)"" else runCatching{v.resources.getResourceEntryName(v.id)}.getOrDefault("")
    private fun blue(c:Int)= (c and 0xffffff) in listOf(0x007aff,0x0a84ff,0x0088ff,0x0091ff,0x007aff,0x008aff,0x0095ff)
    private fun watch(v:View){
        if(watched.containsKey(v))return
        watched[v]=true
        var whenNext=0L
        val task=Runnable{if(running && v.isAttachedToWindow)runCatching{
            walk(v){x->
                if(x is TextView && x !is EditText && (blue(x.currentTextColor) ||
                    (x.text.toString() in listOf("Clear","清除","清空") && Color.red(x.currentTextColor)>190 && Color.green(x.currentTextColor)<140)) && !x.isTextSelectable){
                    val c=x.currentTextColor
                    if((c and 0xffffff)!=(red and 0xffffff))x.setTextColor((c and -0x1000000) or (red and 0xffffff))
                }
                if(x is EditText && Build.VERSION.SDK_INT>=29 && !cursors.containsKey(x)){
                    x.textCursorDrawable?.mutate()?.setTint(red);cursors[x]=true
                }
                if(x is ImageView && x.imageTintList?.defaultColor?.let(::blue)==true)x.imageTintList=android.content.res.ColorStateList.valueOf(red)
                val bg=x.background as? ColorDrawable
                if(bg!=null && blue(bg.color) && x.height<=6*x.resources.displayMetrics.density)x.setBackgroundColor(red)
                if(x.javaClass.simpleName=="TabLayout" && !tabs.containsKey(x))runCatching{
                    x.javaClass.getMethod("setSelectedTabIndicatorColor",Integer.TYPE).invoke(x,red)
                    tabs[x]=true
                }
            }
        }}
        val listener=ViewTreeObserver.OnGlobalLayoutListener{
            if(running && SystemClock.uptimeMillis()>whenNext){
                whenNext=SystemClock.uptimeMillis()+350
                main.postDelayed(task,80)
            }
        }
        v.viewTreeObserver.addOnGlobalLayoutListener(listener);main.post(task)
        val ref=WeakReference(v)
        v.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){}
            override fun onViewDetachedFromWindow(v:View){
                ref.get()?.viewTreeObserver?.takeIf{it.isAlive}?.removeOnGlobalLayoutListener(listener)
                v.removeOnAttachStateChangeListener(this);watched.remove(v)
            }
        })
    }
    private val watched=java.util.WeakHashMap<View,Boolean>()
    private val cursors=java.util.WeakHashMap<View,Boolean>()
    private val tabs=java.util.WeakHashMap<View,Boolean>()
    private fun polish(d:Dialog){
        val win=d.window?:return
        val root=win.decorView
        if(root.context.packageName!=ctx.hostPackageName)return
        var sheet:View?=null
        var share=false
        var sleep:TextView?=null
        var glass=false
        walk(root){v->
            if(name(v)=="design_bottom_sheet")sheet=v
            if(v.javaClass.name.contains("Glass"))glass=true
            if(v is TextView){
                if(v.text.toString() in listOf("Share Song","Share Album","分享歌曲","共享歌曲","分享专辑","共享专辑","Copy Link","拷贝链接"))share=true
                if(v.text.toString() in listOf("Sleep Timer","睡眠定时","睡眠定时器"))sleep=v
            }
        }
        sleep?.let{bind(it,d)}
        if(glass)return
        val card=sheet?:return
        if(!share && sleep==null && card.height<root.height*.22)return
        val scale=root.resources.displayMetrics.density
        val dark=root.resources.configuration.uiMode and 48==32
        val fill=if(dark)0xd929292e.toInt() else 0xddfafafa.toInt()
        if(Build.VERSION.SDK_INT>=31 && root.context.getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled){
            win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            win.attributes=win.attributes.apply{blurBehindRadius=(18*scale).toInt()}
        }
        walk(card){v->
            val color=(v.background as? ColorDrawable)?.color
            if(color==Color.WHITE || color==Color.BLACK)v.setBackgroundColor(Color.TRANSPARENT)
        }
        card.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(fill,if(dark)0xcf18181b.toInt() else 0xd8ffffff.toInt())).apply{
            cornerRadius=32*scale;setStroke(max(1,scale.toInt()),0x60ffffff)
        }
        card.clipToOutline=true
        (card.layoutParams as? ViewGroup.MarginLayoutParams)?.let{
            it.leftMargin=(8*scale).toInt();it.rightMargin=it.leftMargin;card.layoutParams=it
        }
    }
}
