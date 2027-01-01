package cn.dafeilong.practice;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.graphics.Color;
import android.widget.*;
import android.view.*;

// Offline acceptance application. No permissions, storage or IPC back to the bridge.
public final class Board extends Activity {
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String text,int size){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(size);t.setTextColor(0xff163635);
        t.setPadding(dp(12),dp(10),dp(12),dp(10));return t;
    }
    private void showBoard(){
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(0xffeff6f2);
        LinearLayout col=new LinearLayout(this);col.setOrientation(LinearLayout.VERTICAL);
        col.setFocusableInTouchMode(true);col.setPadding(dp(24),dp(54),dp(24),dp(54));
        scroll.addView(col);
        col.addView(label("大肥龙验收板",26));
        col.addView(label("本页离线运行，不保存输入内容",15));
        EditText field=new EditText(this);field.setSingleLine();field.setHint("输入验收文字");
        field.setContentDescription("验收输入框");field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setTextSize(20);field.setBackgroundColor(Color.WHITE);field.setPadding(dp(16),dp(14),dp(16),dp(14));
        col.addView(field);
        Button confirm=new Button(this);confirm.setText("确认文字");col.addView(confirm);
        TextView message=label("等待确认",20);col.addView(message);
        TextView pad=new TextView(this){
            private int fingers;
            private float start,travel;
            @Override public boolean onTouchEvent(MotionEvent event){
                if(event.getActionMasked()==MotionEvent.ACTION_DOWN){
                    fingers=0;start=event.getX();travel=0;getParent().requestDisallowInterceptTouchEvent(true);
                }
                fingers=Math.max(fingers,event.getPointerCount());
                travel=Math.max(travel,Math.abs(start-event.getX()));
                if(event.getActionMasked()==MotionEvent.ACTION_UP){
                    long elapsed=event.getEventTime()-event.getDownTime();
                    setText("手势 "+fingers+" 指 · "+elapsed+" ms · 横移 "+(int)travel+" px");
                    performClick();
                }
                return true;
            }
            @Override public boolean performClick(){super.performClick();return true;}
        };
        pad.setText("手势测试区");pad.setGravity(Gravity.CENTER);pad.setTextSize(16);pad.setTextColor(0xff163635);
        pad.setBackgroundColor(0xffd4e5f2);
        col.addView(pad,new LinearLayout.LayoutParams(-1,dp(94)));
        for(int n=1;n<=18;n++)col.addView(label("向上滑动   /   "+n,18));
        TextView end=label("等待上方输入",21);end.setBackgroundColor(0xffb5ebcb);col.addView(end);
        Button dense=new Button(this);dense.setText("色板与混合表单");col.addView(dense);
        dense.setOnClickListener(v->startActivity(new Intent(this,Dense.class)));
        confirm.setOnClickListener(v->{
            String text=field.getText().toString();
            message.setText(getString(R.string.confirm,text));end.setText(getString(R.string.done,text));
            field.clearFocus();
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(field.getWindowToken(),0);
        });
        setContentView(scroll);col.requestFocus();
    }
    @Override public void onCreate(Bundle state){super.onCreate(state);showBoard();}
    @Override public void onNewIntent(Intent intent){super.onNewIntent(intent);showBoard();}
}
