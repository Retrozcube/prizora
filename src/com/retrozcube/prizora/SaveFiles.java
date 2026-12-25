package com.retrozcube.prizora;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * Saving without truncating first (M12). Opening the destination
 * with "wt" empties the user's existing file before a single byte
 * of the new one is safely written, so a failed save used to leave
 * a hole where their file was.
 *
 * Where the provider allows it, the bytes go to a temporary
 * sibling document first and only replace the destination once
 * they are complete. A Storage Access Framework grant usually
 * covers only the chosen document, not its folder, so creating
 * the sibling often refuses -- then, and only then, the direct
 * write happens, with the bytes already complete in memory.
 * App-private files always take the temp-then-rename path.
 */
final class SaveFiles {

    private SaveFiles() { }

    static void writeUri(Context context, Uri uri, byte[] bytes,
                         String displayName, String mime) throws Exception {
        ContentResolver resolver = context.getContentResolver();
        Uri temp = null;
        try {
            temp = createSiblingTemp(context, resolver, uri, displayName, mime);
        } catch (Exception refused) {
            temp = null;    // no sibling grant: direct write below
        }
        if (temp != null) {
            try {
                writeStream(resolver, temp, bytes);
            } catch (Exception e) {
                deleteQuietly(resolver, temp);
                throw e;    // destination untouched
            }
            boolean deleted = false;
            try {
                deleted = DocumentsContract.deleteDocument(resolver, uri);
            } catch (Exception ignored) { }
            if (!deleted) {
                // Cannot replace it; fall back to writing through
                // the grant the user actually gave us.
                deleteQuietly(resolver, temp);
            } else {
                try {
                    Uri renamed = DocumentsContract.renameDocument(
                            resolver, temp, displayName);
                    if (renamed == null) {
                        throw new IllegalStateException("rename refused");
                    }
                    return;
                } catch (Exception e) {
                    throw new IllegalStateException(
                            "the new file was written next to the old "
                                    + "one with a .prizora-tmp name, but "
                                    + "could not take its place");
                }
            }
        }
        writeStream(resolver, uri, bytes);
    }

    private static Uri createSiblingTemp(Context context,
                                         ContentResolver resolver, Uri uri,
                                         String displayName, String mime)
            throws Exception {
        if (!DocumentsContract.isDocumentUri(context, uri)) {
            return null;
        }
        String documentId = DocumentsContract.getDocumentId(uri);
        int slash = documentId == null ? -1 : documentId.lastIndexOf('/');
        if (slash <= 0) {
            return null;    // no parent folder we can name
        }
        Uri parent = DocumentsContract.buildDocumentUri(
                uri.getAuthority(), documentId.substring(0, slash));
        String tempName = ".prizora-tmp-" + System.nanoTime() + "-"
                + (displayName == null || displayName.length() == 0
                        ? "file" : displayName);
        return DocumentsContract.createDocument(resolver, parent,
                mimeFor(displayName, mime), tempName);
    }

    /** The temp document's type: the caller's, or the filename's
     *  when the caller only knew bytes. A renamed temp keeps its
     *  type, so octet-stream would mislabel a saved PDF. */
    private static String mimeFor(String displayName, String mime) {
        if (mime != null && mime.length() > 0
                && !"application/octet-stream".equals(mime)) {
            return mime;
        }
        String name = displayName == null ? ""
                : displayName.toLowerCase(java.util.Locale.US);
        if (name.endsWith(".pdf")) return "application/pdf";
        if (name.endsWith(".docx")) return OfficeExportCore.DOCX_MIME;
        if (name.endsWith(".xlsx")) return OfficeExportCore.XLSX_MIME;
        if (name.endsWith(".html") || name.endsWith(".htm")) return "text/html";
        if (name.endsWith(".json")) return "application/json";
        if (name.endsWith(".csv")) return "text/csv";
        if (name.endsWith(".md") || name.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }

    private static void writeStream(ContentResolver resolver, Uri uri,
                                    byte[] bytes) throws Exception {
        OutputStream out = resolver.openOutputStream(uri, "wt");
        if (out == null) {
            throw new IllegalStateException("the chosen place is not writable");
        }
        try {
            out.write(bytes);
            out.flush();
        } finally {
            out.close();
        }
    }

    private static void deleteQuietly(ContentResolver resolver, Uri uri) {
        try {
            DocumentsContract.deleteDocument(resolver, uri);
        } catch (Exception ignored) { }
    }

    /** App-private file: temp in the same folder, synced, renamed. */
    static void writeFile(File target, byte[] bytes) throws Exception {
        File dir = target.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("no folder for " + target.getName());
        }
        File temp = new File(dir, target.getName() + ".tmp-"
                + System.nanoTime() + "-"
                + java.util.UUID.randomUUID().toString());
        try {
            FileOutputStream out = new FileOutputStream(temp);
            try {
                out.write(bytes);
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            if (!temp.renameTo(target)) {
                throw new IllegalStateException(
                        "could not put " + target.getName() + " in place");
            }
            try {
                java.io.FileInputStream din =
                        new java.io.FileInputStream(dir);
                try { din.getFD().sync(); } finally { din.close(); }
            } catch (Exception ignored) { }
        } catch (Exception e) {
            try { temp.delete(); } catch (Exception ignored) { }
            throw e;
        }
    }
}
