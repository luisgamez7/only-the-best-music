package com.otbm.music;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * EQ Paramétrico real + importador AutoEq / Equalizer APO (.txt) (v4.0).
 * Evalúa la respuesta exacta en frecuencia mediante filtros biquad RBJ (PK, LSC, HSC)
 * sobre las 10 bandas del DSP hardware / LibVLC con compensación de preamplificador.
 */
public class ParametricEqHelper {

    public static final String TYPE_PK = "PK";
    public static final String TYPE_LSC = "LSC";
    public static final String TYPE_HSC = "HSC";

    public static final double[] CENTER_FREQS_10 = {
        31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0
    };

    private static final String PREFS = "otbm_peq_prefs_v1";
    private static final String KEY_PROFILE = "active_peq_profile";

    public static class Band {
        public String type; // PK | LSC | HSC
        public float freqHz;
        public float gainDb;
        public float q;
        public boolean enabled;

        public Band(String type, float freqHz, float gainDb, float q, boolean enabled) {
            this.type = (TYPE_LSC.equalsIgnoreCase(type) || TYPE_HSC.equalsIgnoreCase(type))
                    ? type.toUpperCase(Locale.ROOT) : TYPE_PK;
            this.freqHz = Math.max(20f, Math.min(20000f, freqHz));
            this.gainDb = Math.max(-15f, Math.min(15f, gainDb));
            this.q = Math.max(0.2f, Math.min(12f, q));
            this.enabled = enabled;
        }
    }

    public static class Profile {
        public String name;
        public float preampDb;
        public List<Band> bands;

        public Profile(String name, float preampDb, List<Band> bands) {
            this.name = (name == null || name.trim().isEmpty()) ? "Paramétrico" : name.trim();
            this.preampDb = Math.max(-12f, Math.min(12f, preampDb));
            this.bands = bands != null ? bands : new ArrayList<Band>();
        }
    }

    private static final Pattern PREAMP_PAT = Pattern.compile("(?i)preamp\\s*:\\s*([+-]?\\d+(?:[.,]\\d+)?)\\s*db");
    private static final Pattern FILTER_PAT = Pattern.compile(
            "(?i)filter\\s*\\d+\\s*:\\s*(on|off)\\s+(pk|pkeq|lsc|ls|hsc|hs)\\s+fc\\s+(\\d+(?:[.,]\\d+)?)\\s*hz\\s+gain\\s+([+-]?\\d+(?:[.,]\\d+)?)\\s*db(?:\\s+q\\s+(\\d+(?:[.,]\\d+)?))?");

