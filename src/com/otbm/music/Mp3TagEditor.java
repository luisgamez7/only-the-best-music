package com.otbm.music;

import android.content.Context;
import android.net.Uri;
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
 * Editor real de etiquetas ID3v2.3 y carátula incrustada (APIC) para archivos MP3 en Java puro.
 * Permite que los cambios (Título, Artista, Álbum, Género, Año y Portada) viajen DENTRO del archivo.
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

    public static boolean writeTagsToMp3(Context ctx, Song song, Tags tags) throws Exception {
        if (song == null || song.path == null || !song.path.toLowerCase().endsWith(".mp3")) {
            throw new Exception("La edición incrustada solo aplica a archivos .mp3");
        }
        File origFile = new File(song.path);
        byte[] oldBytes;
        if (origFile.exists() && origFile.canRead()) {
            oldBytes = readAll(new FileInputStream(origFile));
        } else if (song.contentUri != null) {
            try (InputStream is = ctx.getContentResolver().openInputStream(song.contentUri)) {
                if (is == null) throw new Exception("No se pudo leer el MP3");
                oldBytes = readAll(is);
            }
        } else {
            throw new Exception("Archivo no accesible");
        }

        // Calcula dónde empieza realmente el audio MP3 (saltando el encabezado ID3v2 anterior si existe)
        int audioOffset = 0;
        byte[] existingApic = null;
        if (oldBytes.length >= 10 && oldBytes[0] == 'I' && oldBytes[1] == 'D' && oldBytes[2] == '3') {
            int version = oldBytes[3] & 0xFF;
            int tagSize = readSynchSafe(oldBytes, 6);
            audioOffset = Math.min(oldBytes.length, 10 + tagSize);
            // Conserva la carátula incrustada existente si el usuario no eligió una nueva
            if (tags.coverJpeg == null && (version == 3 || version == 4)) {
                existingApic = extractApicFrameBytes(oldBytes, 10, audioOffset, version);
            }
        }

        byte[] newTag = buildId3v23Tag(tags, existingApic);
        // Escribe primero a archivo temporal y luego sobrescribe vía ContentResolver (compatible Scoped Storage)
        if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
            try (OutputStream os = ctx.getContentResolver().openOutputStream(song.contentUri, "wt")) {
                if (os == null) throw new Exception("Android bloqueó la escritura; concede permiso primero");
                os.write(newTag);
                os.write(oldBytes, audioOffset, oldBytes.length - audioOffset);
                os.flush();
                return true;
            }
        } else {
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

    private static byte[] buildId3v23Tag(Tags tags, byte[] preserveApicBody) throws Exception {
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        if (tags.title != null && !tags.title.isEmpty()) writeTextFrame(frames, "TIT2", tags.title);
        if (tags.artist != null && !tags.artist.isEmpty()) writeTextFrame(frames, "TPE1", tags.artist);
        if (tags.album != null && !tags.album.isEmpty()) writeTextFrame(frames, "TALB", tags.album);
        if (tags.genre != null && !tags.genre.isEmpty()) writeTextFrame(frames, "TCON", tags.genre);
        if (tags.year != null && !tags.year.isEmpty()) writeTextFrame(frames, "TYER", tags.year);

        if (tags.coverJpeg != null && tags.coverJpeg.length > 0) {
            ByteArrayOutputStream apic = new ByteArrayOutputStream();
            apic.write(0x00); // ISO-8859-1 para mime/desc
            apic.write("image/jpeg".getBytes(StandardCharsets.ISO_8859_1));
            apic.write(0x00);
            apic.write(0x03); // Front cover
            apic.write(0x00); // Empty description
            apic.write(tags.coverJpeg);
            writeRawFrame(frames, "APIC", apic.toByteArray());
        } else if (preserveApicBody != null && preserveApicBody.length > 0) {
            writeRawFrame(frames, "APIC", preserveApicBody);
        }

        byte[] body = frames.toByteArray();
        ByteArrayOutputStream tag = new ByteArrayOutputStream();
        tag.write('I');
        tag.write('D');
        tag.write('3');
        tag.write(0x03); // v2.3 (máxima compatibilidad Android / Windows / carros)
        tag.write(0x00);
        tag.write(0x00);
        writeSynchSafe(tag, body.length);
        tag.write(body);
        return tag.toByteArray();
    }

    private static void writeTextFrame(ByteArrayOutputStream out, String id, String text) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(0x01); // UTF-16 con BOM (compatible con acentos y ñ)
        body.write(0xFF);
        body.write(0xFE);
        body.write(text.getBytes(StandardCharsets.UTF_16LE));
        writeRawFrame(out, id, body.toByteArray());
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

    private static byte[] extractApicFrameBytes(byte[] d, int start, int end, int version) {
        int pos = start;
        while (pos + 10 <= end) {
            if (d[pos] == 0) break;
            String id = new String(d, pos, 4, StandardCharsets.ISO_8859_1);
            int size = (version == 4) ? readSynchSafe(d, pos + 4) : readInt32(d, pos + 4);
            pos += 10;
            if (size <= 0 || pos + size > end) break;
            if ("APIC".equals(id)) {
                byte[] copy = new byte[size];
                System.arraycopy(d, pos, copy, 0, size);
                return copy;
            }
            pos += size;
        }
        return null;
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
