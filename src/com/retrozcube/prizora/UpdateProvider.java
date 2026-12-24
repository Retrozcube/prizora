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
import java.io.FileInputStream;
import java.nio.charset.Charset;
import java.io.FileNotFoundException;

/**
 * Hands the downloaded update APK to Android's installer, one fixed
 * backup file to the app the user picks in the share chooser (0.5.0),
 * and one fixed PDF a reply was exported to (0.11.9).
 * Nothing else, ever.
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
    static final String PDF_NAME = "document.pdf";
    static final Uri PDF_URI =
            Uri.parse("content://" + AUTHORITY + "/" + PDF_NAME);
    static final String BACKUP_NAME = "prizora-backup.json";
    static final Uri BACKUP_URI =
            Uri.parse("content://" + AUTHORITY + "/" + BACKUP_NAME);

    /** The one backup file sharing can serve. MainActivity writes it
     *  fresh for each share; the URI is fixed, like the update's. */
    static File backupFile(Context context) {
        return new File(new File(context.getFilesDir(), "share"), BACKUP_NAME);
    }

    /** The one exported PDF sharing can serve, written fresh per share.
     *  Its display name lives in a sidecar so the receiving app sees
     *  "Linux Commands.pdf", not the fixed storage name. */
    static File pdfFile(Context context) {
        return new File(new File(context.getFilesDir(), "share"), PDF_NAME);
    }

    static File pdfNameFile(Context context) {
        return new File(new File(context.getFilesDir(), "share"),
                "document-name.txt");
    }

    /** The one file this provider serves. MainActivity downloads into it. */
    static File updateFile(Context context) {
        return new File(new File(context.getFilesDir(), "updates"), FILE_NAME);
    }

    private static boolean isUpdateUri(Uri uri) {
        return uri != null
                && AUTHORITY.equals(uri.getAuthority())
                && ("/" + FILE_NAME).equals(uri.getPath());
    }

    private static boolean isPdfUri(Uri uri) {
        return uri != null
                && AUTHORITY.equals(uri.getAuthority())
                && ("/" + PDF_NAME).equals(uri.getPath());
    }

    private static boolean isBackupUri(Uri uri) {
        return uri != null
                && AUTHORITY.equals(uri.getAuthority())
                && ("/" + BACKUP_NAME).equals(uri.getPath());
    }

    private File fileFor(Uri uri) {
        if (getContext() == null) {
            return null;
        }
        return isUpdateUri(uri) ? updateFile(getContext())
                : isBackupUri(uri) ? backupFile(getContext())
                : isPdfUri(uri) ? pdfFile(getContext()) : null;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        File file = "r".equals(mode) ? fileFor(uri) : null;
        if (file == null) {
            throw new FileNotFoundException("No such file");
        }
        if (!file.isFile()) {
            throw new FileNotFoundException("Nothing there yet");
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return isUpdateUri(uri) ? MIME
                : isBackupUri(uri) ? "application/json"
                : isPdfUri(uri) ? "application/pdf" : null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        File file = fileFor(uri);
        if (file == null) {
            return null;
        }
        // The installer (or share target) asks for the display name and
        // size; answer those two and ignore whatever else was projected.
        MatrixCursor cursor = new MatrixCursor(
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        cursor.addRow(new Object[]{displayName(uri, file),
                file.isFile() ? file.length() : 0L});
        return cursor;
    }

    /** The PDF's real title, from its sidecar; fixed names otherwise. */
    private String displayName(Uri uri, File file) {
        if (isPdfUri(uri) && getContext() != null) {
            try {
                File nameFile = pdfNameFile(getContext());
                if (nameFile.isFile() && nameFile.length() < 512) {
                    byte[] bytes = new byte[(int) nameFile.length()];
                    FileInputStream in = new FileInputStream(nameFile);
                    try {
                        int read = in.read(bytes);
                        String name = new String(bytes, 0, Math.max(0, read),
                                Charset.forName("UTF-8")).trim();
                        // A name, never a path.
                        name = name.replaceAll("[\\\\/:*?\"<>|]", " ").trim();
                        if (name.length() > 0) {
                            return name.toLowerCase().endsWith(".pdf")
                                    ? name : name + ".pdf";
                        }
                    } finally {
                        in.close();
                    }
                }
            } catch (Exception ignored) {
            }
            return "Prizora document.pdf";
        }
        return file.getName();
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
