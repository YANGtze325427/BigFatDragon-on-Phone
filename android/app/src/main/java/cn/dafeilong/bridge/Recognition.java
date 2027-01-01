package cn.dafeilong.bridge;

import android.graphics.BitmapFactory;
import android.util.Base64;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import org.json.*;

final class Recognition {
    static void read(String image,JSONObject out){
        try{
            byte[] jpg=Base64.decode(image,Base64.DEFAULT);
            var pixels=BitmapFactory.decodeByteArray(jpg,0,jpg.length);
            if(pixels==null)throw new IllegalArgumentException();
            try(var reader=TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build())){
                var text=Tasks.await(reader.process(InputImage.fromBitmap(pixels,0)));
                var lines=new JSONArray();
                for(var block:text.getTextBlocks())for(var line:block.getLines()){
                    var b=line.getBoundingBox();
                    if(b!=null)lines.put(new JSONObject().put("text",line.getText()).put("bounds",
                        new JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom)));
                }
                out.put("ocr",lines);
            }finally{pixels.recycle();}
        }catch(Exception e){
            android.util.Log.w("DafeilongBridge","OCR failed",e);
            try{out.put("ocrError",e.getClass().getSimpleName());}catch(JSONException impossible){throw new AssertionError(impossible);}
        }
    }
}
