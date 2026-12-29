package android.provider;

import android.content.ContentResolver;
import android.net.Uri;
import java.io.File;

/**
 * Sustituto de escritorio de DocumentsContract sobre carpetas del PC: un «árbol» es una carpeta (file://) y el id de
 * un documento, su ruta absoluta. createDocument no sobrescribe: añade « (1)», « (2)»… como Android.
 */
public final class DocumentsContract {
    private DocumentsContract() {}
    public static final class Document {
        public static final String COLUMN_DOCUMENT_ID = "document_id", COLUMN_DISPLAY_NAME = "_display_name",
            COLUMN_MIME_TYPE = "mime_type", COLUMN_SIZE = "_size", COLUMN_LAST_MODIFIED = "last_modified";
        public static final String MIME_TYPE_DIR = "vnd.android.document/directory";
        private Document() {}
    }
    private static File archivo(Uri u) { File f = u.archivo(); if (f == null) throw new IllegalArgumentException("No es una carpeta local: " + u); return f; }
    public static String getTreeDocumentId(Uri arbol) { return archivo(arbol).getAbsolutePath(); }
    public static String getDocumentId(Uri doc) { return archivo(doc).getAbsolutePath(); }
    public static Uri buildDocumentUriUsingTree(Uri arbol, String id) { return Uri.fromFile(new File(id)); }
    public static Uri buildChildDocumentsUriUsingTree(Uri arbol, String id) { return Uri.fromFile(new File(id)); }
    public static Uri createDocument(ContentResolver r, Uri padre, String mime, String nombre) {
        File carpeta = archivo(padre);
        if (!carpeta.isDirectory() && !carpeta.mkdirs()) return null;
        // Solo un nombre de archivo: sin carpetas ni «..» (no se crea nada fuera de la carpeta elegida).
        nombre = nombre.replace('/', '_').replace('\0', '_');
        if (nombre.isEmpty() || nombre.equals(".") || nombre.equals("..")) nombre = "_" + nombre;
        String base = nombre, ext = "";
        int p = nombre.lastIndexOf('.');
        if (p > 0) { base = nombre.substring(0, p); ext = nombre.substring(p); }
        File f = new File(carpeta, nombre);
        for (int i = 1; f.exists(); i++) f = new File(carpeta, base + " (" + i + ")" + ext);
        try { return f.createNewFile() ? Uri.fromFile(f) : null; } catch (java.io.IOException e) { return null; }
    }
    public static boolean deleteDocument(ContentResolver r, Uri doc) { return archivo(doc).delete(); }
}
