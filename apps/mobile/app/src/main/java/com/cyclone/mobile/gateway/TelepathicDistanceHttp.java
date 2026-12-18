package com.cyclone.mobile.gateway;

import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.util.Set;
import javax.net.ssl.HttpsURLConnection;

/** HTTPS mailbox client. No proxy or redirect; use Android/JVM's verified system PKI. */
public final class TelepathicDistanceHttp {
    private static final Set<String> HANDSHAKE=Set.of("join","pc-proof","phone-ok","pc-ok");
    private final String base, auth;
    public static final class Refused extends IOException {
        public final int status;
        Refused(int status){ super("Pairing mailbox refused request");this.status=status; }
        public boolean gone(){ return status==401 || status==404 || status==410; }
    }
    public interface Guard {
        void opened(HttpsURLConnection connection) throws IOException;
        void closed(HttpsURLConnection connection);
    }
    public TelepathicDistanceHttp(String origin,String sid,String token) throws GeneralSecurityException {
        TelepathicDistance.validateOrigin(origin);TelepathicDistance.sidRaw(sid);
        TelepathicDistance.unwire(token,32,32);
        this.base=origin+"/distance/v1/"+sid;
        this.auth="Bearer "+token;
    }
    public byte[] fetch(String name,Guard guard) throws IOException {
        int n=switch(name){
            case "run" -> 103; case "ack" -> 94; case "revoke" -> 32; default -> 2048;
        };
        return request("GET",name,null,n,guard);
    }
    public void put(String name,byte[] bytes,Guard guard) throws IOException {
        boolean valid=HANDSHAKE.contains(name)&&bytes.length>=28&&bytes.length<=2048;
        valid|=name.equals("run")&&bytes.length==103 || name.equals("ack")&&bytes.length==94
            || name.equals("revoke")&&bytes.length==32;
        if(!valid)throw new IOException("Unexpected mailbox message");
        request("POST",name,bytes,0,guard);
    }
    public void cancel(Guard guard) throws IOException {request("DELETE","",null,0,guard);}
    private byte[] request(String method,String name,byte[] body,int max,Guard guard) throws IOException {
        if(!name.isEmpty() && !HANDSHAKE.contains(name) && !Set.of("run","ack","revoke").contains(name))
            throw new IOException("Invalid mailbox operation");
        HttpsURLConnection c=(HttpsURLConnection)new URL(base+(name.isEmpty()?"":"/"+name)).openConnection(Proxy.NO_PROXY);
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(3500);
            c.setReadTimeout(3500);
            c.setRequestMethod(method);
            c.setUseCaches(false);
            c.setRequestProperty("Authorization",auth);
            c.setRequestProperty("Connection","close");
            if(body!=null){
                c.setDoOutput(true);c.setFixedLengthStreamingMode(body.length);
                c.setRequestProperty("Content-Type","application/octet-stream");
            }
            if(guard!=null)guard.opened(c); // throw before any socket opens if revoked/cancelled
            if (body!=null)try(java.io.OutputStream out=c.getOutputStream()){out.write(body);}
            int status=c.getResponseCode();
            if(!method.equals("GET")){
                if(status==202 || method.equals("DELETE")&&status==204)return null;
                throw new Refused(status);
            }
            if(status==204)return null;
            if(status!=200)throw new Refused(status);
            int length=c.getContentLength();
            if(length<1 || length>max || (max!=2048 && length!=max)
                || (max==2048 && length<28) || !"application/octet-stream".equals(c.getContentType()))
                throw new IOException("Invalid mailbox frame");
            try(InputStream in=c.getInputStream()){
                byte[] result=in.readNBytes(length+1);
                if(result.length!=length)throw new IOException("Invalid mailbox frame");
                return result;
            }
        }finally{
            c.disconnect();
            if(guard!=null)guard.closed(c);
        }
    }
}

