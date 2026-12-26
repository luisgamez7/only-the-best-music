package com.otbm.music;

import android.content.Context;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONObject;

/**
 * Detector estricto y traductor opcional bajo demanda de títulos EN → ES (v3.8).
 * Reglas:
 * - Solo evalúa y traduce el TÍTULO de la canción; jamás toca artista, álbum, letra ni archivos.
 * - Prefiere falsos negativos antes que falsos positivos en títulos en español o mixtos (Spanglish).
 * - Cero ML Kit / cero dependencias pesadas: caché SQLite + fallback online gratuito + glosario offline ligero.
 */
public class TitleTranslator {

    public static class Result {
        public final String translated;
        public final String source; // "cache" | "online" | "local"
        public Result(String translated, String source) {
            this.translated = translated != null ? translated : "";
            this.source = source != null ? source : "local";
        }
    }

    public interface Callback {
        void onResult(Result result);
    }

    private static final String SPANISH_CHARS = "ñáéíóúü¿¡";

    // Palabras exclusivamente o fuertemente españolas (excluye 'me', 'no', 'on', 'so', 'in', 'a', 'la' ambiguas)
    private static final Set<String> SPANISH_STOP = new HashSet<>(Arrays.asList(
            "el", "los", "las", "del", "que", "con", "por", "para", "sin", "tu", "tus", "mis", "sus",
            "un", "una", "unos", "unas", "como", "cuando", "donde", "nunca", "siempre", "contigo",
            "conmigo", "quiero", "quiere", "querer", "amor", "corazon", "noche", "noches", "vida",
            "solo", "sola", "mas", "esta", "este", "estos", "estas", "ese", "esa", "esos", "esas",
            "yo", "soy", "eres", "estoy", "pero", "porque", "todo", "todos", "toda", "todas", "nada",
            "bien", "cielo", "bailando", "baila", "bailar", "beso", "besos", "loco", "loca", "nos",
            "voy", "vas", "vamos", "era", "fue", "entre", "hasta", "sobre", "hacia", "desde", "dios",
            "dia", "dias", "mujer", "hombre", "ojos", "manos", "alma", "sueno", "suenos", "lagrimas",
            "adios", "hola", "gracias", "perdona", "perdon", "dime", "ven", "mira", "oye", "calma",
            "calor", "frio", "sombra", "luna", "estrella", "estrellas", "flor", "flores", "viento",
            "camino", "verdad", "mentira", "destino", "despacio", "despacito", "bonito", "bonita",
            "linda", "lindo", "negra", "negro", "blanca", "blanco", "roja", "rojo", "azul", "verde",
            "tienes", "tengo", "sabes", "puedo", "quisiera", "ahora", "ayer", "manana", "jamas",
            "nadie", "alguien", "algo", "mucho", "poco", "tanto", "aqui", "alla", "dentro", "fuera",
            "arriba", "abajo", "juntos", "lejos", "cerca", "fuerte", "suave", "dulce", "triste",
            "feliz", "vivo", "viva", "muerto", "muerta", "sangre", "tiempo", "mundo", "casa", "calle",
            "playa", "fiesta", "verano", "invierno", "fuego", "lluvia", "sol", "mar", "rio", "ciudad",
            "reina", "rey", "bebe", "nena", "papi", "mami", "chica", "chico", "amiga", "amigo",
            "vuelve", "espera", "dejame", "dame", "toma", "canta", "llora", "rie", "siente", "siento",
            "tuya", "tuyo", "mia", "mio", "otra", "otro", "misma", "mismo", "nuevo", "nueva", "viejo",
            "vieja", "bueno", "buena", "malo", "mala", "grande", "pequeno", "ella", "ellos", "ellas",
            "esto", "eso", "aqui", "alli", "hoy", "tarde", "temprano", "nuestro", "nuestra", "sino"
    ));

