package com.example.fingerprintfx;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * Bridge that lets the injected SystemUI process write diagnostics into the
 * settings app's own preferences.
 *
 * XposedModule.getRemotePreferences() is a one-way channel: OxygenApplication
 * syncs app preferences into it, but edits made inside SystemUI never travel
 * back. That is why the self-check panel was always empty. A content provider
 * call runs in the app process, so the text lands where the settings UI reads.
 */
public class DiagProvider extends ContentProvider {

    static final String AUTHORITY = "com.example.fingerprintfx.diag";
    static final String METHOD_SET = "set";
    static final String ARG_TEXT = "text";
    /** Explicit broadcast action used by SystemUI to push the ring buffer back. */
    static final String ACTION_DIAG = "com.example.fingerprintfx.DIAG";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle result = new Bundle();
        if (!METHOD_SET.equals(method) || extras == null || getContext() == null) {
            result.putBoolean("ok", false);
            return result;
        }
        String text = extras.getString(ARG_TEXT, "");
        try {
            getContext().getSharedPreferences("fingerprint_fx",
                    android.content.Context.MODE_PRIVATE)
                    .edit().putString("lockscreen_diag", text).commit();
            result.putBoolean("ok", true);
        } catch (Throwable error) {
            result.putBoolean("ok", false);
        }
        return result;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection,
                                String[] selectionArgs) { return 0; }
}
