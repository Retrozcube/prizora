package com.retrozcube.prizora;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Hands the downloaded update APK to Android's installer -- and nothing else.
 *
 * There is no AndroidX in this app (javac against android.jar only), so this
 * is the smallest possible stand-in for FileProvider: one fixed URI,
 * content://com.retrozcube.prizora.updates/Prizora.apk, always backed by one
 * fixed file in the app's private storage. The URI path is never turned into a
 * filesystem path, so there is no traversal to guard against -- any other
 * URI, any write mode, and any insert/update/delete is simply refused.
 *
 * The manifest declares it exported=false with grantUriPermissions=true, so
 * the only other app that can ever read it is the installer, and only for
 * the one install intent that carries FLAG_GRANT_READ_URI_PERMISSION.
 */
public class UpdateProvider extends ContentProvider {

    static final String AUTHORITY = "com.retrozcube.prizora.updates";
    static final String FILE_NAME = "Prizora.apk";
    static final String MIME = "application/vnd.android.package-archive";
    static final Uri UPDATE_URI =
            Uri.parse("content://" + AUTHORITY + "/" + FILE_NAME);

    /** The one file this provider serves. MainActivity downloads into it. */
    static File updateFile(Context context) {
        return new File(new File(context.getFilesDir(), "updates"), FILE_NAME);
    }

    private static boolean isUpdateUri(Uri uri) {
        return uri != null
                && AUTHORITY.equals(uri.getAuthority())
                && ("/" + FILE_NAME).equals(uri.getPath());
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        if (!isUpdateUri(uri) || !"r".equals(mode) || getContext() == null) {
            throw new FileNotFoundException("No such file");
        }
        File file = updateFile(getContext());
        if (!file.isFile()) {
            throw new FileNotFoundException("No update downloaded");
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return isUpdateUri(uri) ? MIME : null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        if (!isUpdateUri(uri) || getContext() == null) {
            return null;
        }
        // The installer asks for the display name and size; answer those two
        // and ignore whatever else was projected.
        File file = updateFile(getContext());
        MatrixCursor cursor = new MatrixCursor(
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        cursor.addRow(new Object[]{FILE_NAME, file.isFile() ? file.length() : 0L});
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only");
    }
}
