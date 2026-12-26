package app.organicmaps.maplayer.satellite;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;

final class UsgsTileCacheDb extends SQLiteOpenHelper
{
  private static final String DB_NAME = "usgs_satellite_tiles.db";
  private static final int DB_VERSION = 2;
  private static final String TABLE_TILES = "tiles";
  private static final String COL_LAYER = "layer_id";
  private static final String COL_Z = "zoom_level";
  private static final String COL_X = "tile_column";
  private static final String COL_Y = "tile_row";
  private static final String COL_DATA = "tile_data";
  private static final String COL_FETCHED_AT = "fetched_at";

  private static final long MAX_CACHE_BYTES = 100L * 1024L * 1024L;
  private static final int EVICT_CHECK_INTERVAL = 40;

  @NonNull
  private final Context mAppContext;
  private final AtomicInteger mWriteCounter = new AtomicInteger(0);

  UsgsTileCacheDb(@NonNull Context context)
  {
    super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    mAppContext = context.getApplicationContext();
  }

  @Override
  public void onCreate(@NonNull SQLiteDatabase db)
  {
    db.execSQL("CREATE TABLE " + TABLE_TILES + " ("
               + COL_LAYER + " TEXT NOT NULL, "
               + COL_Z + " INTEGER NOT NULL, "
               + COL_X + " INTEGER NOT NULL, "
               + COL_Y + " INTEGER NOT NULL, "
               + COL_DATA + " BLOB NOT NULL, "
               + COL_FETCHED_AT + " INTEGER NOT NULL, "
               + "PRIMARY KEY (" + COL_LAYER + ", " + COL_Z + ", " + COL_X + ", " + COL_Y + "))");
    db.execSQL("CREATE INDEX idx_tiles_fetched_at ON " + TABLE_TILES + "(" + COL_FETCHED_AT + ")");
  }

  @Override
  public void onUpgrade(@NonNull SQLiteDatabase db, int oldVersion, int newVersion)
  {
    db.execSQL("DROP TABLE IF EXISTS " + TABLE_TILES);
    onCreate(db);
  }

  @Nullable
  synchronized byte[] getTile(@NonNull String layerId, int z, int x, int y)
  {
    Cursor cursor = null;
    try
    {
      SQLiteDatabase db = getReadableDatabase();
      cursor = db.query(TABLE_TILES, new String[] { COL_DATA },
                        COL_LAYER + "=? AND " + COL_Z + "=? AND " + COL_X + "=? AND " + COL_Y + "=?",
                        new String[] { layerId, String.valueOf(z), String.valueOf(x), String.valueOf(y) },
                        null, null, null, "1");
      if (cursor != null && cursor.moveToFirst())
        return cursor.getBlob(0);
    }
    catch (SQLiteException ignored)
    {
      // Treat cache read errors as cache misses.
    }
    finally
    {
      if (cursor != null)
        cursor.close();
    }
    return null;
  }

  synchronized void putTile(@NonNull String layerId, int z, int x, int y, @NonNull byte[] data)
  {
    try
    {
      SQLiteDatabase db = getWritableDatabase();
      ContentValues cv = new ContentValues();
      cv.put(COL_LAYER, layerId);
      cv.put(COL_Z, z);
      cv.put(COL_X, x);
      cv.put(COL_Y, y);
      cv.put(COL_DATA, data);
      cv.put(COL_FETCHED_AT, System.currentTimeMillis());
      db.insertWithOnConflict(TABLE_TILES, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
      if (mWriteCounter.incrementAndGet() >= EVICT_CHECK_INTERVAL)
      {
        mWriteCounter.set(0);
        evictIfOverCap(db);
      }
    }
    catch (SQLiteException ignored)
    {
      // Ignore transient disk write failures.
    }
  }

  long getCacheSizeBytes()
  {
    File dbFile = mAppContext.getDatabasePath(DB_NAME);
    return (dbFile != null && dbFile.exists()) ? dbFile.length() : 0L;
  }

  synchronized void clearCache()
  {
    try
    {
      SQLiteDatabase db = getWritableDatabase();
      db.delete(TABLE_TILES, null, null);
      db.execSQL("VACUUM");
    }
    catch (SQLiteException ignored)
    {
      // Ignore cleanup errors.
    }
  }

  private void evictIfOverCap(@NonNull SQLiteDatabase db)
  {
    if (getCacheSizeBytes() <= MAX_CACHE_BYTES)
      return;

    long totalRows = 0L;
    Cursor countCursor = null;
    try
    {
      countCursor = db.rawQuery("SELECT COUNT(*) FROM " + TABLE_TILES, null);
      if (countCursor != null && countCursor.moveToFirst())
        totalRows = countCursor.getLong(0);
    }
    finally
    {
      if (countCursor != null)
        countCursor.close();
    }
    if (totalRows <= 0L)
      return;

    long deleteCount = Math.max(1L, Math.round(totalRows * 0.15));
    db.execSQL("DELETE FROM " + TABLE_TILES + " WHERE rowid IN (SELECT rowid FROM " + TABLE_TILES
               + " ORDER BY " + COL_FETCHED_AT + " ASC LIMIT " + deleteCount + ")");
  }
}
