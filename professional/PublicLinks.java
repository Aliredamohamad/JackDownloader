package com.jack.downloader;

import java.io.IOException;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ordinary HTTPS redirects and explicitly offered public media files. No session import. */
final class PublicLinks {
    private PublicLinks() {}
    interface Reply extends AutoCloseable {
        int status();
        String location();
        String contentType();
        default String disposition() { return null; }
        default String mediaExtension() { return extension(contentType()); }
        long length();
        InputStream body() throws IOException;
        void close();
    }
    interface Transport { Reply open(URI uri) throws IOException; }

    static final class LinkException extends IOException {
        final int status;
        LinkException(String text, int status) { super(text); this.status = status; }
    }

    static URI https(String value) throws LinkException {
        try {
            URI u = new URI(value);
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null ||
                    u.getRawUserInfo() != null || u.getHost().isEmpty())
                throw new IllegalArgumentException();
            return u;
        } catch (Exception e) {
            throw new LinkException("يلزم رابط HTTPS صالح دون بيانات تسجيل دخول.", 0);
        }
    }

    static boolean isHttps(String value) {
        try { https(value); return true; } catch (Exception e) { return false; }
    }

    static String host(String value) {
        try { return new URI(value).getHost(); } catch (Exception e) { return null; }
    }

    private static boolean tiktok(URI u) {
        String h = u.getHost().toLowerCase(Locale.ROOT);
        return h.equals("tiktok.com") || h.equals("www.tiktok.com") ||
                h.equals("m.tiktok.com") || h.equals("vt.tiktok.com") || h.equals("vm.tiktok.com");
    }

    static boolean isTikTokShare(String url) {
        try {
            URI u = https(url);
            String h = u.getHost().toLowerCase(Locale.ROOT);
            return h.equals("vt.tiktok.com") || h.equals("vm.tiktok.com") ||
                    (tiktok(u) && u.getPath().startsWith("/t/"));
        } catch (Exception e) { return false; }
    }

    static String resolveShare(String url) throws IOException { return resolveShare(url, PublicLinks::connect); }

    static String resolveShare(String url, Transport transport) throws IOException {
        if (!isTikTokShare(url)) return url;
        URI current = https(url);
        for (int count = 0; count < 6; count++) {
            try (Reply response = transport.open(current)) {
                int code = response.status();
                if (redirect(code)) {
                    URI next = target(current, response.location());
                    if (!tiktok(next))
                        throw new LinkException("تحويل رابط المشاركة إلى نطاق مختلف؛ افتحه في المتصفح.", code);
                    if (next.getPath().matches("/@[^/]+/video/[0-9]+/?")
                            || next.getPath().matches("/share/video/[0-9]+/?")) {
                        return next.toString(); // only a normal server-supplied public redirect
                    }
                    current = next;
                } else if (code >= 200 && code < 300) {
                    return current.toString();
                } else {
                    throw statusError("رابط المشاركة", code);
                }
            }
        }
        throw new LinkException("تجاوز رابط المشاركة عدد التحويلات المسموح.", 0);
    }

    static Reply openMedia(String url) throws IOException { return openMedia(url, PublicLinks::connect); }
    static Reply openMedia(String url, Transport transport) throws IOException {
        URI current = https(url);
        for (int count = 0; count < 6; count++) {
            Reply response = transport.open(current);
            boolean keep = false;
            try {
                int code = response.status();
                if (redirect(code)) { current = target(current, response.location()); }
                else if (code != 200) { throw statusError("استلام الملف الأصلي", code); }
                else {
                    if (extension(response.contentType()) != null) {
                        keep = true;
                        return response;
                    }
                    // Some public CDNs serve real media as application/octet-stream.
                    // Verify the container signature, not just a file suffix.
                    if (isBinary(response.contentType())) {
                        Reply verified = verifyBinary(response, current);
                        keep = true;
                        return verified;
                    }
                    throw new LinkException("الرابط ليس ملف فيديو أو صوت مباشراً متاحاً؛ اختر التحليل الذكي.", 0);
                }
            } finally {
                if (!keep) response.close();
            }
        }
        throw new LinkException("تجاوز رابط الملف عدد التحويلات المسموح.", 0);
    }

    private static boolean redirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private static URI target(URI base, String location) throws LinkException {
        if (location == null || location.trim().isEmpty())
            throw new LinkException("لم يرسل الموقع عنوان التحويل.", 0);
        try { return https(base.resolve(location).toString()); }
        catch (IllegalArgumentException e) { throw new LinkException("عنوان تحويل غير صالح.", 0); }
    }

    private static LinkException statusError(String stage, int code) {
        String detail = (code == 401 || code == 403 || code == 429 || code == 451)
                ? "رفض الموقع الوصول أو فرض قيداً" : "استجابة غير ناجحة من الموقع";
        return new LinkException(stage + ": " + detail + " (HTTP " + code + ").", code);
    }

    static String extension(String contentType) {
        if (contentType == null) return null;
        String mime = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        switch (mime) {
            case "video/mp4": case "video/x-m4v": return "mp4";
            case "video/webm": return "webm";
            case "video/x-matroska": return "mkv";
            case "video/quicktime": return "mov";
            case "video/x-msvideo": return "avi";
            case "video/x-flv": return "flv";
            case "video/mpeg": return "mpeg";
            case "video/mp2t": return "ts";
            case "video/3gpp": return "3gp";
            case "video/ogg": return "ogv";
            case "audio/mpeg": case "audio/mp3": case "audio/x-mpeg": return "mp3";
            case "audio/mp4": case "audio/x-m4a": return "m4a";
            case "audio/aac": return "aac";
            case "audio/ogg": return "ogg";
            case "audio/opus": return "opus";
            case "audio/wav": case "audio/x-wav": case "audio/wave": return "wav";
            case "audio/flac": case "audio/x-flac": return "flac";
            case "audio/webm": return "weba";
            default: return null; // reject HTML, archives and playlists; generic binary requires signature verification
        }
    }

    static boolean isBinary(String type) {
        return type != null && "application/octet-stream".equalsIgnoreCase(type.split(";", 2)[0].trim());
    }
    private static String filenameExtension(String name) {
        if (name == null) return null;
        String clean = name.trim();
        while (clean.endsWith("\"") || clean.endsWith(";")) clean = clean.substring(0, clean.length()-1).trim();
        Matcher m = Pattern.compile("(?i)\\.(mp4|m4v|m4a|mov|3gp|webm|weba|mkv|avi|wav|flac|ogg|oga|ogv|opus|mp3|aac|flv|mpeg|ts)$").matcher(clean);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }
    static boolean looksLikeMediaUrl(String url) {
        try { return filenameExtension(https(url).getPath()) != null; }
        catch (Exception e) { return false; }
    }
    // Classifies a visible HTML video source or an explicit download link.
    // 0 = unsupported, 1 = direct media file, 2 = public adaptive stream.
    static int pageMediaKind(String url, String type, boolean videoElement) {
        if (!isHttps(url)) return 0;
        String mime = type == null ? "" : type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        String path = httpsPath(url);
        if (mime.equals("application/vnd.apple.mpegurl") || mime.equals("application/x-mpegurl")
                || mime.equals("audio/mpegurl") || mime.equals("audio/x-mpegurl")
                || mime.equals("application/dash+xml") || path.endsWith(".m3u8") || path.endsWith(".mpd"))
            return 2;
        if (mime.startsWith("text/") || mime.equals("application/json") || mime.equals("application/zip"))
            return 0;
        if (extension(type) != null || looksLikeMediaUrl(url)) return 1;
        // A visible video may use an extensionless URL. Its response must still pass
        // the original-file MIME/signature check before anything can be saved.
        if (videoElement && (mime.isEmpty() || isBinary(type))) return 1;
        return 0;
    }

    private static String httpsPath(String value) {
        try { return https(value).getPath().toLowerCase(Locale.ROOT); }
        catch (Exception e) { return ""; }
    }

    static boolean offeredMedia(String url, String type, String disposition) {
        return isHttps(url) && (extension(type) != null ||
                (isBinary(type) && (looksLikeMediaUrl(url) || filenameExtension(disposition) != null)));
    }

    private static Reply verifyBinary(Reply response, URI finalUri) throws IOException {
        BufferedInputStream input = new BufferedInputStream(response.body(), 8192);
        input.mark(32);
        byte[] prefix = new byte[16];
        int size = 0;
        while (size < prefix.length) {
            int n = input.read(prefix, size, prefix.length-size);
            if (n <= 0) break;
            size += n;
        }
        input.reset();
        String hint = filenameExtension(response.disposition());
        if (hint == null) hint = filenameExtension(finalUri.getPath());
        String ext = sniff(prefix, size, hint);
        if (ext == null) {
            input.close();
            throw new LinkException("الملف الثنائي لا يحمل ترويسة وسائط معروفة.", 0);
        }
        final String verified = ext;
        return new Reply() {
            public int status() { return response.status(); }
            public String location() { return response.location(); }
            public String contentType() { return response.contentType(); }
            public String disposition() { return response.disposition(); }
            public String mediaExtension() { return verified; }
            public long length() { return response.length(); }
            public InputStream body() { return input; }
            public void close() { try { input.close(); } catch (IOException ignored) {} finally { response.close(); } }
        };
    }

    static String sniff(byte[] bytes, int n, String hint) {
        if (n >= 12 && ascii(bytes,4,"ftyp")) {
            if (ascii(bytes,8,"M4A ") || "m4a".equals(hint)) return "m4a";
            if ("mov".equals(hint) || ascii(bytes,8,"qt  ")) return "mov";
            return "3gp".equals(hint) ? "3gp" : "mp4";
        }
        if (n >= 4 && (bytes[0]&255)==0x1a && (bytes[1]&255)==0x45 && (bytes[2]&255)==0xdf && (bytes[3]&255)==0xa3)
            return "webm".equals(hint) || "weba".equals(hint) ? hint : "mkv";
        if (n >= 12 && ascii(bytes,0,"RIFF")) {
            if (ascii(bytes,8,"WAVE")) return "wav";
            if (ascii(bytes,8,"AVI ")) return "avi";
        }
        if (n >= 4 && ascii(bytes,0,"fLaC")) return "flac";
        if (n >= 4 && ascii(bytes,0,"OggS"))
            return "opus".equals(hint) || "ogv".equals(hint) ? hint : "ogg";
        if (n >= 10 && ascii(bytes,0,"ID3")) return "mp3";
        if (n >= 9 && ascii(bytes,0,"FLV")) return "flv";
        return null;
    }

    private static boolean ascii(byte[] bytes, int offset, String value) {
        for (int i=0; i<value.length(); i++)
            if (bytes[offset+i] != (byte)value.charAt(i)) return false;
        return true;
    }

    static String diagnostic(String stage, String url, Exception error) {
        String h = host(url);
        String raw = String.valueOf(error.getMessage());
        int status = error instanceof LinkException ? ((LinkException)error).status : 0;
        if (status == 0) {
            Matcher m = Pattern.compile("(?i)HTTP(?: Error)?\\s*[: ]?\\s*([45][0-9]{2})").matcher(raw);
            if (m.find()) status = Integer.parseInt(m.group(1));
        }
        return "Jack Downloader Pro 2.0\nالمرحلة: " + stage + "\nالمصدر: " +
                (h == null ? "غير معروف" : h) + "\nرمز HTTP: " +
                (status > 0 ? Integer.toString(status) : "غير متاح") +
                "\nنوع الخطأ: " + ((status == 401 || status == 403 || status == 407 || status == 429 || status == 451) ?
                        PublicDownloadPolicy.Failure.RESTRICTED : PublicDownloadPolicy.classify(raw)) + " / " + error.getClass().getSimpleName();
    }

    private static Reply connect(URI uri) throws IOException {
        HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestMethod("GET");
        c.setRequestProperty("Accept-Encoding", "identity");
        // Default HTTP client, normal TLS validation. No browser cookies/auth headers.
        try {
            final int code = c.getResponseCode();
            return new Reply() {
                public int status() { return code; }
                public String location() { return c.getHeaderField("Location"); }
                public String contentType() { return c.getContentType(); }
                public String disposition() { return c.getHeaderField("Content-Disposition"); }
                public long length() { return c.getContentLengthLong(); }
                public InputStream body() throws IOException { return c.getInputStream(); }
                public void close() { c.disconnect(); }
            };
        } catch (IOException e) { c.disconnect(); throw e; }
    }
}
