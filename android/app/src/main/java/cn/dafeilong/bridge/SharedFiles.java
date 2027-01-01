package cn.dafeilong.bridge;

import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// Android shared volumes, persisted tree grants and an isolated test exchange.
final class SharedFiles {
    static boolean granted(){
        try{return Environment.isExternalStorageManager();}
        catch(IndexOutOfBoundsException|SecurityException e){return false;} // No primary volume available
    }
    static File sharedRoot(Context c,String volume)throws Touch.Refusal{
        if(!granted())throw new Touch.Refusal("ALL_FILES_PERMISSION_REQUIRED");
        if(volume.isEmpty()||volume.equals("primary"))return Environment.getExternalStorageDirectory();
        for(var v:c.getSystemService(StorageManager.class).getStorageVolumes()){
            if(volume.equals(v.getUuid())&&v.getDirectory()!=null)return v.getDirectory();
        }
        throw new Touch.Refusal("VOLUME_UNAVAILABLE");
    }
    static void describe(Context c,JSONObject out)throws JSONException{
        var volumes=new JSONArray();
        if(granted())for(var v:c.getSystemService(StorageManager.class).getStorageVolumes()){
            if(v.getDirectory()!=null&&(v.isPrimary()||v.getUuid()!=null))volumes.put(v.isPrimary()?"primary":v.getUuid());
        }
        out.put("allFiles",granted()).put("volumes",volumes);
    }
    static void release(Context c,Uri uri){
        var cr=c.getContentResolver();
        for(var grant:cr.getPersistedUriPermissions())if(uri.equals(grant.getUri())){
            int flags=(grant.isReadPermission()?Intent.FLAG_GRANT_READ_URI_PERMISSION:0)|
                (grant.isWritePermission()?Intent.FLAG_GRANT_WRITE_URI_PERMISSION:0);
            cr.releasePersistableUriPermission(uri,flags);
        }
    }
    private static String[] parts(String name)throws Touch.Refusal{
        if(name.isEmpty())return new String[0];
        String[] result=name.split("/",-1);
        for(String part:result)if(part.isEmpty()||part.equals(".")||part.equals("..")||part.indexOf(0)>=0)
            throw new Touch.Refusal("INVALID_PATH");
        return result;
    }
    private static Map<String,Uri> children(ContentResolver cr,Uri folder,JSONArray listing)throws Exception{
        var tree=DocumentsContract.buildChildDocumentsUriUsingTree(folder,DocumentsContract.getDocumentId(folder));
        Map<String,Uri> result=new LinkedHashMap<>();
        String[] fields={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE};
        try(var rows=cr.query(tree,fields,null,null,null)){
            if(rows==null)throw new IOException("Directory unavailable");
            while(rows.moveToNext()){
                String name=rows.getString(1);
                result.put(name,DocumentsContract.buildDocumentUriUsingTree(folder,rows.getString(0)));
                if(listing!=null)listing.put(new JSONObject().put("name",name).put("directory",Document.MIME_TYPE_DIR.equals(rows.getString(2)))
                    .put("bytes",rows.getLong(3)));
            }
        }
        return result;
    }
    private static void read(InputStream source,JSONObject q,JSONObject out)throws Exception{
        if(source==null)throw new FileNotFoundException();
        try(InputStream in=source;var data=new ByteArrayOutputStream()){
            long skip=q.optLong("offset",0);
            while(skip>0){
                long n=in.skip(skip);
                if(n==0){if(in.read()<0)break;n=1;}
                skip-=n;
            }
            long remaining=q.optLong("length",Long.MAX_VALUE);
            byte[] buf=new byte[32768];
            while(remaining>0){
                int n=in.read(buf,0,(int)Math.min(remaining,buf.length));
                if(n<0)break;
                data.write(buf,0,n);remaining-=n;
            }
            out.put("bytes",data.size());
            if(q.optBoolean("binary"))out.put("base64",Base64.encodeToString(data.toByteArray(),Base64.NO_WRAP));
            else out.put("text",data.toString("UTF-8"));
        }
    }
    private static void write(OutputStream sink,byte[] bytes,JSONObject out)throws Exception{
        if(sink==null)throw new IOException();
        try(OutputStream stream=sink){
            stream.write(bytes);out.put("bytes",bytes.length);
        }
    }
    static void execute(Context context,JSONObject q,JSONObject out)throws Exception{
        String action=q.optString("action","list"),path=q.optString("path","");
        String[] route=parts(path);
        if(route.length==0&&!action.equals("list"))throw new Touch.Refusal("INVALID_PATH");
        byte[] bytes=null;
        if(action.equals("write")){
            bytes=q.has("base64")?Base64.decode(q.getString("base64"),Base64.DEFAULT)
                :q.getString("text").getBytes(StandardCharsets.UTF_8);
        }
        String tree=context.getSharedPreferences("files",0).getString("tree","");
        JSONArray entries=action.equals("list")?new JSONArray():null;
        String storage=q.optBoolean("local")?"exchange":q.optString("storage","");
        if(storage.isEmpty())storage=granted()?"shared":tree.isEmpty()?"exchange":"tree";
        if(!Set.of("tree","shared","exchange").contains(storage))throw new Touch.Refusal("INVALID_STORAGE");
        if(storage.equals("tree")&&tree.isEmpty())throw new Touch.Refusal("TREE_REQUIRED");
        if(!storage.equals("tree")){
            boolean shared=storage.equals("shared");
            File root=shared?sharedRoot(context,q.optString("volume","")):new File(context.getFilesDir(),"exchange");
            if(!root.isDirectory()&&(shared||!root.mkdir()))throw new IOException();
            File file=root;
            for(String segment:route)file=new File(file,segment);
            if(!file.getCanonicalFile().toPath().startsWith(root.getCanonicalFile().toPath()))throw new Touch.Refusal("INVALID_PATH");
            switch(action){
                case "list" -> {
                    var list=file.listFiles();
                    if(list==null)throw new FileNotFoundException();
                    for(File f:list)entries.put(new JSONObject().put("name",f.getName()).put("directory",f.isDirectory()).put("bytes",f.length()));
                }
                case "read" -> read(new FileInputStream(file),q,out);
                case "write" -> write(new FileOutputStream(file,q.optBoolean("append")),bytes,out);
                case "mkdir" -> {if(!file.isDirectory()&&!file.mkdir())throw new IOException();}
                case "delete" -> {if(!file.delete())throw new IOException();}
                default -> throw new Touch.Refusal("BAD_ARGUMENT");
            }
            out.put("storage",storage);
        }else{
            var cr=context.getContentResolver();
            Uri grant=Uri.parse(tree);
            Uri doc=DocumentsContract.buildDocumentUriUsingTree(grant,DocumentsContract.getTreeDocumentId(grant));
            for(int i=0;i<route.length;i++){
                Uri next=children(cr,doc,null).get(route[i]);
                if(next==null&&i==route.length-1&&(action.equals("write")||action.equals("mkdir")))
                    next=DocumentsContract.createDocument(cr,doc,action.equals("mkdir")?Document.MIME_TYPE_DIR:
                        q.optString("mime",q.has("base64")?"application/octet-stream":"text/plain"),route[i]);
                if(next==null)throw new FileNotFoundException();
                doc=next;
            }
            switch(action){
                case "list" -> children(cr,doc,entries);
                case "read" -> read(cr.openInputStream(doc),q,out);
                case "write" -> write(cr.openOutputStream(doc,q.optBoolean("append")?"wa":"wt"),bytes,out);
                case "mkdir" -> {if(!Document.MIME_TYPE_DIR.equals(cr.getType(doc)))throw new IOException();}
                case "delete" -> {if(!DocumentsContract.deleteDocument(cr,doc))throw new IOException();}
                default -> throw new Touch.Refusal("BAD_ARGUMENT");
            }
            out.put("storage","user_tree");
        }
        if(entries!=null)out.put("entries",entries);
        out.put("ok",true).put("feedback","files_"+action);
    }
}
