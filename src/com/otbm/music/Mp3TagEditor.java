package com.otbm.music;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Editor real de etiquetas ID3v2.3 para archivos MP3 en Java puro (v3.3 — Bloque 3):
 * - Título, Artista, Álbum, Género, Año y Carátula (APIC).
 * - Incrusta y elimina letras sincronizadas (SYLT) y de texto/LRC (USLT)
 *   conservando siempre el resto de etiquetas y portada del archivo.
 */
public class Mp3TagEditor {

    public static class Tags {
        public String title = "";
        public String artist = "";
        public String album = "";
        public String genre = "";
        public String year = "";
        public byte[] coverJpeg = null;
    }

    private static class RawFrame {
        final String id;
        final byte[] body;
        RawFrame(String id, byte[] body) {
            this.id = id;
            this.body = body;
        }
    }

    public static boolean writeTagsToMp3(Context ctx, Song song, Tags tags) throws Exception {
        byte[] oldBytes = readMp3Bytes(ctx, song);
        ParsedId3 parsed = parseExistingId3(oldBytes);

        List<RawFrame> outFrames = new ArrayList<>();
        // Conserva frames no reemplazados (ej: USLT, SYLT, TDRC, etc.)
        for (RawFrame rf : parsed.frames) {
            if (rf.id.equals("TIT2") || rf.id.equals("TPE1") || rf.id.equals("TALB")
                    || rf.id.equals("TCON") || rf.id.equals("TYER")) {
                continue;
            }
            if (rf.id.equals("APIC") && tags.coverJpeg != null && tags.coverJpeg.length > 0) {
                continue;
            }
            outFrames.add(rf);
        }

        if (tags.title != null && !tags.title.isEmpty()) outFrames.add(makeTextFrame("TIT2", tags.title));
        if (tags.artist != null && !tags.artist.isEmpty()) outFrames.add(makeTextFrame("TPE1", tags.artist));
        if (tags.album != null && !tags.album.isEmpty()) outFrames.add(makeTextFrame("TALB", tags.album));
        if (tags.genre != null && !tags.genre.isEmpty()) outFrames.add(makeTextFrame("TCON", tags.genre));
        if (tags.year != null && !tags.year.isEmpty()) outFrames.add(makeTextFrame("TYER", tags.year));

        if (tags.coverJpeg != null && tags.coverJpeg.length > 0) {
            outFrames.add(makeApicFrame(tags.coverJpeg));
        }

        return writeMp3WithFrames(ctx, song, outFrames, oldBytes, parsed.audioOffset);
    }

    public static class Id3Pair {
        public final String artist;
        public final String title;
        public Id3Pair(String artist, String title) {
            this.artist = artist != null ? artist.trim() : "";
            this.title = title != null ? title.trim() : "";
        }
    }

    /** Lee únicamente la cabecera ID3v2 (TPE1 y TIT2) sin cargar todo el archivo MP3 en memoria. */
    public static Id3Pair readId3ArtistTitle(File file) {
        if (file == null || !file.exists() || !file.canRead()) return null;
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] hdr = new byte[10];
            if (fis.read(hdr) != 10) return null;
            if (hdr[0] != 'I' || hdr[1] != 'D' || hdr[2] != '3') return null;
            int version = hdr[3] & 0xFF;
            if (version != 3 && version != 4) return null;
            int tagSize = readSynchSafe(hdr, 6);
            if (tagSize <= 0 || tagSize > 2 * 1024 * 1024) return null;
            byte[] full = new byte[10 + tagSize];
            System.arraycopy(hdr, 0, full, 0, 10);
            int read = 0;
            while (read < tagSize) {
                int r = fis.read(full, 10 + read, tagSize - read);
                if (r <= 0) break;
                read += r;
            }
            return readId3ArtistTitle(full);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Id3Pair readId3ArtistTitle(byte[] mp3Bytes) {
        if (mp3Bytes == null || mp3Bytes.length < 10) return null;
        ParsedId3 parsed = parseExistingId3(mp3Bytes);
        String artist = "";
        String title = "";
        for (RawFrame rf : parsed.frames) {
            if ("TPE1".equals(rf.id)) artist = decodeTextFrame(rf.body);
            else if ("TIT2".equals(rf.id)) title = decodeTextFrame(rf.body);
        }
        if (artist.isEmpty() && title.isEmpty()) return null;
        return new Id3Pair(artist, title);
    }

