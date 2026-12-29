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
 * Linux, Noto Sans), incrustada; cada carácter que no tenga sale con una fuente de reserva del sistema que sí lo tenga
 * (fc-match «sans:charset=…»: chino, japonés, árabe, símbolos…), como hace Android. Solo si ninguna lo tiene, «?».
 */
public class PdfDocument implements java.io.Closeable {
    /** Fuentes TrueType del sistema para medir y escribir (compartidas entre documentos). */
    public static final class Fuentes {
        /** Una fuente cargada: archivo y su TrueType para medir y comprobar glifos. */
        static final class Fuente {
            final File archivo; final org.apache.fontbox.ttf.TrueTypeFont ttf; final org.apache.fontbox.ttf.CmapLookup cmap;
            Fuente(File archivo, org.apache.fontbox.ttf.TrueTypeFont ttf) throws IOException {
                this.archivo = archivo; this.ttf = ttf; this.cmap = ttf.getUnicodeCmapLookup();
            }
            boolean tiene(int cp) { return cmap != null && cmap.getGlyphId(cp) != 0; }
            float ancho(int cp) throws IOException { return ttf.getAdvanceWidth(cmap.getGlyphId(cp)) / (float) ttf.getUnitsPerEm(); }
        }

        private static boolean buscadas;
        private static Fuente normal, negrita;
        /** Fuentes de reserva por archivo, y la elegida para cada carácter (null = ninguna). */
        private static final java.util.Map<String, Fuente> reserva = new java.util.LinkedHashMap<>();
        private static final java.util.Map<Integer, Fuente> porCaracter = new java.util.HashMap<>();

        private static synchronized void buscar() {
            if (buscadas) return;
            buscadas = true;
            normal = cargar(fcMatch("sans"));
            negrita = cargar(fcMatch("sans:bold"));
            if (negrita == null) negrita = normal;
        }

        static synchronized Fuente principal(boolean bold) { buscar(); return bold ? negrita : normal; }

        /** Fuente con la que sale [cp]: la principal si lo tiene; si no, una de reserva; null si ninguna. */
        static synchronized Fuente para(int cp, boolean bold) {
            Fuente p = principal(bold);
            if (p != null && p.tiene(cp)) return p;
            if (porCaracter.containsKey(cp)) return porCaracter.get(cp);
            Fuente elegida = null;
            for (Fuente f : reserva.values()) if (f.tiene(cp)) { elegida = f; break; }
            if (elegida == null) {
                File f = fcMatch("sans:charset=" + Integer.toHexString(cp));
                if (f != null) {
                    Fuente nueva = reserva.get(f.getPath());
                    if (nueva == null && !reserva.containsKey(f.getPath())) { nueva = cargar(f); reserva.put(f.getPath(), nueva); }
                    if (nueva != null && nueva.tiene(cp)) elegida = nueva;
                }
            }
            porCaracter.put(cp, elegida);
            return elegida;
        }

        /** TrueType con contornos (glyf): las de color (emoji CBDT) no se pueden incrustar y se descartan. */
        private static Fuente cargar(File f) {
            if (f == null) return null;
            try {
                String n = f.getName().toLowerCase();
                org.apache.fontbox.ttf.TrueTypeFont ttf;
                if (n.endsWith(".ttc")) {
                    org.apache.fontbox.ttf.TrueTypeFont[] primera = new org.apache.fontbox.ttf.TrueTypeFont[1];
                    new org.apache.fontbox.ttf.TrueTypeCollection(f).processAllFonts(t -> { if (primera[0] == null) primera[0] = t; });
                    ttf = primera[0];
                } else ttf = new org.apache.fontbox.ttf.TTFParser().parse(new org.apache.pdfbox.io.RandomAccessReadBufferedFile(f));
                if (ttf == null || !ttf.getTableMap().containsKey("glyf")) return null;
                return new Fuente(f, ttf);
            } catch (Exception e) { return null; }
        }

