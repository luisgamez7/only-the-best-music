package com.otbm.music;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Cola de pedidos del Modo DJ / Cabina de Pedidos (v3.6 — Bloque 6).
 * Guarda cada canción pedida, quién la pidió (opcional), si ya sonó y su orden exacto.
 */
public class DjRequest {
    private static final String PREFS_NAME = "otbm_dj_prefs";
    private static final String KEY_QUEUE = "dj_request_queue_v1";
    private static final String KEY_AUTO_PLAY_NEXT = "dj_auto_play_next";

    public final long songId;
    public String requester;
    public boolean played;
    public final long addedAtMs;

    public DjRequest(long songId, String requester, boolean played, long addedAtMs) {
        this.songId = songId;
        this.requester = requester == null ? "" : requester.trim();
        this.played = played;
        this.addedAtMs = addedAtMs;
    }

    public static List<DjRequest> load(Context ctx, Map<Long, Song> songById) {
        List<DjRequest> out = new ArrayList<>();
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String raw = sp.getString(KEY_QUEUE, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                long id = o.optLong("song_id", -1L);
                if (id <= 0) continue;
                if (songById != null && !songById.isEmpty() && !songById.containsKey(id)) continue;
                out.add(new DjRequest(
                        id,
                        o.optString("requester", ""),
                        o.optBoolean("played", false),
                        o.optLong("added_at", System.currentTimeMillis())
                ));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static void save(Context ctx, List<DjRequest> list) {
        try {
            JSONArray arr = new JSONArray();
            if (list != null) {
                for (DjRequest r : list) {
                    if (r == null || r.songId <= 0) continue;
                    JSONObject o = new JSONObject();
                    o.put("song_id", r.songId);
                    o.put("requester", r.requester == null ? "" : r.requester);
                    o.put("played", r.played);
                    o.put("added_at", r.addedAtMs);
                    arr.put(o);
                }
            }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_QUEUE, arr.toString())
                    .apply();
        } catch (Throwable ignored) {}
    }

    public static boolean isAutoPlayRequests(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_PLAY_NEXT, true);
    }

    public static void setAutoPlayRequests(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_AUTO_PLAY_NEXT, enabled)
                .apply();
    }
}
