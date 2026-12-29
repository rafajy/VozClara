package android.content;

import android.net.Uri;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Sustituto de escritorio de ContentResolver: en el PC las URI son archivos (file://). */
public class ContentResolver {
    private static File archivo(Uri uri) throws FileNotFoundException {
        File f = uri == null ? null : uri.archivo();
        if (f == null) throw new FileNotFoundException("No es un archivo local: " + uri);
        return f;
    }
    public InputStream openInputStream(Uri uri) throws FileNotFoundException { return new FileInputStream(archivo(uri)); }
    public OutputStream openOutputStream(Uri uri) throws FileNotFoundException { return openOutputStream(uri, "w"); }
    public OutputStream openOutputStream(Uri uri, String modo) throws FileNotFoundException {
        File f = archivo(uri);
        File padre = f.getParentFile(); if (padre != null) padre.mkdirs();
        return new FileOutputStream(f, modo != null && modo.contains("a"));
    }
    public String getType(Uri uri) {
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(android.webkit.MimeTypeMap.getFileExtensionFromUrl(uri.toString()));
    }
    /** Un archivo: una fila (nombre, tamaño…); una carpeta: una fila por archivo que contiene. */
    public android.database.Cursor query(Uri uri, String[] columnas, String seleccion, String[] args, String orden) {
        File f = uri == null ? null : uri.archivo();
        if (f == null || !f.exists()) return null;
        String[] cols = columnas != null ? columnas : new String[] {android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE};
        java.util.List<Object[]> filas = new java.util.ArrayList<>();
        File[] lista = f.isDirectory() ? f.listFiles() : new File[] {f};
        if (lista != null) for (File h : lista) {
            Object[] fila = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) switch (cols[i]) {
                case "_display_name": fila[i] = h.getName(); break;
                case "_size": fila[i] = h.length(); break;
                case "document_id": fila[i] = h.getAbsolutePath(); break;
                case "last_modified": fila[i] = h.lastModified(); break;
                case "mime_type": fila[i] = h.isDirectory() ? "vnd.android.document/directory" : getType(Uri.fromFile(h)); break;
                default: fila[i] = null;
            }
            filas.add(fila);
        }
        return new android.database.CursorLista(cols, filas);
    }
    public void takePersistableUriPermission(Uri uri, int flags) {}
    public void releasePersistableUriPermission(Uri uri, int flags) {}
    public android.content.res.AssetFileDescriptor openAssetFileDescriptor(Uri uri, String modo) throws FileNotFoundException {
        return new android.content.res.AssetFileDescriptor(archivo(uri).length());
    }
}
