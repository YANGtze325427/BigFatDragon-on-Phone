package cn.dafeilong.bridge;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.Set;

final class DotLauncher {
    static final String CHAT="com.openai.chatgpt";
    static final String DOTS="https://chatgpt.com/dots";
    private static long until;
    static String route="idle";
    static Intent destination(PackageManager pm){
        Intent target=new Intent(Intent.ACTION_VIEW,Uri.parse(DOTS)).setPackage(CHAT)
            .addCategory(Intent.CATEGORY_BROWSABLE);
        if(pm.resolveActivity(target,PackageManager.MATCH_DEFAULT_ONLY)!=null)return target;
        return pm.getLaunchIntentForPackage(CHAT);
    }
    static boolean open(Context a){
        Intent target=destination(a.getPackageManager());
        if(target==null){route="missing";return false;}
        try{
            until=SystemClock.elapsedRealtime()+12000;
            route=Intent.ACTION_VIEW.equals(target.getAction())?"app_link":"chatgpt";
            if(!(a instanceof Activity))target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(target);return true;
        }catch(ActivityNotFoundException|SecurityException error){
            until=0;route="failed";return false;
        }
    }
    // Only the ChatGPT navigation tab, during a launch requested by the owner.
    // No coordinate fallback or interaction with chat messages.
    static void onWindow(Touch service,CharSequence pkg){
        if(pkg==null||until==0||SystemClock.elapsedRealtime()>until||!CHAT.contentEquals(pkg))return;
        var root=service.getRootInActiveWindow();
        if(root==null||!CHAT.equals(String.valueOf(root.getPackageName())))return;
        var candidates=root.findAccessibilityNodeInfosByText("Dot");
        for(var label:candidates){
            String name=String.valueOf(label.getText()).trim();
            String desc=String.valueOf(label.getContentDescription()).trim();
            if(!tabLabel(name)&&!tabLabel(desc))continue;
            for(var n=label;n!=null;n=n.getParent()){
                if(!n.isVisibleToUser()||!CHAT.equals(String.valueOf(n.getPackageName())))break;
                String role=String.valueOf(n.getExtras().getCharSequence("AccessibilityNodeInfo.roleDescription"));
                String clazz=String.valueOf(n.getClassName());
                String id=String.valueOf(n.getViewIdResourceName());
                boolean tab=role.equalsIgnoreCase("Tab")||role.equals("标签页")||role.equals("选项卡")
                    ||clazz.endsWith(".Tab")||id.endsWith("/dot_tab")||id.endsWith("/dots_tab");
                if(tab&&n.isClickable()){
                    until=0;
                    if(n.isSelected())route="tab_selected";
                    else if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))route="tab_clicked";
                    return;
                }
                if(n.isClickable())break;
            }
        }
    }
    static boolean tabLabel(String name){return Set.of("Dot","Dots","我的 Dot").contains(name);}
}
