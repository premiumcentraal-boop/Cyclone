package com.cyclone.mobile.gateway;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

/** Fixed summary/ack routes only. Caller acquires current consent and exact pairing
 * gate before each call. Normal platform PKI and hostname verifier remain required.
 */
final class TelepathicHttpsSender {
    private final URI endpoint;
    private final String phoneAuth;
    private final SSLSocketFactory sockets;
    TelepathicHttpsSender(String approvedEndpoint,String approvedPhoneToken){
        this(approvedEndpoint,approvedPhoneToken,null);
    }
    TelepathicHttpsSender(String approvedEndpoint,String approvedPhoneToken,SSLSocketFactory fixtureSockets) {
        URI u=URI.create(approvedEndpoint);
        if(!"https".equals(u.getScheme())||u.getHost()==null||u.getRawUserInfo()!=null||
            !(u.getRawPath().isEmpty()||u.getRawPath().equals("/"))||u.getRawQuery()!=null||u.getRawFragment()!=null||
            !approvedPhoneToken.matches("[a-zA-Z0-9_-]{32,100}"))
            throw new IllegalArgumentException("Invalid approved summary relay");
        this.endpoint=u;
        this.phoneAuth="Bearer "+approvedPhoneToken;
        this.sockets=fixtureSockets;
    }
    private HttpsURLConnection connect(String path) throws IOException {
        var url=endpoint.resolve(path).toURL();
        HttpsURLConnection c=(HttpsURLConnection)url.openConnection(java.net.Proxy.NO_PROXY);
        if(sockets!=null)c.setSSLSocketFactory(sockets);
        c.setConnectTimeout(3500);c.setReadTimeout(3500);c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Authorization",phoneAuth);
        c.setUseCaches(false);
        return c;
    }
    void submit(byte[] envelope) throws IOException {
        if(envelope.length!=103)throw new IllegalArgumentException("Invalid summary length");
        HttpsURLConnection c=connect("/run");
        try{
            c.setRequestMethod("POST");c.setDoOutput(true);c.setFixedLengthStreamingMode(envelope.length);
            c.setRequestProperty("Content-Type","application/octet-stream");
            try(var out=c.getOutputStream()){out.write(envelope);}
            if(c.getResponseCode()!=202)throw new IOException("Summary relay did not accept packet");
        }finally{c.disconnect();}
    }
    byte[] pollAck() throws IOException {
        HttpsURLConnection c=connect("/ack");
        try{
            int code=c.getResponseCode();
            if(code==204)return null;
            if(code!=200||c.getContentLengthLong()!=94)throw new IOException("Invalid acknowledgment response");
            byte[] data=new byte[94];
            try(InputStream in=c.getInputStream()){
                int pos=0,n;
                while(pos<data.length&&(n=in.read(data,pos,data.length-pos))>0)pos+=n;
                if(pos!=data.length||in.read()!=-1)throw new IOException("Truncated or oversized acknowledgment");
            }
            return data;
        }finally{c.disconnect();}
    }
}