    public static Profile parseAutoEqText(String rawText, String fallbackName) {
        if (rawText == null || rawText.trim().isEmpty()) return null;
        float preamp = 0f;
        boolean hasPreamp = false;
        List<Band> bands = new ArrayList<>();

        for (String line : rawText.replace("\r\n", "\n").replace("\r", "\n").split("\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) continue;

            Matcher pm = PREAMP_PAT.matcher(t);
            if (pm.find()) {
                preamp = parseNum(pm.group(1), 0f);
                hasPreamp = true;
                continue;
            }
            Matcher fm = FILTER_PAT.matcher(t);
            if (fm.find()) {
                boolean on = "on".equalsIgnoreCase(fm.group(1));
                String rawType = fm.group(2).toUpperCase(Locale.ROOT);
                String type = TYPE_PK;
                if (rawType.startsWith("LS")) type = TYPE_LSC;
                else if (rawType.startsWith("HS")) type = TYPE_HSC;
                float fc = parseNum(fm.group(3), 1000f);
                float gain = parseNum(fm.group(4), 0f);
                float q = fm.group(5) != null ? parseNum(fm.group(5), 1.0f) : 0.71f;
                bands.add(new Band(type, fc, gain, q, on));
            }
        }
        if (bands.isEmpty()) return null;
        Profile p = new Profile(fallbackName, preamp, bands);
        if (!hasPreamp) {
            p.preampDb = computeSafePreampDb(p);
        }
        return p;
    }

    private static float parseNum(String s, float def) {
        try { return Float.parseFloat(s.replace(',', '.')); }
        catch (Throwable t) { return def; }
    }

    public static float computeSafePreampDb(Profile p) {
        if (p == null || p.bands == null || p.bands.isEmpty()) return 0f;
        float maxBoost = 0f;
        for (double f : CENTER_FREQS_10) {
            double db = evalTotalDb(p.bands, f);
            if (db > maxBoost) maxBoost = (float) db;
        }
        return maxBoost > 0.2f ? Math.max(-12f, -maxBoost) : 0f;
    }

    /** Convierte un perfil paramétrico / AutoEq a 10 bandas en millibels (−1200..+1200 mB). */
    public static short[] to10BandCurveMb(Profile p) {
        short[] out = new short[10];
        if (p == null || p.bands == null) return out;
        for (int i = 0; i < 10; i++) {
            double db = evalTotalDb(p.bands, CENTER_FREQS_10[i]);
            double clamped = Math.max(-12.0, Math.min(12.0, db));
            out[i] = (short) Math.round(clamped * 100.0);
        }
        return out;
    }

    /** Respuesta total en magnitud (dB) de todos los filtros biquad en una frecuencia dada. */
    public static double evalTotalDb(List<Band> bands, double fHz) {
        double sum = 0.0;
        for (Band b : bands) {
            if (b == null || !b.enabled || Math.abs(b.gainDb) < 0.01f) continue;
            sum += evalBandDb(b, fHz, 48000.0);
        }
        return sum;
    }

    private static double evalBandDb(Band b, double f, double fs) {
        double a = Math.pow(10.0, b.gainDb / 40.0);
        double w0 = 2.0 * Math.PI * Math.min(f, fs * 0.49) / fs;
        double wc = 2.0 * Math.PI * Math.min(b.freqHz, fs * 0.49) / fs;
        double cosWc = Math.cos(wc);
        double sinWc = Math.sin(wc);
        double q = Math.max(0.2, b.q);
        double alpha = sinWc / (2.0 * q);

        double b0, b1, b2, a0, a1, a2;
        if (TYPE_LSC.equals(b.type)) {
            double sqrtA2Alpha = 2.0 * Math.sqrt(a) * alpha;
            b0 = a * ((a + 1.0) - (a - 1.0) * cosWc + sqrtA2Alpha);
            b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosWc);
            b2 = a * ((a + 1.0) - (a - 1.0) * cosWc - sqrtA2Alpha);
            a0 = (a + 1.0) + (a - 1.0) * cosWc + sqrtA2Alpha;
            a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosWc);
            a2 = (a + 1.0) + (a - 1.0) * cosWc - sqrtA2Alpha;
        } else if (TYPE_HSC.equals(b.type)) {
            double sqrtA2Alpha = 2.0 * Math.sqrt(a) * alpha;
            b0 = a * ((a + 1.0) + (a - 1.0) * cosWc + sqrtA2Alpha);
            b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosWc);
            b2 = a * ((a + 1.0) + (a - 1.0) * cosWc - sqrtA2Alpha);
            a0 = (a + 1.0) - (a - 1.0) * cosWc + sqrtA2Alpha;
            a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosWc);
            a2 = (a + 1.0) - (a - 1.0) * cosWc - sqrtA2Alpha;
        } else {
            // Peaking EQ
            b0 = 1.0 + alpha * a;
            b1 = -2.0 * cosWc;
            b2 = 1.0 - alpha * a;
            a0 = 1.0 + alpha / a;
            a1 = -2.0 * cosWc;
            a2 = 1.0 - alpha / a;
        }

        double cosW = Math.cos(w0);
        double sinW = Math.sin(w0);
        double cos2W = Math.cos(2.0 * w0);
        double sin2W = Math.sin(2.0 * w0);

        double numRe = b0 + b1 * cosW + b2 * cos2W;
        double numIm = -(b1 * sinW + b2 * sin2W);
        double denRe = a0 + a1 * cosW + a2 * cos2W;
        double denIm = -(a1 * sinW + a2 * sin2W);

        double magSq = (numRe * numRe + numIm * numIm) / Math.max(1e-12, denRe * denRe + denIm * denIm);
        return 10.0 * Math.log10(Math.max(1e-12, magSq));
    }

    public static List<Profile> getBuiltInPresets() {
        List<Profile> list = new ArrayList<>();
        // 1) V-Shape Hi-Fi
        List<Band> v = new ArrayList<>();
        v.add(new Band(TYPE_LSC, 85f, 4.5f, 0.71f, true));
        v.add(new Band(TYPE_PK, 650f, -1.8f, 1.1f, true));
        v.add(new Band(TYPE_PK, 3500f, 2.2f, 1.2f, true));
        v.add(new Band(TYPE_HSC, 9500f, 3.8f, 0.71f, true));
        list.add(new Profile("V-Shape Hi-Fi", -4.0f, v));

        // 2) Vocal / Podcast cristalino
        List<Band> voc = new ArrayList<>();
        voc.add(new Band(TYPE_LSC, 110f, -3.5f, 0.71f, true));
        voc.add(new Band(TYPE_PK, 1800f, 3.2f, 1.1f, true));
        voc.add(new Band(TYPE_PK, 3200f, 2.4f, 1.3f, true));
        voc.add(new Band(TYPE_HSC, 11000f, 1.2f, 0.71f, true));
        list.add(new Profile("Vocal / Podcast", -3.0f, voc));

        // 3) Sub-Bass limpio
        List<Band> bass = new ArrayList<>();
        bass.add(new Band(TYPE_LSC, 75f, 6.2f, 0.75f, true));
        bass.add(new Band(TYPE_PK, 240f, -1.5f, 1.2f, true));
        bass.add(new Band(TYPE_PK, 4500f, 1.0f, 1.0f, true));
        list.add(new Profile("Sub-Bass limpio", -5.5f, bass));

        // 4) Brillo y detalle
        List<Band> air = new ArrayList<>();
        air.add(new Band(TYPE_PK, 2500f, 1.8f, 1.0f, true));
        air.add(new Band(TYPE_PK, 6000f, 2.8f, 1.2f, true));
        air.add(new Band(TYPE_HSC, 10500f, 4.5f, 0.71f, true));
        list.add(new Profile("Brillo y detalle", -4.2f, air));

        // 5) Noche suave (menos fatiga)
        List<Band> night = new ArrayList<>();
        night.add(new Band(TYPE_LSC, 95f, 2.2f, 0.71f, true));
        night.add(new Band(TYPE_PK, 3000f, -2.5f, 1.0f, true));
        night.add(new Band(TYPE_HSC, 8000f, -3.0f, 0.71f, true));
        list.add(new Profile("Noche suave", -2.0f, night));

        // 6) Estudio plano
        List<Band> flat = new ArrayList<>();
        flat.add(new Band(TYPE_PK, 60f, 0f, 1.0f, true));
        flat.add(new Band(TYPE_PK, 1000f, 0f, 1.0f, true));
        flat.add(new Band(TYPE_PK, 8000f, 0f, 1.0f, true));
        list.add(new Profile("Estudio plano", 0f, flat));

        return list;
    }

    public static void saveActive(Context ctx, Profile p) {
        if (ctx == null || p == null) return;
        try {
            JSONObject root = new JSONObject();
            root.put("name", p.name);
            root.put("preamp", p.preampDb);
            JSONArray arr = new JSONArray();
            for (Band b : p.bands) {
                JSONObject o = new JSONObject();
                o.put("type", b.type);
                o.put("freq", b.freqHz);
                o.put("gain", b.gainDb);
                o.put("q", b.q);
                o.put("on", b.enabled);
                arr.put(o);
            }
            root.put("bands", arr);
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_PROFILE, root.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static Profile loadActive(Context ctx) {
        if (ctx == null) return null;
        try {
            String raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PROFILE, "");
            if (raw == null || raw.isEmpty()) return null;
            JSONObject root = new JSONObject(raw);
            JSONArray arr = root.optJSONArray("bands");
            List<Band> bands = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    bands.add(new Band(
                            o.optString("type", TYPE_PK),
                            (float) o.optDouble("freq", 1000.0),
                            (float) o.optDouble("gain", 0.0),
                            (float) o.optDouble("q", 1.0),
                            o.optBoolean("on", true)));
                }
            }
            if (bands.isEmpty()) return null;
            return new Profile(root.optString("name", "Paramétrico"),
                    (float) root.optDouble("preamp", 0.0), bands);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
