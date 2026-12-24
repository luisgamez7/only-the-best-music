package com.otbm.music;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cliente ligero UPnP/DLNA en Java puro:
 * - Descubre servidores multimedia en la misma red Wi-Fi (MediaServer).
 * - Navega carpetas y archivos (ContentDirectory:Browse) para reproducir por HTTP.
 * - Descubre televisores / renderers (MediaRenderer) y envía URLs por AVTransport.
 */
public class DlnaClient {

    public static class Device {
        public final String name;
        public final String location;
        public final String controlUrl;
        public final String serviceType;
        public Device(String name, String location, String controlUrl, String serviceType) {
            this.name = name;
            this.location = location;
            this.controlUrl = controlUrl;
            this.serviceType = serviceType;
        }
    }

    public static class MediaEntry {
        public final boolean isContainer;
        public final String id;
        public final String title;
        public final String url;
        public final String mime;
        public MediaEntry(boolean isContainer, String id, String title, String url, String mime) {
            this.isContainer = isContainer;
            this.id = id;
            this.title = title;
            this.url = url;
            this.mime = mime;
        }
    }

    public static List<Device> discoverMediaServers(int timeoutMs) {
        return discover("urn:schemas-upnp-org:device:MediaServer:1",
                "urn:schemas-upnp-org:service:ContentDirectory:1", timeoutMs);
    }

    public static List<Device> discoverRenderers(int timeoutMs) {
        return discover("urn:schemas-upnp-org:device:MediaRenderer:1",
                "urn:schemas-upnp-org:service:AVTransport:1", timeoutMs);
    }