        private static File fcMatch(String patron) {
            try {
                Process p = new ProcessBuilder("fc-match", "-f", "%{file}", patron).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                String r = new String(p.getInputStream().readAllBytes()).trim();
                p.waitFor(10, TimeUnit.SECONDS);
                File f = new File(r);
                String n = r.toLowerCase();
                return (f.isFile() && (n.endsWith(".ttf") || n.endsWith(".ttc"))) ? f : null;
            } catch (Exception e) { return null; }
        }

        /** Ancho en puntos de [texto] con la fuente de [bold] (y las de reserva) a [tamano] puntos. */
        public static synchronized float ancho(String texto, boolean bold, float tamano) {
            if (principal(bold) == null) return texto.length() * tamano * 0.55f;
            float total = 0;
            try {
                for (Tramo t : tramos(texto, bold)) for (int i = 0; i < t.texto.length(); ) {
                    int cp = t.texto.codePointAt(i); i += Character.charCount(cp);
                    total += t.fuente.ancho(cp);
                }
            } catch (IOException e) { return texto.length() * tamano * 0.55f; }
            return total * tamano;
        }

        /** Tramos seguidos con la misma fuente. Espacios de control (salto de línea, tabulador) → espacio. */
        static synchronized java.util.List<Tramo> tramos(String texto, boolean bold) {
            java.util.List<Tramo> r = new java.util.ArrayList<>();
            Fuente base = principal(bold);
            StringBuilder actual = new StringBuilder(); Fuente fa = null;
            for (int i = 0; i < texto.length(); ) {
                int cp = texto.codePointAt(i); i += Character.charCount(cp);
                if (Character.isWhitespace(cp) || Character.isISOControl(cp)) cp = ' ';
                Fuente f = para(cp, bold);
                if (f == null) { f = base; cp = base.tiene('?') ? '?' : ' '; }
                if (f != fa && actual.length() > 0) { r.add(new Tramo(actual.toString(), fa)); actual.setLength(0); }
                fa = f; actual.appendCodePoint(cp);
            }
            if (actual.length() > 0) r.add(new Tramo(actual.toString(), fa));
            return r;
        }

        record Tramo(String texto, Fuente fuente) { }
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
    /** Fuentes incrustadas en este documento, por archivo. */
    private final java.util.Map<File, PDFont> incrustadas = new java.util.HashMap<>();

    private PDFont pdf(Fuentes.Fuente f) throws IOException {
        PDFont r = incrustadas.get(f.archivo);
        if (r == null) { r = PDType0Font.load(doc, f.ttf, true); incrustadas.put(f.archivo, r); }
        return r;
    }

    private void escribirTexto(PDPageContentStream flujo, float alto, String texto, float x, float y, Paint p) {
        try {
            boolean bold = p.getTypeface().isBold();
            float tam = p.getTextSize();
            int c = p.getColor();
            flujo.beginText();
            flujo.setNonStrokingColor(new java.awt.Color((c >> 16) & 0xff, (c >> 8) & 0xff, c & 0xff));
            flujo.newLineAtOffset(x, alto - y);
            if (Fuentes.principal(bold) == null) {
                // Sin fuentes TrueType en el sistema: Helvetica (solo latín; lo demás, «?»).
                PDFont h = new PDType1Font(bold ? Standard14Fonts.FontName.HELVETICA_BOLD : Standard14Fonts.FontName.HELVETICA);
                flujo.setFont(h, tam);
                flujo.showText(apto(h, texto));
            } else for (Fuentes.Tramo t : Fuentes.tramos(texto, bold)) {
                // Cada tramo con su fuente; el siguiente empieza donde acaba (showText avanza la posición del texto).
                flujo.setFont(pdf(t.fuente()), tam);
                flujo.showText(t.texto());
            }
            flujo.endText();
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** Sustituye por «?» los caracteres que Helvetica no tiene (PDFBox fallaría). */
    private static String apto(PDFont f, String texto) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < texto.length(); ) {
            int cp = texto.codePointAt(i); i += Character.charCount(cp);
            String s = Character.isWhitespace(cp) ? " " : new String(Character.toChars(cp));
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
