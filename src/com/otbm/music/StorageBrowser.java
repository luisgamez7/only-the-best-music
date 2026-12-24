package com.otbm.music;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Detecta el almacenamiento interno, tarjetas SD y memorias USB OTG conectadas
 * para explorar carpetas directamente igual que en Files.
 */
public class StorageBrowser {

    public static class StorageRoot {
        public final String label;
        public final File dir;
        public final boolean removable;

        public StorageRoot(String label, File dir, boolean removable) {
            this.label = label;
            this.dir = dir;
            this.removable = removable;
        }
    }

    public static List<StorageRoot> getStorageRoots(Context context) {
        List<StorageRoot> roots = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        // Almacenamiento interno principal
        File primary = Environment.getExternalStorageDirectory();
        if (primary != null && primary.exists()) {
            roots.add(new StorageRoot("Almacenamiento interno", primary, false));
            seen.add(primary.getAbsolutePath());
        }

        // Volúmenes SD / USB mediante StorageManager (Android 11+)
        StorageManager sm = (StorageManager) context.getSystemService(Context.STORAGE_SERVICE);
        if (sm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                for (StorageVolume vol : sm.getStorageVolumes()) {
                    File d = vol.getDirectory();
                    if (d != null && d.exists() && seen.add(d.getAbsolutePath())) {
                        String desc = vol.getDescription(context);
                        String label = (desc != null && !desc.trim().isEmpty())
                                ? desc
                                : (vol.isRemovable() ? "Tarjeta SD / USB" : "Almacenamiento");
                        roots.add(new StorageRoot(label, d, vol.isRemovable()));
                    }
                }
            } catch (Exception ignored) {}
        }

        // Respaldo: deriva raíces de volúmenes removibles desde getExternalFilesDirs
        try {
            File[] extDirs = context.getExternalFilesDirs(null);
            if (extDirs != null) {
                for (File f : extDirs) {
                    if (f == null) continue;
                    String p = f.getAbsolutePath();
                    int idx = p.indexOf("/Android/");
                    if (idx > 0) {
                        File root = new File(p.substring(0, idx));
                        if (root.exists() && seen.add(root.getAbsolutePath())) {
                            roots.add(new StorageRoot("Tarjeta SD / USB (" + root.getName() + ")", root, true));
                        }
                    }
                }
            }
        } catch (Exception ignored) {}

        return roots;
    }

    public static List<File> listSubfolders(File dir) {
        List<File> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) return out;
        File[] children = dir.listFiles();
        if (children == null) return out;
        for (File f : children) {
            if (f.isDirectory() && !f.getName().startsWith(".")) {
                out.add(f);
            }
        }
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Song.compareNatural(a.getName(), b.getName());
            }
        });
        return out;
    }

    public static List<File> listAudioFiles(File dir) {
        List<File> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) return out;
        File[] children = dir.listFiles();
        if (children == null) return out;
        for (File f : children) {
            if (f.isFile()) {
                String ext = Song.extractExtension(f.getName(), f.getName());
                if (Song.isSupportedAudioExtension(ext)) {
                    out.add(f);
                }
            }
        }
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Song.compareNatural(a.getName(), b.getName());
            }
        });
        return out;
    }
}
