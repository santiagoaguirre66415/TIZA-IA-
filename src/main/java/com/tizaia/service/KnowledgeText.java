package com.tizaia.service;

import com.tizaia.web.ApiException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/** Tratamiento del texto de la normativa: extraerlo de PDF o texto, trocearlo y normalizarlo para buscar. Sin estado. */
public final class KnowledgeText {

    static final int CHUNK_SIZE = 1200;
    static final int CHUNK_OVERLAP = 150;
    static final int MAX_CHUNKS = 300;
    private static final Set<String> STOP = Set.of("de", "la", "el", "en", "y", "a", "los", "las", "del", "se", "que", "por",
            "un", "una", "con", "para", "al", "lo", "es", "su", "sus", "como", "mas", "pero", "sin", "sobre", "este", "esta",
            "son", "ser", "han", "hay", "debe", "puede", "cual", "cuales", "entre", "desde", "hasta", "muy", "tambien");

    private KnowledgeText() {}

    /** Minúsculas, sin tildes, sin palabras vacías y con plurales simples unificados ("normas" = "norma"). */
    public static List<String> tokenize(String text) {
        String s = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        List<String> out = new ArrayList<>();
        for (String w : s.split("[^a-z0-9ñ]+")) {
            if (w.length() < 3 || STOP.contains(w)) continue;
            if (w.length() > 4 && w.endsWith("es")) w = w.substring(0, w.length() - 2);
            else if (w.length() > 3 && w.endsWith("s")) w = w.substring(0, w.length() - 1);
            out.add(w);
        }
        return out;
    }

    /** Texto de un PDF o de un archivo de texto UTF-8. Rechaza binarios, PDF cifrados o dañados. */
    public static String extractText(byte[] data) {
        String mime = AttachmentService.detectMime(data);
        if (mime != null && !"application/pdf".equals(mime)) throw new ApiException(400, "Sube un PDF o un archivo de texto (.txt, .md)");
        if ("application/pdf".equals(mime)) {
            try (PDDocument doc = Loader.loadPDF(data)) {
                if (doc.isEncrypted()) throw new ApiException(400, "El PDF está protegido con contraseña");
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setEndPage(400);
                return stripper.getText(doc);
            } catch (ApiException e) {
                throw e;
            } catch (Exception e) {
                throw new ApiException(400, "El PDF está dañado o no se pudo leer");
            }
        }
        try { // texto: debe ser UTF-8 válido y sin bytes nulos (un binario no es texto)
            String s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString();
            if (s.indexOf('\0') >= 0) throw new ApiException(400, "Sube un PDF o un archivo de texto (.txt, .md)");
            return s;
        } catch (CharacterCodingException e) {
            throw new ApiException(400, "El archivo de texto debe estar en UTF-8");
        }
    }

    /** Parte el texto en fragmentos de ~1.200 caracteres respetando párrafos, con un pequeño solape de contexto. */
    public static List<String> chunk(String text) {
        String clean = text.replace("\r", "").replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").strip();
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String para : clean.split("\\n\\s*\\n")) {
            String p = para.strip();
            if (p.isEmpty()) continue;
            while (p.length() > CHUNK_SIZE) { // un párrafo gigante se corta en el último espacio antes del límite
                int cut = p.lastIndexOf(' ', CHUNK_SIZE);
                if (cut < CHUNK_SIZE / 2) cut = CHUNK_SIZE;
                flushIfNeeded(out, cur, p.substring(0, cut));
                p = p.substring(cut).strip();
            }
            flushIfNeeded(out, cur, p);
        }
        if (cur.length() > 0) out.add(cur.toString().strip());
        return out;
    }

    private static void flushIfNeeded(List<String> out, StringBuilder cur, String piece) {
        if (cur.length() > 0 && cur.length() + piece.length() + 2 > CHUNK_SIZE) {
            String done = cur.toString().strip();
            out.add(done);
            String tail = done.length() > CHUNK_OVERLAP ? done.substring(done.length() - CHUNK_OVERLAP) : done;
            int sp = tail.indexOf(' ');
            cur.setLength(0);
            cur.append(sp > 0 ? tail.substring(sp + 1) : tail).append("\n\n");
        }
        if (cur.length() > 0 && !cur.toString().endsWith("\n\n")) cur.append("\n\n");
        cur.append(piece);
    }

    /** Vector de significado ↔ texto base64 (float32, little-endian) para guardarlo en la base. */
    static String encodeVector(float[] v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (float f : v) b.putFloat(f);
        return java.util.Base64.getEncoder().encodeToString(b.array());
    }

    static float[] decodeVector(String s) {
        ByteBuffer b = ByteBuffer.wrap(java.util.Base64.getDecoder().decode(s)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        float[] v = new float[b.remaining() / 4];
        for (int i = 0; i < v.length; i++) v[i] = b.getFloat();
        return v;
    }
}