    /** Escribe TPE1 y TIT2 en bytes MP3 conservando intactos carátula, letras (USLT/SYLT), demás frames y audio. */
    public static byte[] writeArtistTitleBytes(byte[] oldBytes, String artist, String title) throws Exception {
        ParsedId3 parsed = parseExistingId3(oldBytes);
        List<RawFrame> outFrames = new ArrayList<>();
        for (RawFrame rf : parsed.frames) {
            if ("TPE1".equals(rf.id) || "TIT2".equals(rf.id)) continue;
            outFrames.add(rf);
        }
        if (title != null && !title.trim().isEmpty()) outFrames.add(makeTextFrame("TIT2", title.trim()));
        if (artist != null && !artist.trim().isEmpty()) outFrames.add(makeTextFrame("TPE1", artist.trim()));

        ByteArrayOutputStream framesBytes = new ByteArrayOutputStream();
        for (RawFrame rf : outFrames) {
            writeRawFrame(framesBytes, rf.id, rf.body);
        }
        byte[] body = framesBytes.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream(10 + body.length + Math.max(0, oldBytes.length - parsed.audioOffset));
        out.write('I');
        out.write('D');
        out.write('3');
        out.write(0x03);
        out.write(0x00);
        out.write(0x00);
        writeSynchSafe(out, body.length);
        out.write(body);
        out.write(oldBytes, parsed.audioOffset, oldBytes.length - parsed.audioOffset);
        return out.toByteArray();
    }

    public static boolean writeArtistTitleToMp3(Context ctx, Song song, String artist, String title) throws Exception {
        byte[] oldBytes = readMp3Bytes(ctx, song);
        ParsedId3 parsed = parseExistingId3(oldBytes);
        List<RawFrame> outFrames = new ArrayList<>();
        for (RawFrame rf : parsed.frames) {
            if ("TPE1".equals(rf.id) || "TIT2".equals(rf.id)) continue;
            outFrames.add(rf);
        }
        if (title != null && !title.trim().isEmpty()) outFrames.add(makeTextFrame("TIT2", title.trim()));
        if (artist != null && !artist.trim().isEmpty()) outFrames.add(makeTextFrame("TPE1", artist.trim()));
        return writeMp3WithFrames(ctx, song, outFrames, oldBytes, parsed.audioOffset);
    }

    private static String decodeTextFrame(byte[] body) {
        if (body == null || body.length < 2) return "";
        try {
            int enc = body[0] & 0xFF;
            if (enc == 0x00) {
                return new String(body, 1, body.length - 1, StandardCharsets.ISO_8859_1).replace("\u0000", "").trim();
            } else if (enc == 0x03) {
                return new String(body, 1, body.length - 1, StandardCharsets.UTF_8).replace("\u0000", "").trim();
            } else if (enc == 0x01) {
                int off = 1;
                int len = body.length - 1;
                if (len >= 2 && (body[1] & 0xFF) == 0xFF && (body[2] & 0xFF) == 0xFE) {
                    return new String(body, 3, len - 2, StandardCharsets.UTF_16LE).replace("\u0000", "").trim();
                } else if (len >= 2 && (body[1] & 0xFF) == 0xFE && (body[2] & 0xFF) == 0xFF) {
                    return new String(body, 3, len - 2, StandardCharsets.UTF_16BE).replace("\u0000", "").trim();
                }
                return new String(body, off, len, StandardCharsets.UTF_16).replace("\u0000", "").trim();
            } else if (enc == 0x02) {
                return new String(body, 1, body.length - 1, StandardCharsets.UTF_16BE).replace("\u0000", "").trim();
            }
        } catch (Throwable ignored) {}
        return "";
    }

    public static boolean embedCoverToMp3(Context ctx, Song song, byte[] jpegBytes) throws Exception {
        if (jpegBytes == null || jpegBytes.length < 256) throw new Exception("Imagen vacía o inválida");
        byte[] oldBytes = readMp3Bytes(ctx, song);
        ParsedId3 parsed = parseExistingId3(oldBytes);

        List<RawFrame> outFrames = new ArrayList<>();
        for (RawFrame rf : parsed.frames) {
            if (!"APIC".equals(rf.id)) outFrames.add(rf);
        }
        outFrames.add(makeApicFrame(jpegBytes));
        return writeMp3WithFrames(ctx, song, outFrames, oldBytes, parsed.audioOffset);
    }

