package android.content;

import android.net.Uri;
import java.util.ArrayList;
import java.util.List;

/** Sustituto de escritorio de ClipData (archivos o texto que se comparten). */
public class ClipData {
    public static class Item {
        private final CharSequence texto; private final Uri uri;
        public Item(Uri uri) { this.uri = uri; this.texto = null; }
        public Item(CharSequence texto) { this.texto = texto; this.uri = null; }
        public Uri getUri() { return uri; }
        public CharSequence getText() { return texto; }
    }
    private final List<Item> items = new ArrayList<>();
    private final CharSequence etiqueta;
    public ClipData(CharSequence etiqueta, String[] tipos, Item item) { this.etiqueta = etiqueta; items.add(item); }
    public static ClipData newRawUri(CharSequence etiqueta, Uri uri) { return new ClipData(etiqueta, new String[0], new Item(uri)); }
    public static ClipData newPlainText(CharSequence etiqueta, CharSequence texto) { return new ClipData(etiqueta, new String[] {"text/plain"}, new Item(texto)); }
    public void addItem(Item i) { items.add(i); }
    public int getItemCount() { return items.size(); }
    public Item getItemAt(int i) { return items.get(i); }
}
