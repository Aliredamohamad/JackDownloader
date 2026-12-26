package com.jack.downloader;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Shared yt-dlp options for anonymous, authorized public media. No site allowlist. */
final class PublicDownloadPolicy {
    enum Failure { RESTRICTED, EXTRACTION, FORMAT, NETWORK, STORAGE, OTHER }

    private PublicDownloadPolicy() {}

    // Each row has either a flag only or a flag and its argument.
    static List<String[]> publicOptions(boolean generic) {
        List<String[]> options = new ArrayList<>();
        flag(options, "--ignore-config");
        flag(options, "--no-cookies");
        flag(options, "--no-cookies-from-browser");
        flag(options, "--no-playlist");
        // Never opt into geo bypass or unplayable/DRM formats.
        flag(options, "--no-geo-bypass");
        flag(options, "--no-allow-unplayable-formats");
        pair(options, "--socket-timeout", "25");
        pair(options, "--extractor-retries", "2");
        if (generic) flag(options, "--force-generic-extractor");
        return options;
    }

    static List<String[]> downloadOptions(String extension, int maxHeight, int attempt, boolean generic) {
        List<String[]> options = publicOptions(generic);
        flag(options, "--no-mtime");
        flag(options, "--no-overwrites");
        flag(options, "--continue");
        // Do not silently save an incomplete video when a segment is missing.
        flag(options, "--abort-on-unavailable-fragments");
        pair(options, "--retries", "5");
        pair(options, "--fragment-retries", "5");
        pair(options, "--retry-sleep", "http:linear=1::2");
        pair(options, "--retry-sleep", "fragment:linear=1::2");
        pair(options, "--concurrent-fragments", "3");

        String ext = extension == null ? "auto" : extension;
        if (isAudio(ext)) {
            if (attempt == 0) {
                pair(options, "-f", "bestaudio/best");
                flag(options, "--extract-audio");
                pair(options, "--audio-format", ext);
                pair(options, "--audio-quality", "2");
            } else {
                // A conversion failure must not silently save a video as audio.
                pair(options, "-f", "bestaudio[ext=m4a]/bestaudio");
            }
            return options;
        }

        String limit = maxHeight > 0 ? "[height<=" + maxHeight + "]" : "";
        // Direct files and public streams sometimes publish no resolution metadata.
        // Prefer known resolutions first; only then consider unknown resolutions.
        String unknown = maxHeight > 0 ? "[height<=?" + maxHeight + "]" : "";
        String known = "bv*" + limit + "+ba/b" + limit;
        String unlabelled = maxHeight > 0 ? "/bv*" + unknown + "+ba/b" + unknown : "";
        String combined = "b" + limit + (maxHeight > 0 ? "/b" + unknown : "");
        String compatible = "bv" + limit + "[ext=mp4]+ba[ext=m4a]/b" + limit + "[ext=mp4]";

        if ("auto".equals(ext)) {
            if (attempt == 0) {
                pair(options, "-f", known + unlabelled);
                pair(options, "-S", "res,ext");
                pair(options, "--merge-output-format", "mp4/mkv");
            } else if (attempt == 1) {
                pair(options, "-f", "b" + limit + "[ext=mp4]/" + combined);
            } else {
                pair(options, "-f", known + unlabelled);
                pair(options, "--merge-output-format", "mp4/mkv");
            }
        } else if (attempt == 0) {
            String selector = "mp4".equals(ext) ? compatible + "/" + known + unlabelled : known + unlabelled;
            pair(options, "-f", selector);
            pair(options, "--merge-output-format", "mp4/mkv");
            pair(options, "--remux-video", ext);
        } else if (attempt == 1) {
            pair(options, "-f", combined);
            pair(options, "--remux-video", ext);
        } else {
            // Last compatibility attempt preserves the source format, disclosed in the UI.
            pair(options, "-f", known + unlabelled);
        }
        return options;
    }

    static boolean isAudio(String ext) {
        return "mp3".equals(ext) || "m4a".equals(ext) || "wav".equals(ext)
                || "flac".equals(ext) || "opus".equals(ext);
    }

    static Failure classify(String raw) {
        String m = String.valueOf(raw).toLowerCase(Locale.ROOT);
        // Check restrictions before ambiguous extractor or format messages.
        if (java.util.regex.Pattern.compile("\\b(?:http(?: error)?|status(?: code)?)\\s*[: ]?\\s*(?:401|403|407|429|451|404|410)\\b").matcher(m).find())
            return Failure.RESTRICTED;
        if (contains(m, "login", "log in", "sign in", "sign-in", "authentication",
                "private video", "private content", "this video is private", "members-only", "members only",
                "requires an account", "registered users", "not publicly available", "not authorized",
                "subscribers only", "subscription", "purchase", "paywall", "premium only",
                "cookies", "drm", "protected content", "encrypted", "age-restricted", "age restricted",
                "age verification", "confirm your age", "country", "geo-restricted",
                "geographic", "region", "not available in your location", "forbidden",
                "unauthorized", "access denied", "permission denied", "http error 401",
                "http error 403", "http error 407", "http error 429", "http error 451", "too many requests", "rate limit",
                "captcha", "cloudflare", "not a bot", "bot detection", "blocked",
                "video unavailable", "video is not available", "removed", "http error 404",
                "http error 410")) {
            return Failure.RESTRICTED;
        }
        if (contains(m, "no space left", "enospc", "disk full", "تعذّر حفظ", "تعذر حفظ"))
            return Failure.STORAGE;
        if (contains(m, "requested format", "ffmpeg", "postprocess", "post-process",
                "remux", "conversion", "merge", "لم ينتج ملف", "لم يعثر على ملف"))
            return Failure.FORMAT;
        if (contains(m, "unsupported url", "unsupported site", "unable to extract",
                "no video formats", "no video could be found", "no video found",
                "failed to extract", "no media found", "unable to recognize"))
            return Failure.EXTRACTION;
        if (contains(m, "timeout", "timed out", "connection reset", "network is unreachable",
                "temporary failure", "http error 500", "http error 502", "http error 503",
                "http error 504"))
            return Failure.NETWORK;
        return Failure.OTHER;
    }

    static boolean mayTryGeneric(String error) {
        return classify(error) == Failure.EXTRACTION;
    }

    static boolean mayTryDirect(String mode, int height, boolean genericAlreadyTried, String error) {
        return "auto".equals(mode) && height == 0 && genericAlreadyTried
                && classify(error) == Failure.EXTRACTION;
    }

    static boolean mayTryOtherFormat(String error) {
        return classify(error) == Failure.FORMAT;
    }

    private static boolean contains(String value, String... phrases) {
        for (String phrase : phrases) if (value.contains(phrase)) return true;
        return false;
    }
    private static void flag(List<String[]> options, String key) { options.add(new String[]{key}); }
    private static void pair(List<String[]> options, String key, String val) { options.add(new String[]{key, val}); }
}