    /**
     * Incrusta letra (texto LRC en USLT + marcas de tiempo binarias en SYLT si está sincronizada)
     * dentro del archivo MP3 conservando etiquetas y carátula.
     */
    public static boolean embedLyricsToMp3(Context ctx, Song song, String lrcOrPlainText,
                                           List<LyricsParser.Line> lines, boolean synced) throws Exception {
        if (lrcOrPlainText == null || lrcOrPlainText.trim().isEmpty()) {
            throw new Exception("La letra está vacía");
        }
        byte[] oldBytes = readMp3Bytes(ctx, song);
        ParsedId3 parsed = parseExistingId3(oldBytes);

        List<RawFrame> outFrames = new ArrayList<>();
        for (RawFrame rf : parsed.frames) {
            if (!"USLT".equals(rf.id) && !"SYLT".equals(rf.id)) {
                outFrames.add(rf);
            }
        }
        // USLT con el texto completo (si es LRC conserva los tiempos [mm:ss.xx] para máxima compatibilidad)
        outFrames.add(makeUsltFrame(lrcOrPlainText));

        // SYLT binario estándar ID3v2.3 (si trae tiempos)
        if (synced && lines != null && !lines.isEmpty()) {
            RawFrame sylt = makeSyltFrame(lines);
            if (sylt != null) outFrames.add(sylt);
        }
        return writeMp3WithFrames(ctx, song, outFrames, oldBytes, parsed.audioOffset);
    }

    /** Elimina las letras incrustadas (USLT y SYLT) sin tocar título, artista, álbum ni carátula. */
    public static boolean removeLyricsFromMp3(Context ctx, Song song) throws Exception {
        byte[] oldBytes = readMp3Bytes(ctx, song);
        ParsedId3 parsed = parseExistingId3(oldBytes);

        List<RawFrame> outFrames = new ArrayList<>();
        boolean removed = false;
        for (RawFrame rf : parsed.frames) {
            if ("USLT".equals(rf.id) || "SYLT".equals(rf.id)) {
                removed = true;
            } else {
                outFrames.add(rf);
            }
        }
        if (!removed) return false;
        return writeMp3WithFrames(ctx, song, outFrames, oldBytes, parsed.audioOffset);
    }

