package com.otbm.music;

import android.content.ContentValues;
import android.content.Context;
import android.provider.MediaStore;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Editor universal de etiquetas (v3.4 — Bloque 4):
 * - MP3: ID3v2.3 completo (vía Mp3TagEditor) conservando carátula y letras.
 * - FLAC: Reescribe el bloque real VORBIS_COMMENT conservando STREAMINFO, PICTURE y audio intacto.
 * - M4A/MP4 y otros: Actualiza MediaStore y la base de datos local (aviso honesto sobre átomos MP4).
 */
public class UniversalTagEditor {

    public static class BatchFields {
        public String artist = ""; // vacío = no modificar
        public String album = "";
        public String genre = "";
        public String year = "";
    }

    public static String applyToSong(Context ctx, Song song, BatchFields fields) throws Exception {
        if (song == null || fields == null) throw new Exception("Datos inválidos");
        String ext = song.extension != null ? song.extension.toLowerCase(Locale.ROOT) : "";

        // 1) Actualiza base de datos local inmediatamente
        LibraryDb db = LibraryDb.get(ctx);
        String newArtist = !fields.artist.isEmpty() ? fields.artist : song.artist;
        String newAlbum = !fields.album.isEmpty() ? fields.album : song.album;
        String newGenre = !fields.genre.isEmpty() ? fields.genre : song.genre;
        db.updateSongMetadataLocal(song.id, newArtist, newAlbum, newGenre);

        // 2) Escribe dentro del archivo según formato
        if ("mp3".equals(ext)) {
            Mp3TagEditor.Tags t = new Mp3TagEditor.Tags();
            t.title = song.title;
            t.artist = newArtist;
            t.album = newAlbum;
            t.genre = newGenre;
            t.year = fields.year;
            Mp3TagEditor.writeTagsToMp3(ctx, song, t);
            return "mp3";
        } else if ("flac".equals(ext)) {
            writeFlacVorbisComments(ctx, song, fields);
            return "flac";
        } else {
            // M4A/MP4/OGG: intenta actualizar MediaStore directamente (funciona sin riesgo en contenedores MP4)
            if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
                try {
                    ContentValues cv = new ContentValues();
                    if (!fields.artist.isEmpty()) cv.put(MediaStore.Audio.Media.ARTIST, fields.artist);
                    if (!fields.album.isEmpty()) cv.put(MediaStore.Audio.Media.ALBUM, fields.album);
                    if (!fields.year.isEmpty()) {
                        try { cv.put(MediaStore.Audio.Media.YEAR, Integer.parseInt(fields.year)); } catch (Exception ignored) {}
                    }
                    if (cv.size() > 0) ctx.getContentResolver().update(song.contentUri, cv, null, null);
                } catch (Exception ignored) {}
            }
            return "m4a_db";
        }
    }

    /**
     * Reescribe de forma limpia y segura el bloque VORBIS_COMMENT (tipo 4) de un archivo FLAC,
     * preservando intactos STREAMINFO, PICTURE, SEEKTABLE y todos los frames de audio.
     */
    private static void writeFlacVorbisComments(Context ctx, Song song, BatchFields fields) throws Exception {
        byte[] oldBytes = readAllBytes(ctx, song);
        if (oldBytes.length < 42 || oldBytes[0] != 'f' || oldBytes[1] != 'L'
                || oldBytes[2] != 'a' || oldBytes[3] != 'C') {
            throw new Exception("Archivo FLAC inválido");
        }

        List<byte[]> keptBlocks = new ArrayList<>();
        List<Integer> keptTypes = new ArrayList<>();
        Map<String, String> comments = new LinkedHashMap<>();
        String vendor = "OnlyTheBestMusic";

        int pos = 4;
        boolean isLast = false;
        while (!isLast && pos + 4 <= oldBytes.length) {
            int hdr = oldBytes[pos] & 0xFF;
            isLast = (hdr & 0x80) != 0;
            int blockType = hdr & 0x7F;
            int len = ((oldBytes[pos + 1] & 0xFF) << 16) | ((oldBytes[pos + 2] & 0xFF) << 8) | (oldBytes[pos + 3] & 0xFF);
            pos += 4;
            if (pos + len > oldBytes.length) break;

            if (blockType == 4) {
                // Parse Vorbis Comment existente para no perder etiquetas que el usuario dejó vacías
                int p = pos;
                if (p + 4 <= pos + len) {
                    int vLen = readLE32(oldBytes, p);
                    p += 4;
                    if (vLen >= 0 && p + vLen <= pos + len) {
                        vendor = new String(oldBytes, p, vLen, StandardCharsets.UTF_8);
                        p += vLen;
                    }
                }
                if (p + 4 <= pos + len) {
                    int count = readLE32(oldBytes, p);
                    p += 4;
                    for (int i = 0; i < count && p + 4 <= pos + len; i++) {
                        int cLen = readLE32(oldBytes, p);
                        p += 4;
                        if (cLen < 0 || p + cLen > pos + len) break;
                        String kv = new String(oldBytes, p, cLen, StandardCharsets.UTF_8);
                        p += cLen;
                        int eq = kv.indexOf('=');
                        if (eq > 0) {
                            comments.put(kv.substring(0, eq).toUpperCase(Locale.ROOT), kv.substring(eq + 1));
                        }
                    }
                }
            } else if (blockType != 1) { // ignora PADDING antiguo
                byte[] copy = new byte[len];
                System.arraycopy(oldBytes, pos, copy, 0, len);
                keptBlocks.add(copy);
                keptTypes.add(blockType);
            }
            pos += len;
        }
        int audioOffset = pos;

        if (!fields.artist.isEmpty()) comments.put("ARTIST", fields.artist);
        if (!fields.album.isEmpty()) comments.put("ALBUM", fields.album);
        if (!fields.genre.isEmpty()) comments.put("GENRE", fields.genre);
        if (!fields.year.isEmpty()) comments.put("DATE", fields.year);

        ByteArrayOutputStream vc = new ByteArrayOutputStream();
        byte[] vBytes = vendor.getBytes(StandardCharsets.UTF_8);
        writeLE32(vc, vBytes.length);
        vc.write(vBytes);
        writeLE32(vc, comments.size());
        for (Map.Entry<String, String> e : comments.entrySet()) {
            byte[] line = (e.getKey() + "=" + e.getValue()).getBytes(StandardCharsets.UTF_8);
            writeLE32(vc, line.length);
            vc.write(line);
        }
        byte[] vcBytes = vc.toByteArray();
        keptBlocks.add(vcBytes);
        keptTypes.add(4);

        ByteArrayOutputStream outHdr = new ByteArrayOutputStream();
        outHdr.write('f');
        outHdr.write('L');
        outHdr.write('a');
        outHdr.write('C');
        for (int i = 0; i < keptBlocks.size(); i++) {
            boolean last = (i == keptBlocks.size() - 1);
            int type = keptTypes.get(i) & 0x7F;
            byte[] data = keptBlocks.get(i);
            outHdr.write((last ? 0x80 : 0x00) | type);
            outHdr.write((data.length >> 16) & 0xFF);
            outHdr.write((data.length >> 8) & 0xFF);
            outHdr.write(data.length & 0xFF);
            outHdr.write(data);
        }
        byte[] newHdr = outHdr.toByteArray();

        if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
            try (OutputStream os = ctx.getContentResolver().openOutputStream(song.contentUri, "wt")) {
                if (os == null) throw new Exception("Sin permiso de escritura sobre el FLAC");
                os.write(newHdr);
                os.write(oldBytes, audioOffset, oldBytes.length - audioOffset);
                os.flush();
            }
        } else {
            File orig = new File(song.path);
            File tmp = new File(orig.getParentFile(), ".tmp_otbm_" + System.currentTimeMillis() + ".flac");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(newHdr);
                fos.write(oldBytes, audioOffset, oldBytes.length - audioOffset);
            }
            if (!tmp.renameTo(orig)) {
                tmp.delete();
                throw new Exception("No se pudo guardar el FLAC");
            }
        }
    }

    private static byte[] readAllBytes(Context ctx, Song song) throws Exception {
        InputStream is = null;
        try {
            File f = new File(song.path);
            if (f.exists() && f.canRead()) is = new FileInputStream(f);
            else if (song.contentUri != null) is = ctx.getContentResolver().openInputStream(song.contentUri);
            if (is == null) throw new Exception("No se pudo leer el archivo");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            if (is != null) try { is.close(); } catch (Exception ignored) {}
        }
    }

    private static int readLE32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    private static void writeLE32(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }
}
