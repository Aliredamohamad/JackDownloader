package com.jack.downloader;

import java.io.IOException;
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
                    if (extension(response.contentType()) == null)
                        throw new LinkException("الرابط ليس ملف فيديو أو صوت مباشراً متاحاً؛ اختر التحليل الذكي.", 0);
                    keep = true;
                    return response;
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
            case "video/mp4": return "mp4";
            case "video/webm": return "webm";
            case "video/x-matroska": return "mkv";
            case "video/quicktime": return "mov";
            case "video/x-msvideo": return "avi";
            case "video/x-flv": return "flv";
            case "video/mpeg": return "mpeg";
            case "video/3gpp": return "3gp";
            case "video/ogg": return "ogv";
            case "audio/mpeg": case "audio/mp3": return "mp3";
            case "audio/mp4": case "audio/x-m4a": return "m4a";
            case "audio/aac": return "aac";
            case "audio/ogg": return "ogg";
            case "audio/opus": return "opus";
            case "audio/wav": case "audio/x-wav": return "wav";
            case "audio/flac": case "audio/x-flac": return "flac";
            case "audio/webm": return "weba";
            default: return null; // reject HTML, archives, playlists and generic octet-stream
        }
    }

    static String diagnostic(String stage, String url, Exception error) {
        String h = host(url);
        String raw = String.valueOf(error.getMessage());
        int status = error instanceof LinkException ? ((LinkException)error).status : 0;
        if (status == 0) {
            Matcher m = Pattern.compile("(?i)HTTP(?: Error)?\\s*[: ]?\\s*([45][0-9]{2})").matcher(raw);
            if (m.find()) status = Integer.parseInt(m.group(1));
        }
        return "Jack Downloader Pro 1.8\nالمرحلة: " + stage + "\nالمصدر: " +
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
                public long length() { return c.getContentLengthLong(); }
                public InputStream body() throws IOException { return c.getInputStream(); }
                public void close() { c.disconnect(); }
            };
        } catch (IOException e) { c.disconnect(); throw e; }
    }
}
