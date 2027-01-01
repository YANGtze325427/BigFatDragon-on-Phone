package cn.dafeilong.bridge;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.net.URI;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Vault {
    private static final String ALIAS="dafeilong.phone.v1";
    private static final SecureRandom rng=new SecureRandom();
    private static String hex(byte[] bytes){
        StringBuilder s=new StringBuilder();
        for(byte b:bytes)s.append(Integer.toHexString(256+(b&255)).substring(1));
        return s.toString();
    }
    static String random(int n){byte[] bytes=new byte[n];rng.nextBytes(bytes);return hex(bytes);}
    static String sha(String text){
        try{return hex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8)));}
        catch(Exception e){throw new IllegalStateException(e);}
    }
    static String fingerprint(String secret){
        if(!secret.matches("[a-f0-9]{64}"))throw new IllegalArgumentException();
        return "DF1-"+sha(secret);
    }
    static String origin(String value){
        URI u=URI.create(value.trim());
        if(!"https".equalsIgnoreCase(u.getScheme()) || u.getHost()==null || u.getUserInfo()!=null ||
           u.getQuery()!=null || u.getFragment()!=null || !u.getPath().matches("/?") ||
           (u.getPort()!=-1 && u.getPort()!=443))throw new IllegalArgumentException();
        return "https://"+u.getHost();
    }
    private static SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return g.generateKey();
    }
    static String configure(Context c,String url,String input)throws Exception{
        var p=c.getSharedPreferences("device",0);
        Cipher f=Cipher.getInstance("AES/GCM/NoPadding");
        if(input.isEmpty()){
            if(!url.equals(p.getString("origin","")))throw new IllegalArgumentException();
            f.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(p.getString("iv",""),2)));
            f.updateAAD(url.getBytes(UTF_8));
            return new String(f.doFinal(Base64.decode(p.getString("value",""),2)),UTF_8);
        }
        if(!input.matches("[a-f0-9]{64}"))throw new IllegalArgumentException();
        f.init(Cipher.ENCRYPT_MODE,key());f.updateAAD(url.getBytes(UTF_8));
        p.edit().putString("origin",url).putString("iv",Base64.encodeToString(f.getIV(),2))
            .putString("value",Base64.encodeToString(f.doFinal(input.getBytes(UTF_8)),2)).apply();
        return input;
    }
}
