package com.otbm.music;

import android.content.Context;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Random;

/**
 * Servidor web ligero para control remoto en la misma red Wi-Fi (puerto 8080).
 * SOLO se activa cuando el usuario lo enciende manualmente y está protegido por un PIN de 4 dígitos.
 */
public class RemoteServer {

    public interface Controller {
        MusicService getMusicService();
        void onRemoteCommand(String cmd);
    }

    public static final int PORT = 8080;
    private final Context ctx;
    private final Controller controller;
    private final String pin;
    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread thread;

    public RemoteServer(Context ctx, Controller controller) {
        this.ctx = ctx.getApplicationContext();
        this.controller = controller;
        this.pin = String.format("%04d", new Random().nextInt(10000));
    }

    public String getPin() { return pin; }
    public boolean isRunning() { return running; }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    serverSocket = new ServerSocket(PORT);
                    while (running) {
                        final Socket client = serverSocket.accept();
                        new Thread(new Runnable() {
                            @Override public void run() { handle(client); }
                        }).start();
                    }
                } catch (Exception ignored) {
                } finally {
                    running = false;
                }
            }
        }, "otbm-remote-http");
        thread.start();
    }

    public void stop() {
        running = false;
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (Exception ignored) {}
            serverSocket = null;
        }
    }

    public String getLocalIp() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            for (NetworkInterface ni : Collections.list(ifaces)) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {}
        try {
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                int ip = wm.getConnectionInfo().getIpAddress();
                if (ip != 0) {
                    return (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF);
                }
            }
        } catch (Exception ignored) {}
        return "127.0.0.1";
    }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(4000);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String reqLine = in.readLine();
            if (reqLine == null || reqLine.isEmpty()) return;
            String[] parts = reqLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String path = parts.length > 1 ? parts[1] : "/";

            // Lee encabezados HTTP para saber el tamaño de Content-Length en subidas
            long contentLength = 0;
            String hdrLine;
            while ((hdrLine = in.readLine()) != null && !hdrLine.isEmpty()) {
                if (hdrLine.toLowerCase().startsWith("content-length:")) {
                    try { contentLength = Long.parseLong(hdrLine.substring(15).trim()); } catch (Exception ignored) {}
                }
            }

            if (path.startsWith("/api/")) {
                if (!path.contains("pin=" + pin)) {
                    sendResponse(s, "403 Forbidden", "application/json", "{\"error\":\"PIN incorrecto\"}");
                    return;
                }
                MusicService ms = controller.getMusicService();
                if ("POST".equalsIgnoreCase(method) && path.startsWith("/api/upload")) {
                    handleUpload(s, path, contentLength);
                    return;
                }
                if (path.startsWith("/api/download")) {
                    handleDownload(s, ms, path);
                    return;
                }
                if (path.startsWith("/api/manifest")) {
                    sendResponse(s, "200 OK", "application/json; charset=utf-8", buildManifestJson(ms));
                    return;
                }
                if (path.startsWith("/api/cmd")) {
                    String cmd = queryParam(path, "c");
                    String idxStr = queryParam(path, "i");
                    if (ms != null) {
                        if ("toggle".equals(cmd)) ms.togglePlayPause();
                        else if ("next".equals(cmd)) ms.playNext(false);
                        else if ("prev".equals(cmd)) ms.playPrevious();
                        else if ("fwd".equals(cmd)) ms.seekTo(ms.getCurrentPosition() + 10000);
                        else if ("rew".equals(cmd)) ms.seekTo(Math.max(0, ms.getCurrentPosition() - 10000));
                        else if ("volup".equals(cmd)) adjustVol(1);
                        else if ("voldn".equals(cmd)) adjustVol(-1);
                        else if ("play".equals(cmd) && idxStr != null) {
                            try {
                                int idx = Integer.parseInt(idxStr);
                                List<Song> q = ms.getQueue();
                                if (idx >= 0 && idx < q.size()) ms.playQueue(q, idx);
                            } catch (Exception ignored) {}
                        }
                    }
                    controller.onRemoteCommand(cmd);
                }
                sendResponse(s, "200 OK", "application/json; charset=utf-8", buildStatusJson(ms));
                return;
            }
            sendResponse(s, "200 OK", "text/html; charset=utf-8", buildHtmlPage());
        } catch (Exception ignored) {
        } finally {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    private void handleDownload(Socket s, MusicService ms, String path) throws Exception {
        if (ms == null) {
            sendResponse(s, "404 Not Found", "text/plain", "Sin servicio");
            return;
        }
        String idxStr = queryParam(path, "i");
        List<Song> sourceList = "1".equals(queryParam(path, "lib"))
                ? LibraryDb.get(ctx).loadCachedSongs()
                : (ms != null ? ms.getQueue() : new java.util.ArrayList<Song>());
        int idx = ms != null ? ms.getCurrentIndex() : 0;
        if (idxStr != null) {
            try { idx = Integer.parseInt(idxStr); } catch (Exception ignored) {}
        }
        if (idx < 0 || idx >= sourceList.size()) {
            sendResponse(s, "404 Not Found", "text/plain", "Cancion no encontrada");
            return;
        }
        Song sg = sourceList.get(idx);
        java.io.File f = new java.io.File(sg.path);
        if (!f.exists() || !f.canRead()) {
            sendResponse(s, "404 Not Found", "text/plain", "Archivo no disponible");
            return;
        }
        String safeName = f.getName().replaceAll("[\"\\r\\n]", "_");
        String mime = ShareFileProvider.guessMimeType(f.getAbsolutePath(), "audio/mpeg");
        String hdr = "HTTP/1.1 200 OK\r\nContent-Type: " + mime
                + "\r\nContent-Disposition: attachment; filename=\"" + safeName + "\""
                + "\r\nContent-Length: " + f.length()
                + "\r\nConnection: close\r\n\r\n";
        OutputStream os = s.getOutputStream();
        os.write(hdr.getBytes(StandardCharsets.UTF_8));
        try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) > 0) os.write(buf, 0, n);
        }
        os.flush();
    }

    private String buildManifestJson(MusicService ms) {
        List<Song> songs = LibraryDb.get(ctx).loadCachedSongs();
        StringBuilder sb = new StringBuilder("{\"songs\":[");
        boolean first = true;
        for (int i = 0; i < songs.size(); i++) {
            Song sg = songs.get(i);
            if (sg.path == null || sg.path.startsWith("http://") || sg.path.startsWith("https://")) continue;
            java.io.File f = new java.io.File(sg.path);
            if (!f.exists() || !f.canRead()) continue;
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"idx\":").append(i)
                    .append(",\"title\":\"").append(escJson(sg.title))
                    .append("\",\"artist\":\"").append(escJson(sg.artist))
                    .append("\",\"file\":\"").append(escJson(f.getName()))
                    .append("\",\"durSec\":").append(sg.durationMs / 1000L)
                    .append(",\"size\":").append(f.length())
                    .append("}");
        }
        sb.append("]}");
        return sb.toString();
    }

    private void handleUpload(Socket s, String path, long contentLength) throws Exception {
        String rawName = queryParam(path, "name");
        if (rawName == null || rawName.isEmpty()) rawName = "cancion_" + System.currentTimeMillis() + ".mp3";
        try { rawName = java.net.URLDecoder.decode(rawName, "UTF-8"); } catch (Exception ignored) {}
        String safe = rawName.replaceAll("[^a-zA-Z0-9áéíóúñÁÉÍÓÚÑ ._-]", "_").trim();
        if (safe.isEmpty()) safe = "cancion_" + System.currentTimeMillis() + ".mp3";

        java.io.File dir = new java.io.File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC),
                "Recibidas_WiFi");
        if (!dir.exists()) dir.mkdirs();
        java.io.File dest = new java.io.File(dir, safe);

        // Nota: usamos InputStream del socket directamente; para archivos enviados como cuerpo binario puro
        java.io.InputStream is = s.getInputStream();
        long remaining = contentLength;
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(dest)) {
            byte[] buf = new byte[16384];
            while (remaining > 0) {
                int r = is.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (r <= 0) break;
                fos.write(buf, 0, r);
                remaining -= r;
            }
        }
        android.media.MediaScannerConnection.scanFile(ctx, new String[]{dest.getAbsolutePath()}, null, null);
        controller.onRemoteCommand("uploaded:" + safe);
        sendResponse(s, "200 OK", "application/json; charset=utf-8",
                "{\"ok\":true,\"saved\":\"" + escJson(safe) + "\"}");
    }

    private void adjustVol(int dir) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        }
    }

    private String queryParam(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return null;
        for (String kv : path.substring(q + 1).split("&")) {
            int eq = kv.indexOf('=');
            if (eq > 0 && kv.substring(0, eq).equals(key)) return kv.substring(eq + 1);
        }
        return null;
    }

    private String buildStatusJson(MusicService ms) {
        if (ms == null || ms.getCurrentSong() == null) {
            return "{\"title\":\"Nada reproduciéndose\",\"artist\":\"\",\"playing\":false,\"pos\":0,\"dur\":0,\"queue\":[]}";
        }
        Song cur = ms.getCurrentSong();
        List<Song> q = ms.getQueue();
        int curIdx = ms.getCurrentIndex();
        StringBuilder sb = new StringBuilder();
        sb.append("{\"title\":\"").append(escJson(cur.title))
                .append("\",\"artist\":\"").append(escJson(cur.artist))
                .append("\",\"playing\":").append(ms.isPlaying())
                .append(",\"pos\":").append(ms.getCurrentPosition())
                .append(",\"dur\":").append(Math.max(ms.getDuration(), (int) cur.durationMs))
                .append(",\"idx\":").append(curIdx)
                .append(",\"queue\":[");
        int lim = Math.min(80, q.size());
        for (int i = 0; i < lim; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"i\":").append(i).append(",\"t\":\"").append(escJson(q.get(i).title)).append("\"}");
        }
        sb.append("]}");
        return sb.toString();
    }

    private String escJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ");
    }

    private void sendResponse(Socket s, String status, String ctype, String body) throws Exception {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + status + "\r\nContent-Type: " + ctype
                + "\r\nContent-Length: " + data.length + "\r\nConnection: close\r\n\r\n";
        OutputStream os = s.getOutputStream();
        os.write(hdr.getBytes(StandardCharsets.UTF_8));
        os.write(data);
        os.flush();
    }

    private String buildHtmlPage() {
        return "<!doctype html><html lang='es'><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>Only The Best Music — Remoto y Transferencia Wi-Fi</title>"
                + "<style>body{font-family:system-ui,sans-serif;background:#111418;color:#f1f3f4;margin:0;padding:18px;text-align:center}"
                + ".card{background:#1b2027;border-radius:18px;padding:18px;max-width:440px;margin:0 auto 14px}"
                + "button{background:#1a73e8;color:#fff;border:0;border-radius:14px;padding:12px 14px;font-size:15px;font-weight:700;margin:4px;cursor:pointer}"
                + "button.alt{background:#2a313b}.row{display:flex;justify-content:center;flex-wrap:wrap;align-items:center}"
                + "input[type=text],input:not([type]){padding:10px;border-radius:10px;border:1px solid #3c434d;background:#111418;color:#fff;width:120px;text-align:center;font-size:18px}"
                + ".q{text-align:left;max-height:280px;overflow:auto}.qi{display:flex;justify-content:space-between;align-items:center;padding:8px;border-bottom:1px solid #2a313b}.qi.on{color:#34a853;font-weight:700}.qt{flex:1;cursor:pointer;padding-right:8px}a.dl{color:#669df6;text-decoration:none;font-size:18px;padding:4px 8px}</style></head><body>"
                + "<div class='card'><h2>Only The Best Music</h2><div id='pinBox'>PIN (ver en el teléfono): <input id='pin' maxlength='4' placeholder='0000'><button onclick='savePin()'>Entrar</button></div>"
                + "<h3 id='title'>—</h3><div id='artist' style='color:#9aa0a6;margin-bottom:8px'></div><div id='time' style='font-size:13px;color:#34a853;margin-bottom:12px'>0:00 / 0:00</div>"
                + "<div class='row'><button class='alt' onclick='cmd(\"rew\")'>-10s</button><button class='alt' onclick='cmd(\"prev\")'>⏮</button><button id='playBtn' onclick='cmd(\"toggle\")'>▶/⏸</button><button class='alt' onclick='cmd(\"next\")'>⏭</button><button class='alt' onclick='cmd(\"fwd\")'>+10s</button></div>"
                + "<div class='row' style='margin-top:8px'><button class='alt' onclick='cmd(\"voldn\")'>🔉 Vol -</button><button class='alt' onclick='cmd(\"volup\")'>🔊 Vol +</button></div></div>"
                + "<div class='card'><b>📤 Enviar música a este teléfono (sin cables ni pérdida)</b><br><br><input id='fileIn' type='file' accept='audio/*' multiple><br><button onclick='uploadFiles()'>Subir canciones por Wi-Fi</button><div id='upMsg' style='font-size:12px;color:#34a853;margin-top:8px'></div></div>"
                + "<div class='card q'><b>Cola actual (toca para sonar · ⭳ para descargar original)</b><div id='q'></div></div>"
                + "<script>let P=localStorage.getItem('otbm_pin')||'';if(P)document.getElementById('pin').value=P;"
                + "function savePin(){P=document.getElementById('pin').value.trim();localStorage.setItem('otbm_pin',P);refresh();}"
                + "function fmt(ms){let s=Math.max(0,Math.floor(ms/1000)),m=Math.floor(s/60);return m+':'+String(s%60).padStart(2,'0');}"
                + "async function cmd(c,i){if(!P)return;await fetch('/api/cmd?pin='+P+'&c='+c+(i!==undefined?'&i='+i:''));refresh();}"
                + "async function uploadFiles(){if(!P){alert('Escribe el PIN primero');return;}let fs=document.getElementById('fileIn').files;if(!fs.length)return;let m=document.getElementById('upMsg');for(let f of fs){m.textContent='Subiendo '+f.name+'...';let r=await fetch('/api/upload?pin='+P+'&name='+encodeURIComponent(f.name),{method:'POST',body:f});m.textContent=r.ok?'✓ Guardada en Music/Recibidas_WiFi: '+f.name:'Error subiendo '+f.name;}}"
                + "async function refresh(){if(!P)return;let r=await fetch('/api/status?pin='+P);if(!r.ok)return;let d=await r.json();"
                + "document.getElementById('title').textContent=d.title;document.getElementById('artist').textContent=d.artist;"
                + "document.getElementById('time').textContent=fmt(d.pos)+' / '+fmt(d.dur);"
                + "document.getElementById('playBtn').textContent=d.playing?'⏸':'▶';"
                + "let qh='';for(let it of d.queue){qh+='<div class=\"qi '+(it.i===d.idx?'on':'')+'\"><span class=\"qt\" onclick=\"cmd(\\'play\\','+it.i+')\">'+(it.i+1)+'. '+it.t+'</span><a class=\"dl\" href=\"/api/download?pin='+P+'&i='+it.i+'\" title=\"Descargar original\">⭳</a></div>';}"
                + "document.getElementById('q').innerHTML=qh;}setInterval(refresh,1500);refresh();</script></body></html>";
    }
}
