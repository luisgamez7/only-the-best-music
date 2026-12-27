package com.otbm.music;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Gestor de Múltiples Colas Simultáneas estilo Musicolet (v4.0).
 * Hasta 8 colas independientes guardadas con su canción y milisegundo exacto:
 * cambia entre "Principal", "Gym", "Viaje", "Fiesta" sin perder el punto en ninguna.
 */
public class MultiQueueManager {
    private static final String PREFS = "otbm_multi_queues_v1";
    private static final String KEY_QUEUES = "queues_json";
    private static final String KEY_ACTIVE_ID = "active_queue_id";
    public static final int MAX_QUEUES = 8;

    public static class SavedQueue {
        public final long id;
        public String name;
        public List<Long> songIds;
        public int currentIndex;
        public int posMs;
        public long updatedAtMs;

        public SavedQueue(long id, String name, List<Long> songIds, int currentIndex, int posMs, long updatedAtMs) {
            this.id = id;
            this.name = (name == null || name.trim().isEmpty()) ? "Cola" : name.trim();
            this.songIds = songIds != null ? songIds : new ArrayList<Long>();
            this.currentIndex = Math.max(0, currentIndex);
            this.posMs = Math.max(0, posMs);
            this.updatedAtMs = updatedAtMs;
        }
    }

    public static long getActiveId(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_ACTIVE_ID, 1L);
    }

    public static void setActiveId(Context ctx, long id) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_ACTIVE_ID, id).apply();
    }

    public static List<SavedQueue> loadAll(Context ctx) {
        List<SavedQueue> out = new ArrayList<>();
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString(KEY_QUEUES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                List<Long> ids = new ArrayList<>();
                JSONArray sArr = o.optJSONArray("song_ids");
                if (sArr != null) {
                    for (int j = 0; j < sArr.length(); j++) ids.add(sArr.optLong(j));
                }
                out.add(new SavedQueue(
                        o.optLong("id", System.currentTimeMillis() + i),
                        o.optString("name", "Cola " + (i + 1)),
                        ids,
                        o.optInt("index", 0),
                        o.optInt("pos_ms", 0),
                        o.optLong("updated_at", 0L)));
            }
        } catch (Throwable ignored) {}
        if (out.isEmpty()) {
            SavedQueue def = new SavedQueue(1L, "Principal", new ArrayList<Long>(), 0, 0, System.currentTimeMillis());
            out.add(def);
            saveAll(ctx, out);
            setActiveId(ctx, 1L);
        }
        return out;
    }

    public static void saveAll(Context ctx, List<SavedQueue> list) {
        try {
            JSONArray arr = new JSONArray();
            for (SavedQueue q : list) {
                JSONObject o = new JSONObject();
                o.put("id", q.id);
                o.put("name", q.name);
                JSONArray sArr = new JSONArray();
                for (Long sid : q.songIds) sArr.put(sid);
                o.put("song_ids", sArr);
                o.put("index", q.currentIndex);
                o.put("pos_ms", q.posMs);
                o.put("updated_at", q.updatedAtMs);
                arr.put(o);
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_QUEUES, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static void snapshotCurrent(Context ctx, List<Song> queueSongs, int curIndex, int posMs) {
        List<SavedQueue> all = loadAll(ctx);
        long activeId = getActiveId(ctx);
        SavedQueue target = null;
        for (SavedQueue q : all) {
            if (q.id == activeId) { target = q; break; }
        }
        if (target == null) {
            target = all.get(0);
            setActiveId(ctx, target.id);
        }
        List<Long> ids = new ArrayList<>();
        if (queueSongs != null) {
            for (Song s : queueSongs) {
                if (s != null && s.id > 0) ids.add(s.id);
            }
        }
        target.songIds = ids;
        target.currentIndex = Math.max(0, Math.min(Math.max(0, ids.size() - 1), curIndex));
        target.posMs = Math.max(0, posMs);
        target.updatedAtMs = System.currentTimeMillis();
        saveAll(ctx, all);
    }

    public static SavedQueue createQueue(Context ctx, String name, List<Song> seedSongs) {
        List<SavedQueue> all = loadAll(ctx);
        if (all.size() >= MAX_QUEUES) return null;
        long newId = System.currentTimeMillis();
        List<Long> ids = new ArrayList<>();
        if (seedSongs != null) {
            for (Song s : seedSongs) {
                if (s != null && s.id > 0) ids.add(s.id);
            }
        }
        SavedQueue q = new SavedQueue(newId, name, ids, 0, 0, newId);
        all.add(q);
        saveAll(ctx, all);
        return q;
    }

    public static void renameQueue(Context ctx, long id, String newName) {
        if (newName == null || newName.trim().isEmpty()) return;
        List<SavedQueue> all = loadAll(ctx);
        for (SavedQueue q : all) {
            if (q.id == id) {
                q.name = newName.trim();
                break;
            }
        }
        saveAll(ctx, all);
    }

    public static boolean deleteQueue(Context ctx, long id) {
        List<SavedQueue> all = loadAll(ctx);
        if (all.size() <= 1) return false;
        boolean removed = false;
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).id == id) {
                all.remove(i);
                removed = true;
                break;
            }
        }
        if (removed) {
            if (getActiveId(ctx) == id) setActiveId(ctx, all.get(0).id);
            saveAll(ctx, all);
        }
        return removed;
    }
}
