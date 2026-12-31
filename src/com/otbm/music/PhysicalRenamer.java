package com.otbm.music;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.File;

/**
 * Capa 1 y Capa 2 de persistencia (v5.0):
 * - Renombra físicamente el archivo en el celular (ej. "Bryan Adams - Heaven.mp3")
 *   sin sobrescribir nunca otra canción existente.
 * - Escribe las etiquetas internas ID3v2.3 (TPE1 intérprete, TIT2 título) en archivos MP3
 *   respaldando primero las etiquetas originales.
 */
public final class PhysicalRenamer {

    public static class RenameResult {
        public boolean ok;
        public boolean physicalRenamed;
        public boolean tagsWritten;
        public boolean needsPermission;
        public String newPath = "";
        public String newFileName = "";
        public String error = "";
    }

    private PhysicalRenamer() {}

    public static RenameResult applyPhysicalAndTags(Context ctx, Prefs prefs, Song song,
                                                    String cleanArtist, String cleanTitle,
                                                    String fileBaseName, boolean doPhysicalRename) {
        RenameResult res = new RenameResult();
        if (ctx == null || song == null) {
            res.error = "Canción inválida";
            return res;
        }
        String ext = (song.extension != null && !song.extension.isEmpty()) ? song.extension : "mp3";
        String safeBase = NameCleaner.sanitizeFileName(fileBaseName);
        String targetFileName = safeBase + "." + ext;

        // Respaldo de etiquetas originales ANTES de tocar nada
        if (prefs != null) {
            prefs.saveOriginalTagBackup(song.id, song.artist, song.originalTitle, song.path);
        }

        // Capa 2: escribir etiquetas internas ID3v2.3 (TPE1 + TIT2) si es MP3
        if ("mp3".equalsIgnoreCase(ext)) {
            try {
                boolean wrote = Mp3TagEditor.writeArtistTitleToMp3(ctx, song, cleanArtist, cleanTitle);
                res.tagsWritten = wrote;
            } catch (SecurityException se) {
                res.needsPermission = true;
                res.error = "Android pidió permiso para modificar este archivo";
            } catch (Throwable t) {
                String msg = t.getMessage() != null ? t.getMessage().toLowerCase() : "";
                if (msg.contains("permis") || msg.contains("eacces") || msg.contains("bloque")) {
                    res.needsPermission = true;
                }
                res.error = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            }
        }

        // Capa 1: renombrar archivo físico en el celular
        if (doPhysicalRename) {
            try {
                String finalName = pickNonCollidingFileName(song.path, safeBase, ext);
                boolean renamed = false;
                String newPath = song.path;

                // Ruta A: MediaStore DISPLAY_NAME (ideal en Android 10-14, conserva el _ID de la canción!)
                if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
                    try {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, finalName);
                        if (!cleanTitle.isEmpty()) cv.put(MediaStore.Audio.Media.TITLE, cleanTitle);
                        if (!cleanArtist.isEmpty()) cv.put(MediaStore.Audio.Media.ARTIST, cleanArtist);
                        int updated = ctx.getContentResolver().update(song.contentUri, cv, null, null);
                        if (updated > 0) {
                            renamed = true;
                            if (song.path != null && !song.path.isEmpty()) {
                                File parent = new File(song.path).getParentFile();
                                if (parent != null) newPath = new File(parent, finalName).getAbsolutePath();
                            }
                        }
                    } catch (SecurityException se) {
                        res.needsPermission = true;
                    } catch (Throwable ignored) {}
                }

                // Ruta B: File.renameTo si está permitido directamente
                if (!renamed && song.path != null && !song.path.isEmpty()) {
                    File orig = new File(song.path);
                    if (orig.exists()) {
                        File dest = new File(orig.getParentFile(), finalName);
                        if (!orig.getAbsolutePath().equals(dest.getAbsolutePath())) {
                            if (orig.renameTo(dest)) {
                                renamed = true;
                                newPath = dest.getAbsolutePath();
                            }
                        } else {
                            renamed = true;
                        }
                    }
                }

                res.physicalRenamed = renamed;
                res.newPath = newPath;
                res.newFileName = renamed ? finalName : targetFileName;
                if (!renamed && !res.needsPermission && res.error.isEmpty()) {
                    res.error = "No se pudo renombrar físicamente (requiere permiso de Android)";
                }
            } catch (SecurityException se) {
                res.needsPermission = true;
                res.error = "Android pidió permiso para renombrar este archivo";
            } catch (Throwable t) {
                res.error = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            }
        }

        res.ok = !doPhysicalRename || res.physicalRenamed || res.tagsWritten;
        return res;
    }

    private static String pickNonCollidingFileName(String currentPath, String base, String ext) {
        String candidate = base + "." + ext;
        if (currentPath == null || currentPath.isEmpty()) return candidate;
        File cur = new File(currentPath);
        File parent = cur.getParentFile();
        if (parent == null) return candidate;
        if (cur.getName().equalsIgnoreCase(candidate)) return candidate;
        File test = new File(parent, candidate);
        if (!test.exists()) return candidate;
        for (int i = 2; i < 99; i++) {
            String next = base + " (" + i + ")." + ext;
            if (!new File(parent, next).exists() || cur.getName().equalsIgnoreCase(next)) {
                return next;
            }
        }
        return candidate;
    }

    /** Restaura un nombre de archivo anterior durante «Deshacer última limpieza». */
    public static boolean restorePhysicalName(Context ctx, Uri uri, String currentPath, String origPath, String origArtist, String origTitle) {
        try {
            if (origPath == null || origPath.trim().isEmpty()) return false;
            String origName = new File(origPath).getName();
            if (origName.isEmpty()) return false;
            if (uri != null && "content".equals(uri.getScheme())) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, origName);
                if (origTitle != null && !origTitle.isEmpty()) cv.put(MediaStore.Audio.Media.TITLE, origTitle);
                if (origArtist != null && !origArtist.isEmpty()) cv.put(MediaStore.Audio.Media.ARTIST, origArtist);
                if (ctx.getContentResolver().update(uri, cv, null, null) > 0) return true;
            }
            if (currentPath != null && !currentPath.isEmpty()) {
                File cur = new File(currentPath);
                File dest = new File(origPath);
                if (cur.exists() && !cur.getAbsolutePath().equals(dest.getAbsolutePath())) {
                    return cur.renameTo(dest);
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }
}
