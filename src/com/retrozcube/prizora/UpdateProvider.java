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
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;

/**
 * Hands the downloaded update APK to Android's installer, and
 * per-share tokenised backup/export files to the app the user
 * picks in the share chooser. Nothing else, ever.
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
    static final String DOCX_NAME = "document.docx";
    static final String XLSX_NAME = "spreadsheet.xlsx";
    // A made app (0.99.76) rides the same tokenised share path;
    // its real name is in the sidecar, like an export's title.
    static final String APK_NAME = "app.apk";
    static final String BACKUP_NAME = "prizora-backup.json";

    /* Every share gets its own unguessable token in the URI and
       its own file (audit 0.99.4). A fixed URI meant any app ever
       chosen for one share kept a grant that could re-read the
       NEXT export or backup written to the same place, and two
       overlapping shares overwrote each other. */
    static String newShareToken() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format("%02x", b & 0xff));
        return out.toString();
    }

    private static boolean isToken(String token) {
        return token != null && token.matches("[a-f0-9]{32}");
    }

    private static File shareDir(Context context) {
        return new File(context.getFilesDir(), "share");
    }

    /** Drop share files older than a day; a recipient has had
     *  their chance, and exports should not pile up in private
     *  storage forever. The just-written token is always kept. */
    static void pruneShareDir(Context context, String keepToken) {
        try {
            File[] files = shareDir(context).listFiles();
            if (files == null) return;
            long cutoff = System.currentTimeMillis() - 24L * 3600 * 1000;
            for (File f : files) {
                if (keepToken != null && f.getName().contains(keepToken)) {
                    continue;
                }
                if (f.isFile() && f.lastModified() < cutoff) f.delete();
            }
        } catch (Exception ignored) { }
    }

    static File backupFile(Context context, String token) {
        return new File(shareDir(context), token + "-" + BACKUP_NAME);
    }

    static Uri backupUri(String token) {
        return Uri.parse("content://" + AUTHORITY + "/" + token
                + "/" + BACKUP_NAME);
    }

    private static String exportName(String kind) {
        return "docx".equals(kind) ? DOCX_NAME
                : "xlsx".equals(kind) ? XLSX_NAME
                : "apk".equals(kind) ? APK_NAME : PDF_NAME;
    }

    static File exportFile(Context context, String kind, String token) {
        return new File(shareDir(context), token + "-" + exportName(kind));
    }

    static File exportNameFile(Context context, String kind, String token) {
        return new File(shareDir(context), token + "-name.txt");
    }

    static Uri exportUri(String kind, String token) {
        return Uri.parse("content://" + AUTHORITY + "/" + token
                + "/" + exportName(kind));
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

    /** The share token a URI carries, or null. Only the exact
     *  /<token>/<fixed name> shape is ever served. */
    private static String shareToken(Uri uri) {
        if (uri == null || !AUTHORITY.equals(uri.getAuthority())) {
            return null;
        }
        List<String> parts = uri.getPathSegments();
        if (parts == null || parts.size() != 2 || !isToken(parts.get(0))) {
            return null;
        }
        return parts.get(0);
    }

    /** The export kind a URI names, or null for anything else. */
    private static String exportKind(Uri uri) {
        if (shareToken(uri) == null) return null;
        String name = uri.getPathSegments().get(1);
        if (PDF_NAME.equals(name)) return "pdf";
        if (DOCX_NAME.equals(name)) return "docx";
        if (XLSX_NAME.equals(name)) return "xlsx";
        if (APK_NAME.equals(name)) return "apk";
        return null;
    }

    private static boolean isBackupUri(Uri uri) {
        return shareToken(uri) != null
                && BACKUP_NAME.equals(uri.getPathSegments().get(1));
    }

    private File fileFor(Uri uri) {
        if (getContext() == null) {
            return null;
        }
        String kind = exportKind(uri);
        String token = shareToken(uri);
        return isUpdateUri(uri) ? updateFile(getContext())
                : isBackupUri(uri) ? backupFile(getContext(), token)
                : kind != null ? exportFile(getContext(), kind, token) : null;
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
        String kind = exportKind(uri);
        return isUpdateUri(uri) || "apk".equals(kind) ? MIME
                : isBackupUri(uri) ? "application/json"
                : "pdf".equals(kind) ? "application/pdf"
                : "docx".equals(kind) ? OfficeExportCore.DOCX_MIME
                : "xlsx".equals(kind) ? OfficeExportCore.XLSX_MIME
                : null;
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

    /** The export's real title, from its sidecar; fixed names
     *  otherwise. */
    private String displayName(Uri uri, File file) {
        String kind = exportKind(uri);
        if (kind != null && getContext() != null) {
            String ext = "." + kind;
            try {
                File nameFile = exportNameFile(getContext(), kind, shareToken(uri));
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
                            return name.toLowerCase(Locale.US).endsWith(ext)
                                    ? name : name + ext;
                        }
                    } finally {
                        in.close();
                    }
                }
            } catch (Exception ignored) {
            }
            return "xlsx".equals(kind)
                    ? "Prizora spreadsheet.xlsx"
                    : "apk".equals(kind) ? "Made app.apk"
                    : "Prizora document" + ext;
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
