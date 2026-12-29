package android.graphics.pdf;

import android.graphics.Canvas;
import android.graphics.Paint;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * Sustituto de escritorio de PdfDocument con Apache PDFBox. El texto usa la fuente sans del sistema (fc-match; en MX
 * Linux, Noto Sans), incrustada, para que salga cualquier carácter; si no hay, Helvetica.
 */
public class PdfDocument implements java.io.Closeable {
    /** Fuentes TrueType del sistema para medir y escribir. */
    public static final class Fuentes {
        private static File normal, negrita;
        private static boolean buscadas;
        private static final java.util.Map<Boolean, org.apache.fontbox.ttf.TrueTypeFont> medidas = new java.util.HashMap<>();

        static synchronized File archivo(boolean bold) {
            if (!buscadas) { buscadas = true; normal = fcMatch("sans"); negrita = fcMatch("sans:bold"); if (negrita == null) negrita = normal; }
            return bold ? negrita : normal;
        }
        private static File fcMatch(String patron) {
            try {
                Process p = new ProcessBuilder("fc-match", "-f", "%{file}", patron).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                String r = new String(p.getInputStream().readAllBytes()).trim();
                p.waitFor(10, TimeUnit.SECONDS);
                File f = new File(r);
                return (f.isFile() && r.toLowerCase().endsWith(".ttf")) ? f : null;
            } catch (Exception e) { return null; }
        }
        /** Ancho en puntos de [texto] con la fuente de [bold] a [tamano] puntos. */
        public static synchronized float ancho(String texto, boolean bold, float tamano) {
            try {
                org.apache.fontbox.ttf.TrueTypeFont ttf = medidas.get(bold);
                File f = archivo(bold);
                if (ttf == null && f != null) { ttf = new org.apache.fontbox.ttf.TTFParser().parse(new org.apache.pdfbox.io.RandomAccessReadBufferedFile(f)); medidas.put(bold, ttf); }
                if (ttf != null) {
                    float u = ttf.getUnitsPerEm(); float total = 0;
                    var cmap = ttf.getUnicodeCmapLookup();
                    for (int i = 0; i < texto.length(); ) {
                        int cp = texto.codePointAt(i); i += Character.charCount(cp);
                        total += ttf.getAdvanceWidth(cmap.getGlyphId(cp));
                    }
                    return total / u * tamano;
                }
            } catch (IOException e) { }
            return texto.length() * tamano * 0.55f;
        }
    }

    public static class PageInfo {
        final int ancho, alto;
        private PageInfo(int ancho, int alto) { this.ancho = ancho; this.alto = alto; }
        public static class Builder {
            private final int ancho, alto;
            public Builder(int ancho, int alto, int numero) { this.ancho = ancho; this.alto = alto; }
            public PageInfo create() { return new PageInfo(ancho, alto); }
        }
    }

    public class Page {
        private final PDPageContentStream flujo;
        private final float alto;
        private final Canvas lienzo;
        Page(PDPageContentStream flujo, float alto) {
            this.flujo = flujo; this.alto = alto;
            this.lienzo = new Canvas((texto, x, y, p) -> escribirTexto(flujo, alto, texto, x, y, p));
        }
        public Canvas getCanvas() { return lienzo; }
    }

    private final PDDocument doc = new PDDocument();
    private PDFont fuenteNormal, fuenteNegrita;

    private PDFont fuente(boolean bold) throws IOException {
        if (bold && fuenteNegrita != null) return fuenteNegrita;
        if (!bold && fuenteNormal != null) return fuenteNormal;
        File f = Fuentes.archivo(bold);
        PDFont r = f != null ? PDType0Font.load(doc, f) : new PDType1Font(bold ? Standard14Fonts.FontName.HELVETICA_BOLD : Standard14Fonts.FontName.HELVETICA);
        if (bold) fuenteNegrita = r; else fuenteNormal = r;
        return r;
    }

    private void escribirTexto(PDPageContentStream flujo, float alto, String texto, float x, float y, Paint p) {
        try {
            PDFont f = fuente(p.getTypeface().isBold());
            int c = p.getColor();
            flujo.beginText();
            flujo.setFont(f, p.getTextSize());
            flujo.setNonStrokingColor(new java.awt.Color((c >> 16) & 0xff, (c >> 8) & 0xff, c & 0xff));
            flujo.newLineAtOffset(x, alto - y);
            flujo.showText(apto(f, texto));
            flujo.endText();
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** Sustituye por «?» los caracteres que la fuente no tiene (PDFBox fallaría). */
    private static String apto(PDFont f, String texto) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < texto.length(); ) {
            int cp = texto.codePointAt(i); i += Character.charCount(cp);
            String s = new String(Character.toChars(cp));
            try { f.encode(s); sb.append(s); } catch (Exception e) { sb.append('?'); }
        }
        return sb.toString();
    }

    public Page startPage(PageInfo info) {
        try {
            PDPage pagina = new PDPage(new PDRectangle(info.ancho, info.alto));
            doc.addPage(pagina);
            return new Page(new PDPageContentStream(doc, pagina), info.alto);
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    public void finishPage(Page p) {
        try { p.flujo.close(); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    public void writeTo(OutputStream salida) throws IOException { doc.save(salida); }

    @Override public void close() { try { doc.close(); } catch (IOException e) { } }
}