    private static final Set<String> ENGLISH_FUNC = new HashSet<>(Arrays.asList(
            "the", "of", "in", "on", "at", "to", "for", "with", "from", "by", "about", "into",
            "through", "over", "after", "under", "again", "before", "between", "without", "out",
            "up", "down", "off", "away", "back", "around", "my", "your", "our", "his", "her", "its",
            "their", "this", "that", "these", "those", "is", "are", "was", "were", "be", "been",
            "being", "have", "has", "had", "do", "does", "did", "will", "would", "shall", "should",
            "can", "could", "may", "might", "must", "and", "but", "or", "if", "when", "where", "why",
            "how", "what", "which", "who", "whom", "you", "he", "she", "it", "we", "they", "him",
            "them", "us", "not", "never", "always", "all", "some", "any", "every", "each", "just",
            "only", "even", "still", "already", "yet", "more", "most", "much", "many", "too", "very",
            "here", "there", "now", "then", "forever", "tonight", "yesterday", "tomorrow", "today",
            "don't", "can't", "won't", "i'm", "you're", "we're", "they're", "it's", "that's",
            "ain't", "i'll", "you'll", "we'll", "i've", "you've", "didn't", "wouldn't", "couldn't",
            "shouldn't", "isn't", "aren't", "wasn't", "weren't", "let's", "gonna", "wanna", "gotta"
    ));

    // Glosario compacto EN → ES para títulos musicales frecuentes (fallback 100% offline, ~0 KB extra)
    private static final Map<String, String> PHRASES = new HashMap<>();
    private static final Map<String, String> WORDS = new HashMap<>();

