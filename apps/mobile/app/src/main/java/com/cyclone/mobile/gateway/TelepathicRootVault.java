package com.cyclone.mobile.gateway;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Keystore wrapping only. Must be called under the trust manager monitor. */
final class TelepathicRootVault {
    private static KeyStore store() throws GeneralSecurityException, IOException {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);return ks;
    }
    private static String alias(String trustId) throws GeneralSecurityException {
        if(trustId==null || !trustId.matches("[A-Za-z0-9_-]{1,128}"))throw new GeneralSecurityException("invalid trust ID");
        return "telepathic.sync.v1."+trustId;
    }
    private static AtomicFile file(Context c,String alias) {
        File dir=new File(c.getNoBackupFilesDir(),"telepathic.sync.v1");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IllegalStateException("private outbox directory unavailable");
        return new AtomicFile(new File(dir,alias));
    }
    private static byte[] aad(String alias,long epoch,byte[] binding) throws GeneralSecurityException {
        if(epoch<1||binding.length!=32)throw new GeneralSecurityException("invalid pair binding");
        byte[] name=alias.getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(name.length+40).put(name).putLong(epoch).put(binding).array();
    }
    static void protect(Context c,String trustId,long epoch,byte[] binding,byte[] root) throws GeneralSecurityException, IOException {
        if(root.length!=32)throw new GeneralSecurityException("invalid root");
        String alias=alias(trustId);KeyStore ks=store();
        if(!ks.containsAlias(alias)){
            KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());gen.generateKey();
        }
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,ks.getKey(alias,null));cipher.updateAAD(aad(alias,epoch,binding));
        byte[] iv=cipher.getIV(),wrapped=cipher.doFinal(root);
        if(iv.length!=12 || wrapped.length!=48)throw new GeneralSecurityException("unexpected wrapping output");
        AtomicFile target=file(c,alias);FileOutputStream stream=target.startWrite();
        try{
            stream.write(ByteBuffer.allocate(100).putLong(epoch).put(binding).put(iv).put(wrapped).array());
            stream.getFD().sync();target.finishWrite(stream);
        }catch(IOException|RuntimeException error){target.failWrite(stream);throw error;}
    }
    static byte[] open(Context c,String trustId,long epoch,byte[] binding) throws GeneralSecurityException, IOException {
        String alias=alias(trustId);
        AtomicFile f=file(c,alias);
        byte[] data;
        try(java.io.FileInputStream in=f.openRead()) {
            data=new byte[100];
            int pos=0,n;
            while(pos<data.length && (n=in.read(data,pos,data.length-pos))>0)pos+=n;
            if(pos!=data.length || in.read()!=-1)throw new GeneralSecurityException("invalid wrapped root");
        }
        ByteBuffer b=ByteBuffer.wrap(data);
        byte[] old=new byte[32],iv=new byte[12],wrapped=new byte[48];
        long oldEpoch=b.getLong();b.get(old).get(iv).get(wrapped);
        if(oldEpoch!=epoch||!MessageDigest.isEqual(old,binding))throw new GeneralSecurityException("stale protected root");
        Key key=store().getKey(alias,null);
        if(key==null)throw new GeneralSecurityException("protected key absent");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,iv));cipher.updateAAD(aad(alias,epoch,binding));
        return cipher.doFinal(wrapped);
    }
    static byte[] currentBinding(Context c,String trustId,long epoch) throws GeneralSecurityException,IOException{
        AtomicFile f=file(c,alias(trustId));
        byte[] head=new byte[40];
        try(java.io.DataInputStream in=new java.io.DataInputStream(f.openRead())){in.readFully(head);}
        ByteBuffer b=ByteBuffer.wrap(head);
        if(b.getLong()!=epoch)throw new GeneralSecurityException("stale epoch");
        byte[] binding=new byte[32];b.get(binding);return binding;
    }
    private static byte[] configAad(String alias,long epoch,byte[] binding) throws GeneralSecurityException{
        byte[] header=aad(alias,epoch,binding);
        return ByteBuffer.allocate(header.length+1).put(header).put((byte)2).array();
    }
    static void saveRelay(Context c,String trustId,long epoch,byte[] binding,byte[] json) throws IOException,GeneralSecurityException{
        String a=alias(trustId);Key key=store().getKey(a,null);
        if(key==null||json.length>768||!MessageDigest.isEqual(binding,currentBinding(c,trustId,epoch)))
            throw new GeneralSecurityException("approved key missing or invalid config");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key);cipher.updateAAD(configAad(a,epoch,binding));
        byte[] iv=cipher.getIV(),wrapped=cipher.doFinal(json);
        if(iv.length!=12)throw new GeneralSecurityException("invalid relay wrapping");
        AtomicFile f=file(c,a+".relay");
        if(f.getBaseFile().exists())throw new GeneralSecurityException("disable and re-pair before changing relay");
        FileOutputStream stream=f.startWrite();
        try {stream.write(iv);stream.write(wrapped);stream.getFD().sync();f.finishWrite(stream);}
        catch(IOException|RuntimeException e){f.failWrite(stream);throw e;}
    }
    static byte[] loadRelay(Context c,String trustId,long epoch,byte[] binding) throws IOException,GeneralSecurityException{
        String a=alias(trustId);Key key=store().getKey(a,null);
        if(key==null)throw new GeneralSecurityException("approved key missing");
        byte[] data;
        try(java.io.FileInputStream in=file(c,a+".relay").openRead()){
            data=in.readNBytes(797);
            if(data.length<28||data.length>796)throw new GeneralSecurityException("bad relay storage");
        }
        byte[] iv=java.util.Arrays.copyOfRange(data,0,12);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,iv));cipher.updateAAD(configAad(a,epoch,binding));
        return cipher.doFinal(data,12,data.length-12);
    }
    static void clearRelay(Context c,String trustId) throws GeneralSecurityException{file(c,alias(trustId)+".relay").delete();}
    static void retire(Context c,String trustId) throws GeneralSecurityException,IOException{
        String alias=alias(trustId);store().deleteEntry(alias);file(c,alias).delete();clearRelay(c,trustId);
    }
}
