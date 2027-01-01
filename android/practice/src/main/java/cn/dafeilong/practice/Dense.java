package cn.dafeilong.practice;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.widget.*;

// A real 40 × 48 colour picker with a deep view hierarchy and a mixed form.
public final class Dense extends Activity {
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        LinearLayout column=new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setOnApplyWindowInsetsListener((v,i)->{
            var bars=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(24,bars.top+12,24,bars.bottom+12);return i;
        });
        TextView selected=new TextView(this);
        selected.setTextSize(20);selected.setText("色板 · 1920 色");column.addView(selected);
        EditText name=new EditText(this);name.setHint("色卡名称");name.setSingleLine();column.addView(name);
        CheckBox mixed=new CheckBox(this);mixed.setText("显示测试密码框");column.addView(mixed);
        EditText secret=new EditText(this);secret.setHint("测试密码框");
        secret.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        secret.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);column.addView(secret);
        secret.setVisibility(View.GONE);
        mixed.setOnCheckedChangeListener((box,checked)->secret.setVisibility(checked?View.VISIBLE:View.GONE));
        Button save=new Button(this);save.setText("确认色卡");column.addView(save);
        save.setOnClickListener(v->selected.setText("色卡已确认 "+name.getText()));
        FrameLayout level=new FrameLayout(this);
        column.addView(level,new LinearLayout.LayoutParams(-1,0,1));
        for(int n=0;n<60;n++){
            FrameLayout next=new FrameLayout(this);
            next.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            level.addView(next,new FrameLayout.LayoutParams(-1,-1));level=next;
        }
        ViewGroup grid=new ViewGroup(this){
            @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
                for(int i=0;i<getChildCount();i++){
                    int x=i%40,y=i/40;
                    getChildAt(i).layout(x*getWidth()/40,y*getHeight()/48,(x+1)*getWidth()/40,(y+1)*getHeight()/48);
                }
            }
        };
        for(int i=0;i<1920;i++){
            View cell=new View(this);
            int color=Color.HSVToColor(new float[]{(i%40)*9f,0.75f,1f-(i/40)/64f});
            String code=String.format(java.util.Locale.ROOT,"#%06X",color&0xffffff);
            cell.setBackgroundColor(color);cell.setContentDescription(code);
            cell.setOnClickListener(v->selected.setText("选中色值 "+code));
            grid.addView(cell);
        }
        level.addView(grid,new FrameLayout.LayoutParams(-1,-1));
        setContentView(column);
    }
}
