package com.cyclone.mobile.gateway;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** Private one-use owner-decision ledger; stores only binding hashes, never keys.
 * The trusted controller supplies a live trust check under its revoke/enroll lock.
 * No global setting can manufacture consent. Not exposed as a network endpoint.
 */
final class TelepathicApprovalStore extends SQLiteOpenHelper {
    TelepathicApprovalStore(Context c) {
        super(c.getApplicationContext(), "telepathic-approval-v1.db",null,1);
    }
    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE decision (binding TEXT PRIMARY KEY, trust_id TEXT NOT NULL, epoch INTEGER NOT NULL, expiry INTEGER NOT NULL, decided INTEGER NOT NULL, consumed INTEGER NOT NULL DEFAULT 0)");
    }
    @Override public void onUpgrade(SQLiteDatabase d,int old,int next){throw new IllegalStateException("unknown approval migration");}
    private static String hex(byte[] binding){
        if(binding.length!=32)throw new IllegalArgumentException("Invalid binding");
        StringBuilder out=new StringBuilder(64);
        for(byte v:binding){out.append(Character.forDigit((v&255)>>>4,16));out.append(Character.forDigit(v&15,16));}
        return out.toString();
    }
    void recordOwnerDecision(byte[] binding,String trustId,long epoch,long expiresAt,long now,boolean allow){
        if(trustId==null || trustId.isBlank() || trustId.length()>128 || epoch<1 || now<0 || expiresAt<=now || expiresAt-now>120)
            throw new IllegalArgumentException("Invalid decision");
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{
            db.delete("decision","expiry<=?",new String[]{Long.toString(now)});
            ContentValues row=new ContentValues();
            row.put("binding",hex(binding));row.put("trust_id",trustId);row.put("epoch",epoch);
            row.put("expiry",expiresAt);row.put("decided",allow?1:0);
            db.insertOrThrow("decision",null,row);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    boolean compareAndConsume(byte[] binding,String trustId,long epoch,long expiresAt,long now,
            java.util.function.BooleanSupplier trustStillActiveUnderLock){
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try {
            if(now<0 || expiresAt<=now || expiresAt-now>120 || !trustStillActiveUnderLock.getAsBoolean())return false;
            ContentValues update=new ContentValues();update.put("consumed",1);
            int matched=db.update("decision",update,"binding=? AND trust_id=? AND epoch=? AND expiry=? AND decided=1 AND consumed=0",
                 new String[]{hex(binding),trustId,Long.toString(epoch),Long.toString(expiresAt)});
            db.setTransactionSuccessful();return matched==1;
        }finally{db.endTransaction();}
    }
    void revokeLocal(String trustId){
        getWritableDatabase().delete("decision","trust_id=?",new String[]{trustId});
    }
}
