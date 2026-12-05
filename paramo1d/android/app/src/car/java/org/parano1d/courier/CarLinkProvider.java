package org.parano1d.courier;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import androidx.car.app.connection.CarConnection;

/**
 * Starts with the app (no data, nothing exported) and keeps VoiceControls.carProjected true only while the phone is
 * projecting to Android Auto, so message text is put in a notification only for the car screen.
 */
public final class CarLinkProvider extends ContentProvider {
    @Override public boolean onCreate() {
        new Handler(Looper.getMainLooper()).post(() -> {
            try { new CarConnection(getContext()).getType().observeForever(type -> VoiceControls.carProjected = type != null && type == CarConnection.CONNECTION_TYPE_PROJECTION); }
            catch (RuntimeException unavailable) { VoiceControls.carProjected = false; }
        });
        return true;
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
