package cn.dafeilong.bridge;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import org.json.*;

/** Local-only transcript of dot notifications. Each card remains until dismissed. */
final class DotBubble {
    static final String TITLE="Dragon message bubbles";
    private static final Handler UI=new Handler(Looper.getMainLooper());
    private static final Runnable REFRESH=DotBubble::sync;
    private static Touch owner;
    private static ScrollView view;
    private static LinearLayout cards;
    private static WindowManager wm;
    private static WindowManager.LayoutParams layout;
    private static volatile boolean dotForeground;
    private static final ArrayList<String> queue=new ArrayList<>();
    private static final LinkedHashSet<String> seen=new LinkedHashSet<>();
    private static final LinkedHashSet<String> names=new LinkedHashSet<>();
    private static volatile int count;
    private static volatile boolean visible;
    private static volatile long lastAt;
    private static SharedPreferences prefs;
    private static int dp(float n){return Math.round(n*owner.getResources().getDisplayMetrics().density);}
    private static void init(Touch s){
        if(owner==s)return;
        detach();owner=s;wm=s.getSystemService(WindowManager.class);
        prefs=s.getSharedPreferences("dot_bubbles",Context.MODE_PRIVATE);
        queue.clear();seen.clear();names.clear();names.add("Dot");
        restore(prefs.getString("queue","[]"),queue);
        var hashes=new ArrayList<String>();restore(prefs.getString("seen","[]"),hashes);seen.addAll(hashes);
        var aliases=new ArrayList<String>();restore(prefs.getString("names","[]"),aliases);names.addAll(aliases);
        count=queue.size();
    }
    private static void restore(String json,ArrayList<String> dest){
        try{var a=new JSONArray(json);for(int i=0;i<a.length();i++)dest.add(a.getString(i));}
        catch(JSONException ignored){}
    }
    private static void save(){
        count=queue.size();
        prefs.edit().putString("queue",new JSONArray(queue).toString())
            .putString("seen",new JSONArray(seen).toString())
            .putString("names",new JSONArray(names).toString()).apply();
    }
    static String alias(String hint){
        if(hint==null)return "";
        if(hint.startsWith("向 ")&&hint.endsWith(" 发消息"))return hint.substring(2,hint.length()-4).trim();
        if(hint.startsWith("Message "))return hint.substring(8).trim();
        return "";
    }
    static boolean isDotMarker(CharSequence text){
        return "打开助手选项".contentEquals(String.valueOf(text))||
                "Open assistant options".equalsIgnoreCase(String.valueOf(text));
    }
    private static boolean dotWindow(Touch s){
        AccessibilityNodeInfo root=null;
        // Use the same focused application window as the controller readback.
        for(var w:s.getWindows()){
            if(w.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION&&
                (w.isActive()||w.isFocused())){root=w.getRoot();if(root!=null)break;}
        }
        if(root==null)root=s.getRootInActiveWindow();
        if(root==null||!DotLauncher.CHAT.contentEquals(String.valueOf(root.getPackageName())))return false;
        boolean marker=false;String name="";
        var pending=new java.util.ArrayDeque<AccessibilityNodeInfo>();pending.add(root);
        while(!pending.isEmpty()){
            var node=pending.removeFirst();
            if(!node.isVisibleToUser())continue;
            CharSequence text=node.getText(), desc=node.getContentDescription(), hint=node.getHintText();
            marker|=isDotMarker(text)||isDotMarker(desc);
            if(name.isEmpty()){name=alias(String.valueOf(text));if(name.isEmpty())name=alias(String.valueOf(desc));if(name.isEmpty())name=alias(String.valueOf(hint));}
            if(marker&&!name.isEmpty())break;
            for(int i=0;i<node.getChildCount();i++){var c=node.getChild(i);if(c!=null)pending.addLast(c);}
        }
        if(marker&&!name.isEmpty()&&names.add(name))save();
        return marker||!name.isEmpty()&&names.contains(name);
    }
    static boolean matches(String title,String name){
        String t=title.trim().toLowerCase(Locale.ROOT), n=name.trim().toLowerCase(Locale.ROOT);
        return !n.isEmpty()&&(t.equals(n)||t.equals("new message from "+n)||t.equals(n+" sent you a message")
            ||t.equals("来自"+n+"的消息")||t.equals("来自 "+n+" 的消息"));
    }
    private static boolean matchesName(String title){
        for(String n:names)if(matches(title,n))return true;
        return false;
    }
    // Compact extraction from Android's own posted notification. No other app is inspected.
    static String body(Notification n){
        CharSequence big=n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        CharSequence small=n.extras.getCharSequence(Notification.EXTRA_TEXT);
        return String.valueOf(big!=null?big:small!=null?small:"").trim();
    }
    static boolean addMessage(String text,String identity,boolean inside){
        if(text.isBlank())return false;
        if(!seen.add(identity))return false;
        // Keep recent delivery fingerprints, without discarding unread text.
        while(seen.size()>512)seen.remove(seen.iterator().next());
        if(!inside){queue.add(text);lastAt=System.currentTimeMillis();}
        save();return !inside;
    }
    static void event(Touch s,AccessibilityEvent e){
        if(!Bridge.running)return;
        init(s);
        int type=e.getEventType();
        if(type==AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED){
            if(!DotLauncher.CHAT.contentEquals(String.valueOf(e.getPackageName())))return;
            if(!(e.getParcelableData() instanceof Notification n)||n.extras==null
                   ||(n.flags&Notification.FLAG_GROUP_SUMMARY)!=0)return;
            dotForeground=dotWindow(s);
            boolean added=false;
            var bundles=n.extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            java.util.List<Notification.MessagingStyle.Message> messages=bundles==null?java.util.List.of():Notification.MessagingStyle.Message.getMessagesFromBundleArray(bundles);
            for(var m:messages){
                var person=m.getSenderPerson();
                String sender=person==null?"":String.valueOf(person.getName());
                if(matchesName(sender)&&m.getText()!=null){
                    String text=m.getText().toString();
                    added|=addMessage(text,"msg:"+sender+":"+m.getTimestamp()+":"+text,dotForeground);
                }
            }
            if(messages.isEmpty()){
                String title=String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TITLE));
                String text=body(n);
                String channel=n.getChannelId();
                if(matchesName(title)||(channel!=null&&channel.toLowerCase(Locale.ROOT).contains("dot")))
                    added=addMessage(text,"notice:"+title+":"+n.when+":"+text,dotForeground);
            }
            if(added)render();
            return;
        }
        if(type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED||type==AccessibilityEvent.TYPE_WINDOWS_CHANGED||
           type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED){
            if(s.getPackageName().contentEquals(String.valueOf(e.getPackageName())))return;
            if(!UI.hasCallbacks(REFRESH))UI.postDelayed(REFRESH,150);
        }
    }
    static void sync(){
        Touch s=Touch.active;
        if(s==null||!Bridge.running||!DesktopPet.awake(s)){detach();if(s==null)owner=null;return;}
        init(s);boolean inside=dotWindow(s);
        if(inside!=dotForeground){dotForeground=inside;render();}
        else if(view==null&&!queue.isEmpty()&&!inside)render();
    }
    private static GradientDrawable rounded(int color,int stroke,float radius){
        GradientDrawable bg=new GradientDrawable();bg.setColor(color);
        bg.setCornerRadius(dp(radius));bg.setStroke(dp(1),stroke);return bg;
    }
    private static void detach(){
        if(view!=null&&wm!=null){try{wm.removeViewImmediate(view);}catch(RuntimeException ignored){}}
        view=null;cards=null;visible=false;
    }
    private static void render(){
        if(owner==null||dotForeground||queue.isEmpty()||!Bridge.running||!DesktopPet.awake(owner)){detach();return;}
        if(view==null){
            cards=new LinearLayout(owner);cards.setOrientation(LinearLayout.VERTICAL);
            var metrics=wm.getCurrentWindowMetrics();
            var insets=metrics.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            int width=Math.min(dp(248),metrics.getBounds().width()-insets.left-insets.right-dp(24));
            int height=Math.max(dp(84),(int)(metrics.getBounds().height()*.40f));
            layout=DesktopPet.layout(TITLE,false);
            layout.width=width;layout.height=height;
            int[] pet=DesktopPet.bubbleAnchor();
            int screenWidth=metrics.getBounds().width(), screenHeight=metrics.getBounds().height();
            layout.x=pet==null?screenWidth-insets.right-width-dp(10):
                Math.max(insets.left+dp(5),Math.min(screenWidth-insets.right-width-dp(5),pet[0]+pet[2]/2-width/2));
            if(pet!=null&&pet[1]>screenHeight/2){
                layout.gravity=Gravity.BOTTOM|Gravity.LEFT;layout.y=screenHeight-pet[1]+dp(4);
            }else layout.y=pet==null?insets.top+dp(12):Math.min(screenHeight-insets.bottom-height,pet[1]+pet[3]+dp(4));
            // The window grows only with its cards and never makes a full-screen invisible input trap.
            layout.height=WindowManager.LayoutParams.WRAP_CONTENT;
            // Bound the scroll window, not the unread queue.
            final int maxHeight=height;
            view=new ScrollView(owner){
                @Override protected void onMeasure(int w,int h){
                    super.onMeasure(w,View.MeasureSpec.makeMeasureSpec(maxHeight,View.MeasureSpec.AT_MOST));
                }
            };
            view.setVerticalScrollBarEnabled(true);view.setClipToPadding(false);view.setPadding(0,dp(2),0,dp(2));
            view.addView(cards,new ScrollView.LayoutParams(-1,-2));
            try{wm.addView(view,layout);visible=true;}catch(RuntimeException e){detach();return;}
        }
        cards.removeAllViews();
        for(int i=0;i<queue.size();i++){
            final int index=i;
            LinearLayout card=new LinearLayout(owner);card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(10),dp(4),dp(8),dp(9));
            card.setBackground(rounded(0xfffaf4ff,0xffc9a9eb,15));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(6);
            cards.addView(card,lp);
            LinearLayout top=new LinearLayout(owner);top.setGravity(Gravity.CENTER_VERTICAL);
            TextView name=new TextView(owner);name.setText("大肥龙");name.setTextSize(12);name.setTextColor(0xff7951ae);
            top.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            TextView close=new TextView(owner);close.setText("×");close.setTextSize(21);close.setGravity(Gravity.CENTER);
            close.setContentDescription("关闭这条消息");close.setTextColor(0xff7951ae);
            top.addView(close,new LinearLayout.LayoutParams(dp(36),dp(36)));
            close.setOnClickListener(v->{if(index<queue.size()){queue.remove(index);save();render();}});
            card.addView(top,new LinearLayout.LayoutParams(-1,-2));
            TextView text=new TextView(owner);text.setText(queue.get(i));text.setTextSize(14);text.setTextColor(0xff30213f);
            card.addView(text,new LinearLayout.LayoutParams(-1,-2));
        }
        view.post(()->{if(view!=null)view.fullScroll(View.FOCUS_DOWN);});
    }
    static void remote(JSONObject q,JSONObject out)throws Exception{
        var result=new java.util.concurrent.CompletableFuture<Boolean>();
        String text=q.getString("text"), id=q.optString("messageId",java.util.UUID.randomUUID().toString());
        UI.post(()->{
            try{
                Touch s=Touch.active;if(s==null){result.completeExceptionally(new Touch.Refusal("ACCESSIBILITY_UNAVAILABLE"));return;}
                init(s);dotForeground=dotWindow(s);
                boolean added=addMessage(text,"remote:"+id,dotForeground);
                if(added)render();
                result.complete(added);
            }catch(Exception ex){result.completeExceptionally(ex);}
        });
        out.put("ok",true).put("bubbleAdded",result.get(5,java.util.concurrent.TimeUnit.SECONDS));
        describe(out);
    }
    static void describe(JSONObject out)throws JSONException{
        out.put("bubbleSupported",true).put("bubbleCount",count).put("bubbleVisible",visible).put("bubbleInsideDot",dotForeground)
            .put("bubbleAt",lastAt);
    }
}
