package com.cyclone.mobile.gateway;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.security.GeneralSecurityException;
import java.util.UUID;

/**
 * An app-private, bounded sync-only outbox. Callers must acquire the enrollment lock
 * before enqueueing, sending, acknowledging or disabling this pair. Not mounted.
 */
public final class TelepathicSenderQueue extends SQLiteOpenHelper {
    private static final int CAPACITY=2048;
    public TelepathicSenderQueue(Context app) {
        super(app.getApplicationContext(), "telepathic-summary-v1.db", null, 1);
    }
    @Override public void onConfigure(SQLiteDatabase db) {
        db.execSQL("PRAGMA secure_delete=ON");
    }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE outbox (id INTEGER PRIMARY KEY AUTOINCREMENT, pair TEXT NOT NULL, epoch INTEGER NOT NULL, run TEXT NOT NULL, rev INTEGER NOT NULL, wire BLOB NOT NULL)");
        db.execSQL("CREATE TABLE cursor (pair TEXT NOT NULL, epoch INTEGER NOT NULL, run TEXT NOT NULL, rev INTEGER NOT NULL, state INTEGER NOT NULL, elapsed INTEGER NOT NULL, PRIMARY KEY(pair,epoch,run))");
        db.execSQL("CREATE TABLE revoked (pair TEXT PRIMARY KEY, floor INTEGER NOT NULL)");
    }
    @Override public void onUpgrade(SQLiteDatabase d,int old,int next) {
        throw new IllegalStateException("unknown outbox migration");
    }
    private static String[] filter(String pair,long epoch) {
        if (pair == null || !pair.matches("[a-f0-9]{64}") || epoch<1) throw new IllegalArgumentException("Invalid pair");
        return new String[]{pair,Long.toString(epoch)};
    }
    private static void requireLive(SQLiteDatabase db,String[] peer) {
        try(Cursor c=db.rawQuery("SELECT floor FROM revoked WHERE pair=? AND floor>=?",peer)) {
            if(c.moveToFirst())throw new IllegalStateException("Revoked pair");
        }
    }
    public void enqueue(String pair,long epoch,UUID run,long revision,int state,long elapsed,TelepathicSummaryWire wire)
            throws GeneralSecurityException {
        if(!wire.isFor(pair,epoch))throw new IllegalArgumentException("Pair mismatch");
        String[] peer=filter(pair,epoch), row={peer[0],peer[1],run.toString()};
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try {
            requireLive(db,peer);
            try(Cursor c=db.rawQuery("SELECT rev,state,elapsed FROM cursor WHERE pair=? AND epoch=? AND run=?",row)){
                if(c.moveToFirst() ? (revision!=c.getLong(0)+1 || c.getInt(1)!=1 || elapsed<c.getLong(2)) : revision!=1)
                    throw new IllegalArgumentException("Stale revision or invalid transition");
            }
            try(Cursor c=db.rawQuery("SELECT count(*) FROM outbox",null)){
                if(c.moveToFirst() && c.getInt(0)>=CAPACITY)throw new IllegalStateException("Summary queue full; no data was dropped");
            }
            ContentValues values=new ContentValues();
            values.put("pair",pair);values.put("epoch",epoch);values.put("run",row[2]);values.put("rev",revision);
            values.put("wire",wire.seal(run,revision,state,elapsed));db.insertOrThrow("outbox",null,values);
            values.remove("wire");values.put("state",state);values.put("elapsed",elapsed);
            if(db.insertWithOnConflict("cursor",null,values,SQLiteDatabase.CONFLICT_REPLACE)<0)
                throw new IllegalStateException("Cursor write failed");
            db.setTransactionSuccessful();
        } finally {db.endTransaction();}
    }
    public byte[] peek(String pair,long epoch) {
        SQLiteDatabase db=getReadableDatabase();String[] peer=filter(pair,epoch);
        requireLive(db,peer);
        try(Cursor c=db.rawQuery("SELECT wire FROM outbox WHERE pair=? AND epoch=? ORDER BY id LIMIT 1",peer)){
            return c.moveToFirst()?c.getBlob(0):null;
        }
    }
    public boolean acknowledge(String pair,long epoch,byte[] ack,TelepathicSummaryWire wire)
            throws GeneralSecurityException {
        if(!wire.isFor(pair,epoch))throw new IllegalArgumentException("Pair mismatch");
        SQLiteDatabase db=getWritableDatabase();String[] peer=filter(pair,epoch);db.beginTransaction();
        try {
            requireLive(db,peer);
            try(Cursor c=db.rawQuery("SELECT id,run,rev FROM outbox WHERE pair=? AND epoch=? ORDER BY id LIMIT 1",peer)){
                if(!c.moveToFirst() || !wire.acknowledges(ack,UUID.fromString(c.getString(1)),c.getLong(2)))return false;
                if(db.delete("outbox","id=?",new String[]{Long.toString(c.getLong(0))})!=1)
                    throw new IllegalStateException("ACK race");
                // Keep bounded old terminal tombstones. The Workbench's immutable
                // run/revision digest remains authoritative for even older repeats.
                db.execSQL("DELETE FROM cursor WHERE rowid IN (SELECT x.rowid FROM cursor x "
                    + "WHERE x.state<>1 AND NOT EXISTS (SELECT 1 FROM outbox o WHERE o.pair=x.pair "
                    + "AND o.epoch=x.epoch AND o.run=x.run) ORDER BY x.rowid DESC LIMIT -1 OFFSET 2048)");
                db.setTransactionSuccessful();return true;
            }
        } finally {db.endTransaction();}
    }
    public void revokeLocally(String pair,long epoch){
        SQLiteDatabase db=getWritableDatabase();String[] peer=filter(pair,epoch);db.beginTransaction();
        try{
            db.execSQL("INSERT INTO revoked(pair,floor) VALUES (?,?) ON CONFLICT(pair) DO UPDATE SET floor=max(revoked.floor,excluded.floor)", new Object[]{pair,epoch});
            db.delete("outbox","pair=? AND epoch<=?",peer);
            db.delete("cursor","pair=? AND epoch<=?",peer);
            db.setTransactionSuccessful();
        } finally {db.endTransaction();}
    }
}