    static {
        PHRASES.put("i will always love you", "siempre te amaré");
        PHRASES.put("shape of you", "tu forma");
        PHRASES.put("blinding lights", "luces cegadoras");
        PHRASES.put("bohemian rhapsody", "rapsodia bohemia");
        PHRASES.put("stand by me", "quédate a mi lado");
        PHRASES.put("take me home", "llévame a casa");
        PHRASES.put("take me to church", "llévame a la iglesia");
        PHRASES.put("don't stop me now", "no me detengas ahora");
        PHRASES.put("smells like teen spirit", "huele a espíritu adolescente");
        PHRASES.put("sweet child o' mine", "dulce niña mía");
        PHRASES.put("hotel california", "hotel california");
        PHRASES.put("rolling in the deep", "cayendo en lo profundo");
        PHRASES.put("someone like you", "alguien como tú");
        PHRASES.put("hello from the other side", "hola desde el otro lado");
        PHRASES.put("all of me", "todo de mí");
        PHRASES.put("let it be", "déjalo ser");
        PHRASES.put("let her go", "déjala ir");
        PHRASES.put("in the end", "al final");
        PHRASES.put("counting stars", "contando estrellas");
        PHRASES.put("thinking out loud", "pensando en voz alta");
        PHRASES.put("nothing else matters", "nada más importa");
        PHRASES.put("wonderful world", "mundo maravilloso");
        PHRASES.put("my heart will go on", "mi corazón seguirá adelante");
        PHRASES.put("no tears left to cry", "no quedan lágrimas por llorar");
        PHRASES.put("bad guy", "chico malo");
        PHRASES.put("save your tears", "guarda tus lágrimas");
        PHRASES.put("midnight city", "ciudad de medianoche");
        PHRASES.put("time after time", "una y otra vez");
        PHRASES.put("we are the champions", "somos los campeones");
        PHRASES.put("billie jean", "billie jean");
        PHRASES.put("stairway to heaven", "escalera al cielo");
        PHRASES.put("paint it black", "píntalo de negro");
        PHRASES.put("born to run", "nacido para correr");
        PHRASES.put("dance monkey", "baila mono");
        PHRASES.put("cheap thrills", "emociones baratas");
        PHRASES.put("don't start now", "no empieces ahora");
        PHRASES.put("break my heart", "rómpeme el corazón");
        PHRASES.put("stay with me", "quédate conmigo");
        PHRASES.put("love story", "historia de amor");
        PHRASES.put("blank space", "espacio en blanco");
        PHRASES.put("cruel summer", "verano cruel");
        PHRASES.put("anti-hero", "antihéroe");

        String[][] w = {
            {"the", "el"}, {"a", "un"}, {"an", "un"}, {"of", "de"}, {"in", "en"}, {"on", "en"},
            {"at", "en"}, {"to", "a"}, {"for", "para"}, {"with", "con"}, {"without", "sin"},
            {"from", "de"}, {"by", "por"}, {"about", "sobre"}, {"into", "en"}, {"over", "sobre"},
            {"under", "bajo"}, {"after", "después de"}, {"before", "antes de"}, {"between", "entre"},
            {"my", "mi"}, {"your", "tu"}, {"our", "nuestro"}, {"his", "su"}, {"her", "su"},
            {"their", "su"}, {"this", "este"}, {"that", "eso"}, {"i", "yo"}, {"you", "tú"},
            {"he", "él"}, {"she", "ella"}, {"it", "eso"}, {"we", "nosotros"}, {"they", "ellos"},
            {"me", "mí"}, {"us", "nosotros"}, {"them", "ellos"}, {"and", "y"}, {"but", "pero"},
            {"or", "o"}, {"if", "si"}, {"when", "cuando"}, {"where", "donde"}, {"why", "por qué"},
            {"how", "cómo"}, {"what", "qué"}, {"who", "quién"}, {"not", "no"}, {"never", "nunca"},
            {"always", "siempre"}, {"all", "todo"}, {"just", "solo"}, {"only", "solo"},
            {"still", "todavía"}, {"again", "otra vez"}, {"away", "lejos"}, {"back", "atrás"},
            {"home", "casa"}, {"now", "ahora"}, {"tonight", "esta noche"}, {"today", "hoy"},
            {"yesterday", "ayer"}, {"tomorrow", "mañana"}, {"forever", "para siempre"},
            {"love", "amor"}, {"loved", "amado"}, {"loving", "amando"}, {"lover", "amante"},
            {"heart", "corazón"}, {"hearts", "corazones"}, {"broken", "roto"}, {"break", "romper"},
            {"soul", "alma"}, {"mind", "mente"}, {"dream", "sueño"}, {"dreams", "sueños"},
            {"dreaming", "soñando"}, {"night", "noche"}, {"nights", "noches"}, {"day", "día"},
            {"days", "días"}, {"light", "luz"}, {"lights", "luces"}, {"dark", "oscuro"},
            {"darkness", "oscuridad"}, {"blinding", "cegadoras"}, {"shadow", "sombra"},
            {"shadows", "sombras"}, {"sun", "sol"}, {"moon", "luna"}, {"star", "estrella"},
            {"stars", "estrellas"}, {"sky", "cielo"}, {"heaven", "cielo"}, {"hell", "infierno"},
            {"fire", "fuego"}, {"rain", "lluvia"}, {"snow", "nieve"}, {"wind", "viento"},
            {"ocean", "océano"}, {"sea", "mar"}, {"river", "río"}, {"water", "agua"},
            {"world", "mundo"}, {"life", "vida"}, {"alive", "vivo"}, {"dead", "muerto"},
            {"die", "morir"}, {"death", "muerte"}, {"time", "tiempo"}, {"space", "espacio"},
            {"road", "camino"}, {"way", "camino"}, {"street", "calle"}, {"city", "ciudad"},
            {"house", "casa"}, {"room", "habitación"}, {"door", "puerta"}, {"window", "ventana"},
            {"eyes", "ojos"}, {"hands", "manos"}, {"face", "rostro"}, {"voice", "voz"},
            {"song", "canción"}, {"music", "música"}, {"dance", "bailar"}, {"dancing", "bailando"},
            {"sing", "cantar"}, {"singing", "cantando"}, {"cry", "llorar"}, {"crying", "llorando"},
            {"tears", "lágrimas"}, {"smile", "sonrisa"}, {"laugh", "reír"}, {"kiss", "beso"},
            {"touch", "toque"}, {"feel", "sentir"}, {"feeling", "sentimiento"}, {"hold", "sostener"},
            {"stay", "quedarse"}, {"leave", "irse"}, {"leaving", "partiendo"}, {"go", "ir"},
            {"going", "yendo"}, {"come", "venir"}, {"coming", "viniendo"}, {"run", "correr"},
            {"running", "corriendo"}, {"fly", "volar"}, {"flying", "volando"}, {"fall", "caer"},
            {"falling", "cayendo"}, {"rise", "levantarse"}, {"stand", "permanecer"}, {"walk", "caminar"},
            {"stop", "detener"}, {"start", "empezar"}, {"begin", "comenzar"}, {"end", "final"},
            {"wait", "esperar"}, {"waiting", "esperando"}, {"need", "necesitar"}, {"want", "querer"},
            {"know", "saber"}, {"think", "pensar"}, {"remember", "recordar"}, {"forget", "olvidar"},
            {"believe", "creer"}, {"hope", "esperanza"}, {"wish", "deseo"}, {"miss", "extrañar"},
            {"lost", "perdido"}, {"found", "encontrado"}, {"alone", "solo"}, {"together", "juntos"},
            {"good", "bueno"}, {"better", "mejor"}, {"best", "el mejor"}, {"bad", "malo"},
            {"sweet", "dulce"}, {"cold", "frío"}, {"hot", "caliente"}, {"warm", "cálido"},
            {"deep", "profundo"}, {"high", "alto"}, {"low", "bajo"}, {"fast", "rápido"},
            {"slow", "lento"}, {"hard", "duro"}, {"soft", "suave"}, {"true", "verdadero"},
            {"real", "real"}, {"free", "libre"}, {"wild", "salvaje"}, {"young", "joven"},
            {"old", "viejo"}, {"new", "nuevo"}, {"beautiful", "hermoso"}, {"pretty", "lindo"},
            {"happy", "feliz"}, {"sad", "triste"}, {"crazy", "loco"}, {"mad", "loco"},
            {"lonely", "solitario"}, {"empty", "vacío"}, {"full", "lleno"}, {"golden", "dorado"},
            {"black", "negro"}, {"white", "blanco"}, {"red", "rojo"}, {"blue", "azul"},
            {"green", "verde"}, {"yellow", "amarillo"}, {"purple", "morado"}, {"pink", "rosa"},
            {"silver", "plateado"}, {"baby", "bebé"}, {"boy", "chico"}, {"girl", "chica"},
            {"man", "hombre"}, {"woman", "mujer"}, {"king", "rey"}, {"queen", "reina"},
            {"angel", "ángel"}, {"devil", "diablo"}, {"ghost", "fantasma"}, {"hero", "héroe"},
            {"friend", "amigo"}, {"friends", "amigos"}, {"summer", "verano"}, {"winter", "invierno"},
            {"spring", "primavera"}, {"autumn", "otoño"}, {"morning", "mañana"}, {"midnight", "medianoche"},
            {"money", "dinero"}, {"power", "poder"}, {"pain", "dolor"}, {"peace", "paz"},
            {"war", "guerra"}, {"secret", "secreto"}, {"story", "historia"}, {"memory", "recuerdo"},
            {"memories", "recuerdos"}, {"magic", "magia"}, {"mirror", "espejo"}, {"shape", "forma"},
            {"save", "salvar"}, {"say", "decir"}, {"see", "ver"}, {"show", "mostrar"},
            {"make", "hacer"}, {"made", "hecho"}, {"take", "tomar"}, {"give", "dar"},
            {"keep", "guardar"}, {"let", "dejar"}, {"call", "llamar"}, {"tell", "decir"},
            {"find", "encontrar"}, {"lose", "perder"}, {"win", "ganar"}, {"play", "jugar"},
            {"work", "trabajo"}, {"sleep", "dormir"}, {"wake", "despertar"}, {"breathe", "respirar"},
            {"burn", "arder"}, {"burning", "ardiendo"}, {"shine", "brillar"}, {"shining", "brillando"},
            {"fade", "desvanecer"}, {"turn", "girar"}, {"move", "mover"}, {"change", "cambiar"},
            {"nothing", "nada"}, {"everything", "todo"}, {"something", "algo"}, {"someone", "alguien"},
            {"nobody", "nadie"}, {"everybody", "todos"}, {"anyone", "cualquiera"}, {"anyway", "de todos modos"},
            {"don't", "no"}, {"can't", "no puedo"}, {"won't", "no lo haré"}, {"i'm", "estoy"},
            {"you're", "eres"}, {"we're", "somos"}, {"it's", "es"}, {"that's", "eso es"},
            {"will", "va a"}, {"is", "es"}, {"are", "son"}, {"was", "fue"}, {"were", "fueron"}
        };
        for (String[] pair : w) WORDS.put(pair[0], pair[1]);
    }