    private static List<Device> discover(String st, String wantedService, int timeoutMs) {
        List<Device> result = new ArrayList<>();
        Set<String> seenLocs = new HashSet<>();
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setSoTimeout(Math.max(500, timeoutMs));
            String msg = "M-SEARCH * HTTP/1.1\r\n"
                    + "HOST: 239.255.255.250:1900\r\n"
                    + "MAN: \"ssdp:discover\"\r\n"
                    + "MX: 2\r\n"
                    + "ST: " + st + "\r\n\r\n";
            byte[] data = msg.getBytes(StandardCharsets.UTF_8);
            InetAddress group = InetAddress.getByName("239.255.255.250");
            socket.send(new DatagramPacket(data, data.length, group, 1900));

            long end = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[4096];
            while (System.currentTimeMillis() < end) {
                try {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    socket.receive(pkt);
                    String resp = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
                    String loc = extractHeader(resp, "LOCATION");
                    if (loc != null && !seenLocs.contains(loc)) {
                        seenLocs.add(loc);
                        Device d = fetchDeviceInfo(loc, wantedService);
                        if (d != null) result.add(d);
                    }
                } catch (Exception e) {
                    break;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (socket != null) try { socket.close(); } catch (Exception ignored) {}
        }
        return result;
    }

    private static Device fetchDeviceInfo(String location, String wantedService) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(location);
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(2500);
            String xml = readAll(conn.getInputStream());
            String name = extractTag(xml, "friendlyName");
            if (name == null || name.isEmpty()) name = u.getHost();
            // Busca el bloque <service> que coincida con wantedService
            Pattern p = Pattern.compile("<service>(.*?)</service>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
            Matcher m = p.matcher(xml);
            while (m.find()) {
                String block = m.group(1);
                if (block.contains(wantedService)) {
                    String ctrl = extractTag(block, "controlURL");
                    if (ctrl != null && !ctrl.isEmpty()) {
                        String fullCtrl = new URL(u, ctrl).toString();
                        return new Device(unescapeXml(name), location, fullCtrl, wantedService);
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    public static List<MediaEntry> browse(Device server, String objectId) {
        List<MediaEntry> entries = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            String body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                    + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                    + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
                    + "<s:Body>"
                    + "<u:Browse xmlns:u=\"urn:schemas-upnp-org:service:ContentDirectory:1\">"
                    + "<ObjectID>" + escapeXml(objectId) + "</ObjectID>"
                    + "<BrowseFlag>BrowseDirectChildren</BrowseFlag>"
                    + "<Filter>*</Filter>"
                    + "<StartingIndex>0</StartingIndex>"
                    + "<RequestedCount>150</RequestedCount>"
                    + "<SortCriteria></SortCriteria>"
                    + "</u:Browse>"
                    + "</s:Body></s:Envelope>";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn = (HttpURLConnection) new URL(server.controlUrl).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(5000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
            conn.setRequestProperty("SOAPACTION", "\"urn:schemas-upnp-org:service:ContentDirectory:1#Browse\"");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            String resp = readAll(conn.getInputStream());
            String resultXml = extractTag(resp, "Result");
            if (resultXml == null) return entries;
            String didl = unescapeXml(resultXml);

            Pattern cp = Pattern.compile("<container[^>]*id=\"([^\"]+)\"[^>]*>(.*?)</container>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
            Matcher cm = cp.matcher(didl);
            while (cm.find()) {
                String cid = cm.group(1);
                String t = extractTag(cm.group(2), "dc:title");
                if (t == null) t = "Carpeta " + cid;
                entries.add(new MediaEntry(true, cid, unescapeXml(t), "", ""));
            }

            Pattern ip = Pattern.compile("<item[^>]*id=\"([^\"]+)\"[^>]*>(.*?)</item>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
            Matcher im = ip.matcher(didl);
            while (im.find()) {
                String iid = im.group(1);
                String bodyItem = im.group(2);
                String t = extractTag(bodyItem, "dc:title");
                Matcher rm = Pattern.compile("<res([^>]*)>(.*?)</res>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(bodyItem);
                if (rm.find()) {
                    String attrs = rm.group(1);
                    String url = unescapeXml(rm.group(2).trim());
                    String mime = "";
                    Matcher mm = Pattern.compile("protocolInfo=\"[^\"]*:([^\":/]+/[^\":]+):").matcher(attrs);
                    if (mm.find()) mime = mm.group(1);
                    entries.add(new MediaEntry(false, iid, unescapeXml(t != null ? t : "Archivo"), url, mime));
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return entries;
    }

    public static boolean castToRenderer(Device renderer, String mediaUrl, String title) {
        try {
            String setBody = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                    + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                    + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
                    + "<s:Body><u:SetAVTransportURI xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"
                    + "<InstanceID>0</InstanceID>"
                    + "<CurrentURI>" + escapeXml(mediaUrl) + "</CurrentURI>"
                    + "<CurrentURIMetaData></CurrentURIMetaData>"
                    + "</u:SetAVTransportURI></s:Body></s:Envelope>";
            int c1 = sendSoap(renderer.controlUrl,
                    "\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"", setBody);
            if (c1 < 200 || c1 >= 300) return false;

            String playBody = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                    + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                    + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
                    + "<s:Body><u:Play xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"
                    + "<InstanceID>0</InstanceID><Speed>1</Speed>"
                    + "</u:Play></s:Body></s:Envelope>";
            int c2 = sendSoap(renderer.controlUrl,
                    "\"urn:schemas-upnp-org:service:AVTransport:1#Play\"", playBody);
            return c2 >= 200 && c2 < 300;
        } catch (Exception e) {
            return false;
        }
    }

    private static int sendSoap(String url, String action, String body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
            conn.setRequestProperty("SOAPACTION", action);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            return conn.getResponseCode();
        } finally {
            conn.disconnect();
        }
    }

    private static String extractHeader(String resp, String key) {
        for (String line : resp.split("\r?\n")) {
            int idx = line.indexOf(':');
            if (idx > 0 && line.substring(0, idx).trim().equalsIgnoreCase(key)) {
                return line.substring(idx + 1).trim();
            }
        }
        return null;
    }

    private static String extractTag(String xml, String tag) {
        Pattern p = Pattern.compile("<" + Pattern.quote(tag) + "[^>]*>(.*?)</" + Pattern.quote(tag) + ">",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(xml);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String unescapeXml(String s) {
        if (s == null) return "";
        return s.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    private static String readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
