package com.jack.downloader;

import java.io.*;
import java.net.URI;
import java.util.*;

public final class PublicLinksTest {
    private static int checks;
    private static final class Response implements PublicLinks.Reply {
        final int status; final String next, mime; final byte[] bytes; boolean closed;
        Response(int s, String n, String m) { this(s,n,m,new byte[]{1,2,3,4}); }
        Response(int s, String n, String m, byte[] b) { status=s; next=n; mime=m; bytes=b; }
        public int status() { return status; }
        public String location() { return next; }
        public String contentType() { return mime; }
        public long length() { return bytes.length; }
        public InputStream body() { return new ByteArrayInputStream(bytes); }
        public void close() { closed=true; }
    }
    public static void main(String[] args) throws Exception {
        String shortUrl="https://vt.tiktok.com/abc/";
        String canonical="https://www.tiktok.com/@example/video/12345";
        check(PublicLinks.isTikTokShare(shortUrl), "TikTok short link");
        check(PublicLinks.isTikTokShare("https://vm.tiktok.com/abc"), "TikTok vm link");
        check(!PublicLinks.isTikTokShare("https://vt.tiktok.com.evil.test/a"), "Host validation");
        check(!PublicLinks.isHttps("https://name:password@example.test/"), "No credentials");
        check(!PublicLinks.isHttps("file:///sdcard/test.mp4"), "HTTPS only");
        check(!PublicLinks.isHttps(null), "Null");
        check(PublicLinks.resolveShare(canonical, uri -> { throw new AssertionError("No redundant request"); }).equals(canonical), "Canonical untouched");
        Response redirect = new Response(302, canonical, null);
        check(PublicLinks.resolveShare(shortUrl, uri -> redirect).equals(canonical), "Ordinary redirect");
        check(redirect.closed, "Redirect closed");
        Response denied = new Response(403, null, null);
        int[] calls={0};
        expect(403, () -> PublicLinks.resolveShare(shortUrl, uri -> {calls[0]++; return denied;}));
        check(calls[0]==1 && denied.closed, "No retries after 403");
        expect(302, () -> PublicLinks.resolveShare(shortUrl, uri -> new Response(302,"https://evil.test/",null)));
        expect(0, () -> PublicLinks.resolveShare(shortUrl, uri -> new Response(302,"http://www.tiktok.com/@a/video/1",null)));
        Response first=new Response(302,"https://cdn.example.test/clip.mp4",null);
        Response media=new Response(200,null,"video/mp4; charset=binary");
        Queue<Response> queue=new ArrayDeque<>(Arrays.asList(first,media));
        try (PublicLinks.Reply r=PublicLinks.openMedia("https://example.test/file",uri -> queue.remove())) {
            check(r==media && first.closed && !media.closed,"Media response and redirect handling");
            check(r.body().read()==1,"Stream readable");
        }
        check(media.closed,"Media response closed");
        expect(403, () -> PublicLinks.openMedia("https://example.test/video.mp4",uri -> new Response(403,null,null)));
        expect(0, () -> PublicLinks.openMedia("https://example.test/video.mp4",uri -> new Response(200,null,"text/html")));
        expect(0, () -> PublicLinks.openMedia("https://example.test/a.m3u8",uri -> new Response(200,null,"application/vnd.apple.mpegurl")));
        expect(0, () -> PublicLinks.openMedia("https://example.test/a",uri -> new Response(200,null,"application/octet-stream")));
        byte[] mp4Header = new byte[]{0,0,0,16,'f','t','y','p','i','s','o','m',0,0,0,0,99};
        Response binary = new Response(200,null,"application/octet-stream",mp4Header);
        try (PublicLinks.Reply r = PublicLinks.openMedia("https://files.example.test/unknown", uri -> binary)) {
            check("mp4".equals(r.mediaExtension()), "Verified binary MP4 from any domain");
            check(Arrays.equals(mp4Header,r.body().readAllBytes()), "Sniffing preserves bytes");
        }
        check(binary.closed,"Binary reply closed");
        expect(0, () -> PublicLinks.openMedia("https://files.example.test/fake.mp4", uri ->
                new Response(200,null,"application/octet-stream","<!doctype html>".getBytes("UTF-8"))));
        check(PublicLinks.offeredMedia("https://other.example.test/clip.mp4","application/octet-stream",null),"Browser offers named binary");
        check(PublicLinks.offeredMedia("https://other.example.test/get","application/octet-stream","attachment; filename=film.mp4"),"Browser offers attachment hint");
        check(!PublicLinks.offeredMedia("https://other.example.test/clip.mp4","text/html",null),"Browser rejects HTML");
        check(!PublicLinks.offeredMedia("https://other.example.test/tool.exe","application/octet-stream",null),"Browser rejects arbitrary binary");
        check("wav".equals(PublicLinks.sniff("RIFF0000WAVE".getBytes("UTF-8"),12,null)),"WAV signature");
        check("flac".equals(PublicLinks.sniff("fLaC".getBytes("UTF-8"),4,null)),"FLAC signature");
        check(PublicLinks.sniff(new byte[]{0,0,0},3,"mp4") == null,"Unknown binary not trusted by extension");
        check("mp3".equals(PublicLinks.extension("audio/mpeg")), "Audio file type");
        check("webm".equals(PublicLinks.extension("video/webm")), "Video file type");
        // Browser source candidates, independent of website/domain.
        check(PublicLinks.pageMediaKind("https://cdn.example.test/movie.mp4","",true)==1,"Browser video file");
        check(PublicLinks.pageMediaKind("https://new-site.example.test/video?id=123","video/webm",true)==1,"Extensionless source");
        check(PublicLinks.pageMediaKind("https://another.example.test/media","",true)==1,"Visible extensionless video checked later");
        check(PublicLinks.pageMediaKind("https://another.example.test/media","",false)==0,"Unknown explicit link rejected");
        check(PublicLinks.pageMediaKind("https://stream.example.test/live.m3u8?x=1","",true)==2,"HLS URL");
        check(PublicLinks.pageMediaKind("https://stream.example.test/manifest","application/dash+xml",true)==2,"DASH MIME");
        check(PublicLinks.pageMediaKind("https://stream.example.test/list.mpd","",true)==2,"DASH URL");
        check(PublicLinks.pageMediaKind("https://stream.example.test/list","application/vnd.apple.mpegurl",true)==2,"HLS MIME");
        check(PublicLinks.pageMediaKind("https://download.example.test/file.mp4","",false)==1,"Explicit download link");
        check(PublicLinks.pageMediaKind("https://download.example.test/file.mp4","text/html",true)==0,"Reject HTML");
        check(PublicLinks.pageMediaKind("blob:https://example.test/123","video/mp4",true)==0,"Reject blob");
        check(PublicLinks.pageMediaKind("file:///sdcard/test.mp4","video/mp4",true)==0,"Reject local file URL");
        check(PublicLinks.pageMediaKind("https://user:secret@site.test/movie.mp4","video/mp4",true)==0,"Reject credential URL");
        check(PublicLinks.pageMediaKind("https://site.test/?id=123","application/zip",true)==0,"Reject archive");
        String diagnostic=PublicLinks.diagnostic("test","https://example.test/id?token=secret",new IOException("HTTP Error 403: https://example.test/?token=secret"));
        check(diagnostic.contains("403") && diagnostic.contains("example.test") && !diagnostic.contains("secret"),"Safe diagnostic");
        System.out.println("PASS: "+checks+" public link/transport assertions.");
    }
    private interface Action { void run() throws Exception; }
    private static void expect(int code, Action action) throws Exception {
        try { action.run(); throw new AssertionError("Expected link exception "+code); }
        catch(PublicLinks.LinkException e) { check(e.status==code,"Expected "+code+", got "+e.status); }
    }
    private static void check(boolean condition,String label) { checks++; if(!condition) throw new AssertionError(label); }
}