    public static String cleanTitleForDetection(String rawTitle, String artist) {
        if (rawTitle == null) return "";
        String s = rawTitle.trim();
        // Quita extensiones si viniera de nombre de archivo
        s = s.replaceAll("(?i)\\.(mp3|flac|m4a|aac|ogg|opus|wav|wma|ape|wv|aiff|mp4|mkv)$", "");
        // Quita prefijos numéricos ("01 - ", "03. ")
        s = s.replaceAll("^\\d{1,3}\\s*[.\\-_]+\\s*", "");
        // Quita etiquetas entre paréntesis/corchetes comunes
        s = s.replaceAll("(?i)\\s*[\\(\\[][^\\)\\]]*(official|video|audio|lyric|hd|4k|hq|mv|remaster|remix|live|version|edit|acoustic|karaoke|instrumental|explicit|clean|feat\\.?|ft\\.?|prod\\.?|mp3)[^\\)\\]]*[\\)\\]]", " ");
        s = s.replaceAll("(?i)\\s+(feat\\.?|ft\\.)\\s+.*$", " ");
        // Si contiene "Artista - Título", intenta quitar el prefijo del artista
        if (artist != null && !artist.trim().isEmpty()) {
            String lowArt = artist.trim().toLowerCase(Locale.ROOT);
            int dash = s.indexOf(" - ");
            if (dash > 0 && s.substring(0, dash).trim().toLowerCase(Locale.ROOT).equals(lowArt)) {
                s = s.substring(dash + 3).trim();
            }
        }
        return s.replace('_', ' ').replaceAll("\\s+", " ").trim();
    }

