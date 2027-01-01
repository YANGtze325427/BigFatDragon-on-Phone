package cn.dafeilong.bridge;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

public final class MainActivity extends Activity {
    private final Handler main=new Handler(Looper.getMainLooper());
    private LinearLayout body;
    private TextView status;
    private DragonView dragon;
    private boolean controls,starting,projecting;
    private String issue;
    private static final int ACCESS=1,NOTIFY=2,FILES=3,PROJECTION=4,TREE=9;
    private static final int INK=0xff382d54, GREEN=0xff7457aa, WHITE=Color.WHITE, MINT=0xffe9defb;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private void add(View v,int top){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(top);body.addView(v,lp);
    }
    private void card(View v,int color){
        GradientDrawable shape=new GradientDrawable();shape.setColor(color);
        shape.setCornerRadius(dp(16));v.setBackground(shape);
        v.setPadding(dp(16),dp(14),dp(16),dp(14));
    }
    private TextView label(String text,int size,int color,int top){
        TextView t=new TextView(this);t.setTextSize(size);t.setTextColor(color);t.setText(text);
        if(size>=18)t.setTypeface(Typeface.DEFAULT_BOLD);add(t,top);return t;
    }
    private TextView action(String text,int bg,int fg,Runnable click){
        Button b=new Button(this);b.setText(text);b.setTextSize(16);b.setTextColor(fg);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setAllCaps(false);b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);card(b,bg);b.setGravity(Gravity.CENTER);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x22000000),b.getBackground(),null));
        b.setOnClickListener(v->click.run());return b;
    }
    private TextView button(String text,int bg,int fg,Runnable click){
        TextView b=action(text,bg,fg,click);add(b,10);return b;
    }
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        if(saved!=null){
            controls=saved.getBoolean("controls");
            starting=saved.getBoolean("starting");
            projecting=saved.getBoolean("projecting");
            if(!starting)showControls();
        }else route(getIntent());
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);setIntent(intent);route(intent);
    }
    private void route(Intent intent){
        if(Bridge.running)DesktopPet.sync();
        if("cn.dafeilong.bridge.LEADERBOARD".equals(intent.getAction())){controls=true;showControls();ComboBoard.show(this);return;}
        controls=Intent.ACTION_APPLICATION_PREFERENCES.equals(intent.getAction());
        if(!controls&&enrolled()&&(Bridge.running||Binding.resumeAllowed(this,false))&&AppScope.all(this)){
            startFlow();
        }else showControls();
    }
    private boolean enrolled(){return getSharedPreferences("device",0).contains("value");}
    private void showControls(){
        starting=false;
        if(dragon!=null)dragon.pauseAnimation();
        var scroll=new ScrollView(this);scroll.setBackgroundColor(0xfffaf6ff);
        body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        scroll.setOnApplyWindowInsetsListener((v,i)->{
            Insets bars=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            body.setPadding(bars.left+dp(22),bars.top+dp(24),bars.right+dp(22),bars.bottom+dp(32));return i;});
        setContentView(scroll);
        dragon=new DragonView(this);
        body.addView(dragon.image,new LinearLayout.LayoutParams(-1,dp(134)));
        label(controls?"连接设置":"手机大肥龙",24,INK,12).setGravity(Gravity.CENTER);
        status=label("",16,INK,8);status.setGravity(Gravity.CENTER);
        boolean active=Bridge.running||Binding.active(this);
        if(active)button("停止远程协助",0xffaa3429,WHITE,()->{
            Binding.revoke(this);Bridge.stop("手机端已停止共享");finish();
        });
        if(!enrolled()||(!active&&controls)){
            button("复制设备指纹",GREEN,WHITE,this::copyFingerprint);
        }
        if(enrolled()){
            button(active&&AppScope.all(this)?"进入 Dot":"开启全部应用协助并进入 Dot",GREEN,WHITE,this::startFlow);
        }
        if(controls){
            button(SharedFiles.granted()?"管理文件权限":"申请所有文件访问",WHITE,GREEN,()->filesPermission(false));
            button("选择共享文件夹",WHITE,GREEN,()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION),TREE));
            if(!active&&enrolled())button("使用系统投屏",WHITE,GREEN,()->{
                projecting=true;startFlow();
            });
        }
        button("全球连摔榜",WHITE,GREEN,()->ComboBoard.show(this));
        dragon.resumeAnimation();
        main.removeCallbacks(render);render.run();
    }
    private void copyFingerprint(){
        try{
            String origin=Vault.origin(BuildConfig.RELAY_ORIGIN);
            String key=Vault.configure(this,origin,enrolled()?"":Vault.random(32));
            getSystemService(ClipboardManager.class).setPrimaryClip(
                ClipData.newPlainText("设备指纹",Vault.fingerprint(key)));
            warn("已复制设备指纹");controls=true;showControls();
        }catch(Exception e){warn("设备登记失败");}
    }
    private void warn(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    private void failed(String why){
        issue=why;projecting=false;controls=true;showControls();
    }
    private void startFlow(){
        if(starting)return;
        starting=true;issue=null;
        if(Touch.active==null&&Touch.disabled(this)){
            try{startActivityForResult(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),ACCESS);}
            catch(RuntimeException e){failed("请开启无障碍服务");}
        }else afterAccess();
    }
    private void afterAccess(){
        if(Touch.active==null&&Touch.disabled(this)){failed("无障碍服务未开启");return;}
        AppScope.save(this,java.util.Set.of(),true);
        var prefs=getSharedPreferences("setup",0);
        if(Build.VERSION.SDK_INT>=33&&!prefs.getBoolean("notifications",false)&&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            prefs.edit().putBoolean("notifications",true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},NOTIFY);
            return;
        }
        afterNotification();
    }
    @Override public void onRequestPermissionsResult(int req,String[] names,int[] grants){
        super.onRequestPermissionsResult(req,names,grants);
        if(req==NOTIFY&&starting)afterNotification();
    }
    private void afterNotification(){
        var prefs=getSharedPreferences("setup",0);
        if(!SharedFiles.granted()&&!prefs.getBoolean("files",false)){
            prefs.edit().putBoolean("files",true).apply();
            filesPermission(true);return;
        }
        enter();
    }
    private void filesPermission(boolean initial){
        try{
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                android.net.Uri.parse("package:"+getPackageName())),FILES);
        }catch(RuntimeException e){
            try{startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),FILES);}
            catch(RuntimeException fallback){warn("系统文件权限页不可用");if(initial)enter();}
        }
    }
    private void enter(){
        if(!starting)return;
        if(!Bridge.running){
            try{
                if(projecting){
                    startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),PROJECTION);
                    return;
                }
                boolean resume=Binding.resumeAllowed(this,false);
                startForegroundService(new Intent(this,Bridge.class).setAction(resume?Bridge.RESUME:Bridge.ASSIST));
            }catch(RuntimeException e){failed("连接失败 · "+e.getClass().getSimpleName());return;}
        }
        openDot();
    }
    private void openDot(){
        if(!DotLauncher.open(this)){failed("未找到 ChatGPT");return;}
        finish();
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(req==ACCESS&&starting){afterAccess();return;}
        if(req==FILES){if(starting)enter();else showControls();return;}
        if(req==TREE&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            try{
                var uri=data.getData();
                int flags=((data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION)!=0?Intent.FLAG_GRANT_READ_URI_PERMISSION:0)|
                    ((data.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=0?Intent.FLAG_GRANT_WRITE_URI_PERMISSION:0);
                getContentResolver().takePersistableUriPermission(uri,flags);
                var prefs=getSharedPreferences("files",0);
                String old=prefs.getString("tree","");
                prefs.edit().putString("tree",uri.toString()).apply();
                if(!old.isEmpty()&&!old.equals(uri.toString()))SharedFiles.release(this,android.net.Uri.parse(old));
                warn("已连接共享文件夹");
            }catch(SecurityException e){warn("文件夹授权失败");}
            return;
        }
        if(req==PROJECTION){
            projecting=false;
            if(result!=RESULT_OK||data==null){failed("投屏已取消");return;}
            try{
                startForegroundService(new Intent(this,Bridge.class).putExtra("consent",data)
                    .putExtra("choose",Build.VERSION.SDK_INT>=34));
                openDot();
            }catch(RuntimeException e){failed("投屏启动失败");}
        }
    }
    private final Runnable render=new Runnable(){
        @Override public void run(){
            if(status==null||isFinishing())return;
            boolean live=Bridge.running;
            String text=issue!=null?issue:!enrolled()?"待登记":live&&Touch.active==null?"无障碍服务重连中":Bridge.status;
            if(!text.contentEquals(status.getText()))status.setText(text);
            dragon.render(DragonView.stateFor(live,starting,Touch.active!=null,Bridge.paired));
            main.postDelayed(this,500);
        }
    };
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putBoolean("controls",controls);b.putBoolean("starting",starting);b.putBoolean("projecting",projecting);
    }
    @Override protected void onResume(){
        super.onResume();
        if(Bridge.running)DesktopPet.sync();
        if(dragon!=null){dragon.resumeAnimation();main.removeCallbacks(render);render.run();}
    }
    @Override protected void onPause(){
        main.removeCallbacks(render);if(dragon!=null)dragon.pauseAnimation();super.onPause();
    }
}
