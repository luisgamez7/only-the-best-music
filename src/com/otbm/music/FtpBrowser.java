package com.otbm.music;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cliente FTP ligero (RFC 959, modo pasivo) en Java puro para explorar y descargar/reproducir
 * archivos desde un NAS o carpeta compartida FTP en red local.
 */
public class FtpBrowser {

    public static class Entry {
        public final boolean isDir;
        public final String name;
        public final String fullPath;
        public Entry(boolean isDir, String name, String fullPath) {
            this.isDir = isDir;
            this.name = name;
            this.fullPath = fullPath;
        }
    }

    private static final Pattern PASV_PAT = Pattern.compile("\\((\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)\\)");

    public static List<Entry> listDir(String host, int port, String user, String pass, String path) throws Exception {
        List<Entry> res = new ArrayList<>();
        Socket ctrl = new Socket();
        try {
            ctrl.connect(new InetSocketAddress(host, port), 5000);
            ctrl.setSoTimeout(6000);
            BufferedReader in = new BufferedReader(new InputStreamReader(ctrl.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(ctrl.getOutputStream(), StandardCharsets.UTF_8));

            readReply(in);
            sendCmd(out, "USER " + (user == null || user.isEmpty() ? "anonymous" : user));
            String uRep = readReply(in);
            if (uRep.startsWith("331")) {
                sendCmd(out, "PASS " + (pass == null || pass.isEmpty() ? "anonymous@" : pass));
                String pRep = readReply(in);
                if (!pRep.startsWith("230")) throw new Exception("Usuario o contraseña FTP incorrectos");
            }
            sendCmd(out, "TYPE I");
            readReply(in);
            String curDir = (path == null || path.isEmpty()) ? "/" : path;
            sendCmd(out, "CWD " + curDir);
            String cRep = readReply(in);
            if (!cRep.startsWith("250")) throw new Exception("No se pudo abrir la carpeta FTP: " + curDir);

            Socket dataSock = openPasv(out, in);
            sendCmd(out, "LIST");
            String lRep = readReply(in);
            if (!lRep.startsWith("150") && !lRep.startsWith("125")) {
                dataSock.close();
                throw new Exception("El servidor FTP rechazó LIST");
            }
            BufferedReader dIn = new BufferedReader(new InputStreamReader(dataSock.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = dIn.readLine()) != null) {
                Entry e = parseListLine(line, curDir);
                if (e != null && !e.name.equals(".") && !e.name.equals("..")) {
                    res.add(e);
                }
            }
            dataSock.close();
            readReply(in);
            sendCmd(out, "QUIT");
        } finally {
            try { ctrl.close(); } catch (Exception ignored) {}
        }
        return res;
    }

    public static File downloadToCache(String host, int port, String user, String pass, String remotePath, File destFile) throws Exception {
        Socket ctrl = new Socket();
        try {
            ctrl.connect(new InetSocketAddress(host, port), 5000);
            ctrl.setSoTimeout(15000);
            BufferedReader in = new BufferedReader(new InputStreamReader(ctrl.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(ctrl.getOutputStream(), StandardCharsets.UTF_8));
            readReply(in);
            sendCmd(out, "USER " + (user == null || user.isEmpty() ? "anonymous" : user));
            String uRep = readReply(in);
            if (uRep.startsWith("331")) {
                sendCmd(out, "PASS " + (pass == null || pass.isEmpty() ? "anonymous@" : pass));
                if (!readReply(in).startsWith("230")) throw new Exception("Login FTP incorrecto");
            }
            sendCmd(out, "TYPE I");
            readReply(in);
            Socket dataSock = openPasv(out, in);
            sendCmd(out, "RETR " + remotePath);
            String rRep = readReply(in);
            if (!rRep.startsWith("150") && !rRep.startsWith("125")) {
                dataSock.close();
                throw new Exception("No se pudo descargar el archivo FTP");
            }
            try (InputStream is = dataSock.getInputStream(); FileOutputStream fos = new FileOutputStream(destFile)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
            }
            dataSock.close();
            readReply(in);
            sendCmd(out, "QUIT");
            return destFile;
        } finally {
            try { ctrl.close(); } catch (Exception ignored) {}
        }
    }

    private static Socket openPasv(BufferedWriter out, BufferedReader in) throws Exception {
        sendCmd(out, "PASV");
        String reply = readReply(in);
        Matcher m = PASV_PAT.matcher(reply);
        if (!m.find()) throw new Exception("El servidor FTP no soporta modo pasivo");
        String ip = m.group(1) + "." + m.group(2) + "." + m.group(3) + "." + m.group(4);
        int port = Integer.parseInt(m.group(5)) * 256 + Integer.parseInt(m.group(6));
        Socket s = new Socket();
        s.connect(new InetSocketAddress(ip, port), 5000);
        s.setSoTimeout(12000);
        return s;
    }

    private static void sendCmd(BufferedWriter out, String cmd) throws Exception {
        out.write(cmd + "\r\n");
        out.flush();
    }

    private static String readReply(BufferedReader in) throws Exception {
        String line = in.readLine();
        if (line == null) throw new Exception("Conexión FTP cerrada");
        if (line.length() >= 4 && line.charAt(3) == '-') {
            String code = line.substring(0, 3);
            while ((line = in.readLine()) != null) {
                if (line.startsWith(code + " ")) break;
            }
        }
        return line == null ? "" : line;
    }

    private static Entry parseListLine(String line, String dir) {
        if (line == null || line.length() < 10) return null;
        boolean isDir = line.startsWith("d");
        String[] parts = line.trim().split("\\s+", 9);
        if (parts.length < 9) return null;
        String name = parts[8].trim();
        String base = dir.endsWith("/") ? dir : dir + "/";
        return new Entry(isDir, name, base + name);
    }
}