    /**
     * Devuelve true SOLO cuando el título está estrictamente en inglés (cero señales de español/Spanglish).
     */
    public static boolean isStrictlyEnglishTitle(String rawTitle, String artist) {
        String clean = cleanTitleForDetection(rawTitle, artist);
        if (clean.length() < 3) return false;
        String low = clean.toLowerCase(Locale.ROOT);

        // Descarte inmediato si hay cualquier carácter típico del español
        for (int i = 0; i < low.length(); i++) {
            if (SPANISH_CHARS.indexOf(low.charAt(i)) >= 0) return false;
        }
        // Descarte si contiene caracteres no latinos
        boolean hasLatin = false;
        for (int i = 0; i < low.length(); i++) {
            char c = low.charAt(i);
            if (c >= 'a' && c <= 'z') hasLatin = true;
            else if (c > 127 && !Character.isWhitespace(c) && c != '\'' && c != '’' && c != '-' && c != '·') {
                return false;
            }
        }
        if (!hasLatin) return false;

        // Si coincide exactamente con una frase conocida en inglés
        if (PHRASES.containsKey(low)) return true;

        String[] tokens = low.replace('’', '\'').split("[^a-z']+");
        int meaningful = 0;
        int enHits = 0;
        for (String tok : tokens) {
            if (tok.isEmpty() || tok.length() == 1 && !tok.equals("i")) continue;
            meaningful++;
            // Cualquier palabra española excluye el título (evita falsos positivos en español y Spanglish)
            if (SPANISH_STOP.contains(tok)) return false;

            if (ENGLISH_FUNC.contains(tok) || WORDS.containsKey(tok)) {
                enHits++;
            } else if (tok.length() >= 4 && (tok.endsWith("ing") || tok.endsWith("tion")
                    || tok.endsWith("ness") || tok.endsWith("ight") || tok.endsWith("ould")
                    || tok.endsWith("less") || tok.endsWith("ful") || tok.endsWith("'s")
                    || tok.endsWith("'t") || tok.endsWith("'re") || tok.endsWith("'ll")
                    || tok.endsWith("'ve") || tok.endsWith("'m"))) {
                enHits++;
            } else if (tok.length() >= 4 && (tok.contains("th") || tok.contains("sh")
                    || tok.contains("wh") || tok.contains("ee") || tok.contains("oo")
                    || tok.contains("ck") || tok.contains("gh"))) {
                // Señal morfológica suave: solo cuenta si no choca con palabras comunes
                if (!tok.endsWith("a") && !tok.endsWith("o")) enHits++;
            }
        }
        if (meaningful == 0) return false;
        if (meaningful == 1) {
            // Para títulos de 1 sola palabra exige que esté en el diccionario inglés confirmado
            for (String tok : tokens) {
                if (WORDS.containsKey(tok)) return true;
            }
            return false;
        }
        // En títulos de 2+ palabras exige evidencia clara y proporcional
        return enHits >= 2 && (enHits * 1.0 / meaningful) >= 0.5;
    }

