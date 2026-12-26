package com.jack.downloader;

import java.util.List;

public final class PublicDownloadPolicyTest {
    private static int checked = 0;
    public static void main(String[] args) {
        for (String error : new String[] {
                "HTTP Error 401: Unauthorized", "HTTP Error 403: Forbidden", "HTTP Error 429",
                "Please sign in", "Login required", "This video is private video",
                "This video is DRM protected", "This video is not available in your country",
                "Unsupported URL: access denied", "Unable to extract: CAPTCHA",
                "No video formats found! Use cookies", "Requested format is not available; login required",
                "This content is members-only", "HTTP Error 404", "HTTP Error 410", "Verify you are not a bot"
        }) {
            check(PublicDownloadPolicy.classify(error) == PublicDownloadPolicy.Failure.RESTRICTED, error);
            check(!PublicDownloadPolicy.mayTryGeneric(error), "No generic retry: " + error);
            check(!PublicDownloadPolicy.mayTryOtherFormat(error), "No format retry: " + error);
        }

        for (String error : new String[]{"Unsupported URL", "Unable to extract video",
                "No video formats found", "No video could be found"}) {
            check(PublicDownloadPolicy.mayTryGeneric(error), "Public extraction fallback: " + error);
            check(!PublicDownloadPolicy.mayTryOtherFormat(error), "Not a format issue: " + error);
        }
        check(PublicDownloadPolicy.mayTryOtherFormat("Requested format is not available"),
                "Ordinary format fallback");
        check(PublicDownloadPolicy.mayTryOtherFormat("FFmpeg postprocessing failed"), "Merge fallback");
        check(!PublicDownloadPolicy.mayTryGeneric("Network is unreachable"), "No generic after network failure");
        check(!PublicDownloadPolicy.mayTryOtherFormat("No space left on device"), "No download retry on disk full");

        check(PublicDownloadPolicy.mayTryDirect("auto", 0, true, "Unsupported URL"), "Automatic direct media fallback");
        check(!PublicDownloadPolicy.mayTryDirect("auto", 720, true, "Unsupported URL"), "Respect requested quality");
        check(!PublicDownloadPolicy.mayTryDirect("mp3", 0, true, "Unsupported URL"), "Respect explicit format");
        check(!PublicDownloadPolicy.mayTryDirect("auto", 0, false, "Unsupported URL"), "Named and generic extractors first");
        for (String blocked : new String[]{"HTTP Error 403: Forbidden", "Unsupported URL: HTTP 403",
                "Unsupported URL: status code 429", "No video found: login required", "DRM protected"}) {
            check(!PublicDownloadPolicy.mayTryDirect("auto",0,true,blocked), "No direct alternate after restriction");
            check(!PublicDownloadPolicy.mayTryGeneric(blocked), "No generic alternate after restriction");
        }

        List<String[]> normal = PublicDownloadPolicy.publicOptions(false);
        check(has(normal, "--ignore-config"), "No local configuration");
        check(has(normal, "--no-cookies"), "No imported cookies");
        check(has(normal, "--no-cookies-from-browser"), "No browser cookie access");
        check(has(normal, "--no-geo-bypass"), "No geo bypass");
        check(has(normal, "--no-allow-unplayable-formats"), "No DRM allowance");
        check(!has(normal, "--force-generic-extractor"), "Built-in extractors first");
        check(has(PublicDownloadPolicy.publicOptions(true), "--force-generic-extractor"),
                "Generic retry uses generic extractor");

        List<String[]> auto = PublicDownloadPolicy.downloadOptions("auto", 1080, 0, false);
        check(value(auto, "-f").contains("[height<=1080]"), "Known-height selection");
        check(value(auto, "-f").contains("[height<=?1080]"), "Unknown-height fallback");
        check(!value(auto, "-f").endsWith("/best"), "No silent above-limit fallback");
        check("mp4/mkv".equals(value(auto, "--merge-output-format")), "Compatible/native merge containers");
        check("3".equals(value(auto, "--concurrent-fragments")), "Parallel public fragments");
        check(has(auto, "--abort-on-unavailable-fragments"), "Avoid incomplete result");
        check(has(auto, "--continue"), "Resume fragments within the same attempt");
        check(value(PublicDownloadPolicy.downloadOptions("auto", 4320, 0, false), "-f").contains("4320"), "8K selection");
        check(!value(PublicDownloadPolicy.downloadOptions("auto", 0, 0, false), "-f").contains("height"), "Unlimited source quality");
        check("mp4".equals(value(PublicDownloadPolicy.downloadOptions("mp4", 720, 0, true), "--remux-video")), "MP4 output");
        check("mp3".equals(value(PublicDownloadPolicy.downloadOptions("mp3", 0, 0, false), "--audio-format")), "MP3 conversion");
        String audioFallback = value(PublicDownloadPolicy.downloadOptions("mp3", 0, 1, false), "-f");
        check(!audioFallback.endsWith("/best"), "Audio fallback must not save a video");
        check(!has(auto, "--ignore-errors"), "Do not hide errors");
        System.out.println("PASS: " + checked + " public download policy assertions.");
    }

    private static String value(List<String[]> rows, String key) {
        for (String[] row : rows) if (row[0].equals(key)) return row.length > 1 ? row[1] : "";
        return null;
    }
    private static boolean has(List<String[]> rows, String key) { return value(rows, key) != null; }
    private static void check(boolean condition, String message) {
        checked++;
        if (!condition) throw new AssertionError(message);
    }
}
