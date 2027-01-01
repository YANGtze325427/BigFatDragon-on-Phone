package cn.dafeilong.bridge;

import android.content.*;
import android.content.pm.*;
import android.provider.Settings;
import java.util.*;

// A manual selection is a snapshot. "All" follows newly installed entries
// and foreground components without a launcher (IME, chooser, system UI).
final class AppScope {
    static final class All extends LinkedHashSet<String>{}
    static boolean all(Context c){return c.getSharedPreferences("scope",0).getBoolean("all",false);}
    static boolean permits(Set<String> chosen,String pkg){
        return chosen instanceof All||chosen.contains(pkg);
    }
    static Set<String> current(Context context){
        Set<String> saved=context.getSharedPreferences("scope",0).getStringSet("packages",Set.of());
        if(!all(context))return saved;
        var a=new All();a.addAll(saved);return a;
    }
    static Set<String> read(Context context){
        if(!all(context))return context.getSharedPreferences("scope",0).getStringSet("packages",Set.of());
        var result=new All();
        var installed=new TreeMap<String,String>();
        listActivities(context.getPackageManager(),installed);
        result.addAll(installed.keySet());
        return result;
    }
    static void save(Context context,Set<String> chosen){save(context,chosen,false);}
    static void save(Context context,Set<String> chosen,boolean all){
        context.getSharedPreferences("scope",0).edit().putBoolean("all",all)
            .putStringSet("packages",new HashSet<>(chosen)).apply();
    }
    static boolean eligible(String pkg){return pkg!=null&&!pkg.trim().isEmpty();}
    // OEMs may expose Settings via ACTION_SETTINGS without a launcher icon.
    static void listActivities(PackageManager pm,Map<String,String> out){
        for(String cat:List.of(Intent.CATEGORY_LAUNCHER,Intent.CATEGORY_INFO,Intent.CATEGORY_HOME))
            addActivities(pm,out,new Intent(Intent.ACTION_MAIN).addCategory(cat),0);
        for(String action:List.of(Settings.ACTION_SETTINGS,Settings.ACTION_WIFI_SETTINGS,Settings.ACTION_WIRELESS_SETTINGS))
            addActivities(pm,out,new Intent(action),PackageManager.MATCH_SYSTEM_ONLY);
    }
    private static void addActivities(PackageManager pm,Map<String,String> out,Intent intent,int flags){
        for(ResolveInfo r:pm.queryIntentActivities(intent,flags)){
            ActivityInfo a=r.activityInfo;
            if(a==null||!a.exported||!a.enabled||!eligible(a.packageName))continue;
            out.putIfAbsent(a.packageName,r.loadLabel(pm).toString());
        }
    }
    static Intent launchIntent(PackageManager pm,String pkg,String panel,Set<String> allowed)throws Touch.Refusal{
        if(!permits(allowed,pkg)||!eligible(pkg))throw new Touch.Refusal("OUTSIDE_SCOPE");
        if(panel.isEmpty()){
            Intent launcher=pm.getLaunchIntentForPackage(pkg);
            if(launcher!=null)return launcher;
            Intent home=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(pkg);
            for(ResolveInfo match:pm.queryIntentActivities(home,0)){
                ActivityInfo a=match.activityInfo;
                if(a!=null&&a.enabled&&a.exported&&pkg.equals(a.packageName))return home.setClassName(pkg,a.name);
            }
            for(String kind:List.of("settings","wifi","wireless")){
                try{return launchIntent(pm,pkg,kind,allowed);}
                catch(Touch.Refusal e){if(!"APP_NOT_FOUND".equals(e.getMessage()))throw e;}
            }
            throw new Touch.Refusal("APP_NOT_FOUND");
        }
        String action=switch(panel){
            case "settings" -> Settings.ACTION_SETTINGS;
            case "wifi" -> Settings.ACTION_WIFI_SETTINGS;
            case "wireless" -> Settings.ACTION_WIRELESS_SETTINGS;
            default -> throw new Touch.Refusal("BAD_ARGUMENT");
        };
        Intent i=new Intent(action).setPackage(pkg);
        for(ResolveInfo r:pm.queryIntentActivities(i,PackageManager.MATCH_SYSTEM_ONLY)){
            ActivityInfo a=r.activityInfo;
            if(a!=null&&a.enabled&&a.exported&&pkg.equals(a.packageName))
                return i.setClassName(pkg,a.name);
        }
        throw new Touch.Refusal("APP_NOT_FOUND");
    }
}