    public static void translateTitleAsync(final Context ctx, final LibraryDb db, final Song song, final Callback cb) {
        if (song == null || cb == null) return;
        final String clean = cleanTitleForDetection(song.title, song.artist);
        final String key = SearchHelper.normalize(clean);

        // 1) Caché SQLite instantánea (offline para siempre después de la 1.ª vez)
        String cached = db != null ? db.getTitleTranslation(key) : null;
        if (cached != null && !cached.trim().isEmpty()) {
            cb.onResult(new Result(cached.trim(), "cache"));
            return;
        }

        AppExecutors.io(new Runnable() {
            @Override public void run() {
                String online = fetchOnlineMyMemory(clean);
                if (online != null && !online.trim().isEmpty()
                        && !online.trim().equalsIgnoreCase(clean)) {
                    if (db != null) db.saveTitleTranslation(key, clean, online.trim(), "online");
                    final String fOut = online.trim();
                    AppExecutors.main(new Runnable() {
                        @Override public void run() { cb.onResult(new Result(fOut, "online")); }
                    });
                    return;
                }
                final String local = translateOfflineFallback(clean);
                AppExecutors.main(new Runnable() {
                    @Override public void run() { cb.onResult(new Result(local, "local")); }
                });
            }
        });
    }

    private static String fetchOnlineMyMemory(String text) {
        HttpURLConnection conn = null;
        try {
            String url = "https://api.mymemory.translated.net/get?q="
                    + URLEncoder.encode(text, "UTF-8") + "&langpair=en|es";
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(4500);
            conn.setRequestProperty("User-Agent", "OnlyTheBestMusic/3.8");
            if (conn.getResponseCode() != 200) return null;
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            JSONObject root = new JSONObject(sb.toString());
            JSONObject rd = root.optJSONObject("responseData");
            if (rd == null) return null;
            String out = rd.optString("translatedText", "").trim();
            if (out.isEmpty() || out.toUpperCase(Locale.ROOT).contains("MYMEMORY WARNING")) return null;
            return out;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String translateOfflineFallback(String clean) {
        String low = clean.toLowerCase(Locale.ROOT).replace('’', '\'');
        String phrase = PHRASES.get(low);
        if (phrase != null) return capitalizeFirst(phrase);

        String[] parts = low.split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String rawTok = parts[i];
            String bare = rawTok.replaceAll("^[^a-z']+|[^a-z']+$", "");
            String tr = WORDS.get(bare);
            if (sb.length() > 0) sb.append(' ');
            sb.append(tr != null ? tr : rawTok);
        }
        return capitalizeFirst(sb.toString().trim());
    }

    private static String capitalizeFirst(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.substring(0, 1).toUpperCase(Locale.getDefault()) + s.substring(1);
    }
}
