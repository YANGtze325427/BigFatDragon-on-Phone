package cn.dafeilong.bridge;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.*;
import android.os.SystemClock;
import android.telephony.TelephonyManager;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.json.*;

// Check the configured relay over cellular before touching the device's Wi-Fi switch.
final class MobileNetwork {
    static void describe(Context c,JSONObject out)throws JSONException{
        var tm=c.getSystemService(TelephonyManager.class);
        if(tm==null||!c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY_DATA))return;
        try{
            out.put("mobileDataEnabled",tm.isDataEnabled());
            if(android.os.Build.VERSION.SDK_INT>=31)out.put("mobileDataAllowed",tm.isDataConnectionAllowed());
        }catch(SecurityException|UnsupportedOperationException|IllegalStateException ignored){}
    }
    static void checkRelay(Context c,JSONObject out)throws Exception{
        if(!out.optBoolean("mobileDataEnabled",true))throw new Touch.Refusal("MOBILE_DATA_DISABLED");
        if(!out.optBoolean("mobileDataAllowed",true))throw new Touch.Refusal("MOBILE_DATA_NOT_ALLOWED");
        var cm=c.getSystemService(ConnectivityManager.class);
        String origin=Vault.origin(c.getSharedPreferences("device",0).getString("origin",""));
        var future=new CompletableFuture<Network>();
        var callback=new ConnectivityManager.NetworkCallback(){
            @Override public void onAvailable(Network n){future.complete(n);}
            @Override public void onUnavailable(){future.complete(null);}
        };
        var request=new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build();
        long start=SystemClock.elapsedRealtime();
        cm.requestNetwork(request,callback,3600);
        try{
            Network network=future.get(4000,TimeUnit.MILLISECONDS);
            var caps=network==null?null:cm.getNetworkCapabilities(network);
            if(caps==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    ||caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                throw new Touch.Refusal("MOBILE_NETWORK_UNAVAILABLE");
            HttpURLConnection conn=(HttpURLConnection)network.openConnection(new URL(origin+"/health"));
            try{
                conn.setInstanceFollowRedirects(false);conn.setUseCaches(false);
                conn.setConnectTimeout(2400);conn.setReadTimeout(1800);
                if(conn.getResponseCode()!=200)throw new Touch.Refusal("MOBILE_RELAY_UNREACHABLE");
                try(var in=conn.getInputStream()){
                    var bytes=new java.io.ByteArrayOutputStream();
                    byte[] buf=new byte[1024];
                    for(int n;(n=in.read(buf))!=-1;)bytes.write(buf,0,n);
                    var health=new JSONObject(bytes.toString("UTF-8"));
                    if(!health.optBoolean("ready")||!"dafeilong".equals(health.optString("service")))
                        throw new Touch.Refusal("MOBILE_RELAY_UNREACHABLE");
                }
            }finally{conn.disconnect();}
            out.put("mobileRelayReachable",true).put("mobileProbeMs",SystemClock.elapsedRealtime()-start);
        }catch(TimeoutException ex){throw new Touch.Refusal("MOBILE_NETWORK_UNAVAILABLE");}
        catch(java.io.IOException|JSONException ex){throw new Touch.Refusal("MOBILE_RELAY_UNREACHABLE");}
        finally{
            try{cm.unregisterNetworkCallback(callback);}catch(IllegalArgumentException ignored){}
        }
    }
}