    private static RawFrame makeTextFrame(String id, String text) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(0x01); // UTF-16 con BOM
        body.write(0xFF);
        body.write(0xFE);
        body.write(text.getBytes(StandardCharsets.UTF_16LE));
        return new RawFrame(id, body.toByteArray());
    }

    private static RawFrame makeApicFrame(byte[] jpegBytes) throws Exception {
        ByteArrayOutputStream apic = new ByteArrayOutputStream();
        apic.write(0x00);
        apic.write("image/jpeg".getBytes(StandardCharsets.ISO_8859_1));
        apic.write(0x00);
        apic.write(0x03); // Front cover
        apic.write(0x00);
        apic.write(jpegBytes);
        return new RawFrame("APIC", apic.toByteArray());
    }

    private static RawFrame makeUsltFrame(String text) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(0x01); // UTF-16 con BOM
        body.write('s');
        body.write('p');
        body.write('a');
        body.write(0xFF);
        body.write(0xFE);
        body.write(0x00);
        body.write(0x00); // descripción vacía UTF-16
        body.write(0xFF);
        body.write(0xFE);
        body.write(text.getBytes(StandardCharsets.UTF_16LE));
        return new RawFrame("USLT", body.toByteArray());
    }

    private static RawFrame makeSyltFrame(List<LyricsParser.Line> lines) {
        try {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            body.write(0x01); // UTF-16 con BOM
            body.write('s');
            body.write('p');
            body.write('a');
            body.write(0x02); // Timestamp format: milisegundos
            body.write(0x01); // Content type: lyrics
            body.write(0xFF);
            body.write(0xFE);
            body.write(0x00);
            body.write(0x00); // descriptor vacío
            int added = 0;
            for (LyricsParser.Line l : lines) {
                if (l.timeMs < 0 || l.text == null || l.text.trim().isEmpty()) continue;
                body.write(0xFF);
                body.write(0xFE);
                body.write(l.text.trim().getBytes(StandardCharsets.UTF_16LE));
                body.write(0x00);
                body.write(0x00);
                long t = Math.max(0, l.timeMs);
                body.write((int) ((t >> 24) & 0xFF));
                body.write((int) ((t >> 16) & 0xFF));
                body.write((int) ((t >> 8) & 0xFF));
                body.write((int) (t & 0xFF));
                added++;
            }
            if (added == 0) return null;
            return new RawFrame("SYLT", body.toByteArray());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static class ParsedId3 {
        final int audioOffset;
        final List<RawFrame> frames;
        ParsedId3(int audioOffset, List<RawFrame> frames) {
            this.audioOffset = audioOffset;
            this.frames = frames;
        }
    }

    private static ParsedId3 parseExistingId3(byte[] d) {
        List<RawFrame> frames = new ArrayList<>();
        int audioOffset = 0;
        if (d.length >= 10 && d[0] == 'I' && d[1] == 'D' && d[2] == '3') {
            int version = d[3] & 0xFF;
            int tagSize = readSynchSafe(d, 6);
            audioOffset = Math.min(d.length, 10 + tagSize);
            if (version == 3 || version == 4) {
                int pos = 10;
                while (pos + 10 <= audioOffset) {
                    if (d[pos] == 0) break;
                    String id = new String(d, pos, 4, StandardCharsets.ISO_8859_1);
                    int size = (version == 4) ? readSynchSafe(d, pos + 4) : readInt32(d, pos + 4);
                    pos += 10;
                    if (size <= 0 || pos + size > audioOffset) break;
                    if (id.matches("[A-Z0-9]{4}")) {
                        byte[] body = new byte[size];
                        System.arraycopy(d, pos, body, 0, size);
                        frames.add(new RawFrame(id, body));
                    }
                    pos += size;
                }
            }
        }
        return new ParsedId3(audioOffset, frames);
    }

    private static byte[] readMp3Bytes(Context ctx, Song song) throws Exception {
        if (song == null || song.path == null || !song.path.toLowerCase().endsWith(".mp3")) {
            throw new Exception("La edición incrustada solo aplica a archivos .mp3");
        }
        File origFile = new File(song.path);
        if (origFile.exists() && origFile.canRead()) {
            return readAll(new FileInputStream(origFile));
        } else if (song.contentUri != null) {
            try (InputStream is = ctx.getContentResolver().openInputStream(song.contentUri)) {
                if (is == null) throw new Exception("No se pudo leer el MP3");
                return readAll(is);
            }
        }
        throw new Exception("Archivo no accesible");
    }

    private static boolean writeMp3WithFrames(Context ctx, Song song, List<RawFrame> outFrames,
                                              byte[] oldBytes, int audioOffset) throws Exception {
        ByteArrayOutputStream framesBytes = new ByteArrayOutputStream();
        for (RawFrame rf : outFrames) {
            writeRawFrame(framesBytes, rf.id, rf.body);
        }
        byte[] body = framesBytes.toByteArray();
        ByteArrayOutputStream tag = new ByteArrayOutputStream();
        tag.write('I');
        tag.write('D');
        tag.write('3');
        tag.write(0x03);
        tag.write(0x00);
        tag.write(0x00);
        writeSynchSafe(tag, body.length);
        tag.write(body);
        byte[] newTag = tag.toByteArray();

        if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
            try (OutputStream os = ctx.getContentResolver().openOutputStream(song.contentUri, "wt")) {
                if (os == null) throw new Exception("Android bloqueó la escritura; concede permiso primero");
                os.write(newTag);
                os.write(oldBytes, audioOffset, oldBytes.length - audioOffset);
                os.flush();
                return true;
            }
        } else {
            File origFile = new File(song.path);
            File tmp = new File(origFile.getParentFile(), ".tmp_otbm_" + System.currentTimeMillis() + ".mp3");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(newTag);
                fos.write(oldBytes, audioOffset, oldBytes.length - audioOffset);
            }
            if (!tmp.renameTo(origFile)) {
                tmp.delete();
                throw new Exception("No se pudo guardar el archivo MP3");
            }
            return true;
        }
    }

    private static void writeRawFrame(ByteArrayOutputStream out, String id, byte[] body) throws Exception {
        out.write(id.getBytes(StandardCharsets.ISO_8859_1));
        int len = body.length;
        out.write((len >> 24) & 0xFF);
        out.write((len >> 16) & 0xFF);
        out.write((len >> 8) & 0xFF);
        out.write(len & 0xFF);
        out.write(0x00);
        out.write(0x00);
        out.write(body);
    }

    private static int readSynchSafe(byte[] b, int off) {
        return ((b[off] & 0x7F) << 21) | ((b[off + 1] & 0x7F) << 14)
                | ((b[off + 2] & 0x7F) << 7) | (b[off + 3] & 0x7F);
    }

    private static void writeSynchSafe(ByteArrayOutputStream out, int val) {
        out.write((val >> 21) & 0x7F);
        out.write((val >> 14) & 0x7F);
        out.write((val >> 7) & 0x7F);
        out.write(val & 0x7F);
    }

    private static int readInt32(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }

    private static byte[] readAll(InputStream is) throws Exception {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            try { is.close(); } catch (Exception ignored) {}
        }
    }
}
