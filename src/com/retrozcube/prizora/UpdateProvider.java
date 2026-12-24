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
 * and one fixed file per reply export kind -- PDF (0.11.9), Word
 * and spreadsheet (0.11.12). Nothing else, ever.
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
    static final String DOCX_NAME = "document.docx";
    static final Uri DOCX_URI =
            Uri.parse("content://" + AUTHORITY + "/" + DOCX_NAME);
    static final String XLSX_NAME = "spreadsheet.xlsx";
    static final Uri XLSX_URI =
            Uri.parse("content://" + AUTHORITY + "/" + XLSX_NAME);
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

    /** The one exported file sharing can serve for a kind
     *  ("pdf" / "docx" / "xlsx"), written fresh per share, with its
     *  display name in a sidecar like the PDF's. */
    static File exportFile(Context context, String kind) {
        return new File(new File(context.getFilesDir(), "share"),
                "docx".equals(kind) ? DOCX_NAME
                        : "xlsx".equals(kind) ? XLSX_NAME : PDF_NAME);
    }

    static File exportNameFile(Context context, String kind) {
        return new File(new File(context.getFilesDir(), "share"),
                ("docx".equals(kind) ? "word"
                        : "xlsx".equals(kind) ? "spreadsheet"
                        : "document") + "-name.txt");
    }

    static Uri exportUri(String kind) {
        return "docx".equals(kind) ? DOCX_URI
                : "xlsx".equals(kind) ? XLSX_URI : PDF_URI;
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

    /** The export kind a URI names, or null for anything else. */
    private static String exportKind(Uri uri) {
        if (uri == null || !AUTHORITY.equals(uri.getAuthority())) {
            return null;
        }
        String path = uri.getPath();
        if (("/" + PDF_NAME).equals(path)) return "pdf";
        if (("/" + DOCX_NAME).equals(path)) return "docx";
        if (("/" + XLSX_NAME).equals(path)) return "xlsx";
        return null;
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
        String kind = exportKind(uri);
        return isUpdateUri(uri) ? updateFile(getContext())
                : isBackupUri(uri) ? backupFile(getContext())
                : kind != null ? exportFile(getContext(), kind) : null;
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
        return isUpdateUri(uri) ? MIME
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
                File nameFile = exportNameFile(getContext(), kind);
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
                            return name.toLowerCase().endsWith(ext)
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
