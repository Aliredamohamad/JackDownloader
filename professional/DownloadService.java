package com.jack.downloader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.TextUtils;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import kotlin.Unit;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class DownloadService extends Service {
    public static final String ACTION_START = "com.jack.downloader.START";
    public static final String ACTION_CANCEL = "com.jack.downloader.CANCEL";
    public static final String ACTION_STATUS = "com.jack.downloader.STATUS";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_EXTENSION = "extension";
    public static final String EXTRA_HEIGHT = "height";
    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_PROGRESS = "progress";
    public static final String EXTRA_ACTIVE = "active";
    public static volatile boolean running = false;

    private static final String CHANNEL_PROGRESS = "jack_download_progress";
    private static final String CHANNEL_RESULT = "jack_download_result";
    private static final int NOTIF_PROGRESS = 1701;
    private static final int NOTIF_RESULT = 1702;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile String currentProcess;
    private volatile int progress;
    private volatile long lastShown;
    private NotificationManager notifications;

    @Override public void onCreate() {
        super.onCreate();
        notifications = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel active = new NotificationChannel(CHANNEL_PROGRESS, "عمليات التنزيل",
                    NotificationManager.IMPORTANCE_LOW);
            active.setDescription("حالة التنزيل ومدة تقدمه");
            NotificationChannel results = new NotificationChannel(CHANNEL_RESULT, "نتائج التنزيل",
                    NotificationManager.IMPORTANCE_DEFAULT);
            results.setDescription("اكتمل التنزيل أو فشل");
            notifications.createNotificationChannel(active);
            notifications.createNotificationChannel(results);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : intent.getAction();
        if (ACTION_CANCEL.equals(action)) {
            cancelled.set(true);
            String process = currentProcess;
            if (process != null) new Thread(() -> {
                try { YoutubeDL.getInstance().destroyProcessById(process); }
                catch (Exception ignored) { }
            }, "jack-download-cancel").start();
            updateState("جارٍ إلغاء التنزيل...", progress, true);
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action) || intent == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;

        String url = MainActivity.extractUrl(intent.getStringExtra(EXTRA_URL));
        if (url == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        String extension = intent.getStringExtra(EXTRA_EXTENSION);
        int height = intent.getIntExtra(EXTRA_HEIGHT, 1080);
        if (TextUtils.isEmpty(extension)) extension = "auto";
        final String requestedExtension = extension;
        running = true;
        cancelled.set(false);
        progress = 0;
        lastShown = 0;

        Notification first = buildProgressNotification("بدأ التنزيل • جارٍ التحضير", 0);
        try {
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(NOTIF_PROGRESS, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTIF_PROGRESS, first);
        } catch (Exception ex) {
            running = false;
            updateState("لم يبدأ التنزيل: " + message(ex), 0, false);
            stopSelf();
            return START_NOT_STICKY;
        }
        updateState("بدأ التنزيل • يمكنك مغادرة التطبيق", 0, true);
        executor.execute(() -> runDownload(url, requestedExtension, height));
        return START_NOT_STICKY;
    }

    private Notification.Builder baseNotification(String channel) {
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, channel)
                : new Notification.Builder(this);
        Intent openApp = new Intent(this, MainActivity.class);
        openApp.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent open = PendingIntent.getActivity(this, 4, openApp,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Jack Downloader")
                .setContentIntent(open)
                .setAutoCancel(false);
        return builder;
    }

    private Notification buildProgressNotification(String status, int pct) {
        Notification.Builder b = baseNotification(CHANNEL_PROGRESS)
                .setContentText(status)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setProgress(100, Math.max(0, Math.min(100, pct)), pct == 0);
        Intent cancel = new Intent(this, DownloadService.class);
        cancel.setAction(ACTION_CANCEL);
        PendingIntent pi = PendingIntent.getService(this, 5, cancel,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "إلغاء", pi);
        return b.build();
    }

    private void updateState(String status, int pct, boolean active) {
        getSharedPreferences("download_state", MODE_PRIVATE).edit()
                .putString("status", status).putInt("progress", pct)
                .putBoolean("active", active).apply();
        Intent message = new Intent(ACTION_STATUS);
        message.setPackage(getPackageName());
        message.putExtra(EXTRA_STATUS, status);
        message.putExtra(EXTRA_PROGRESS, pct);
        message.putExtra(EXTRA_ACTIVE, active);
        sendBroadcast(message);
    }

    private void showProgress(String status, int pct) {
        progress = pct;
        long now = SystemClock.elapsedRealtime();
        if (now - lastShown < 900 && pct != 100) return;
        lastShown = now;
        updateState(status, pct, true);
        try { notifications.notify(NOTIF_PROGRESS, buildProgressNotification(status, pct)); }
        catch (Exception ignored) { }
    }

    private void notifyResult(String title, String detail, boolean success) {
        Notification.Builder b = baseNotification(CHANNEL_RESULT)
                .setContentTitle(title)
                .setContentText(detail)
                .setAutoCancel(true)
                .setOngoing(false)
                .setCategory(Notification.CATEGORY_STATUS)
                .setSmallIcon(success ? android.R.drawable.stat_sys_download_done
                        : android.R.drawable.stat_notify_error);
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_DEFAULT);
        try { notifications.notify(NOTIF_RESULT, b.build()); }
        catch (Exception ignored) { }
    }

    private void runDownload(String url, String extension, int maxHeight) {
        File staging = null;
        String jobId = "jack_" + UUID.randomUUID().toString();
        boolean succeeded = false;
        String diagnostic = "";
        String stage = "تجهيز التنزيل";
        String lastFailure = "لم ينجح التنزيل من المصدر المحدد";
        int formatAttempts = PublicDownloadPolicy.isAudio(extension) ? 2 : 3;
        int formatAttempt = 0;
        boolean generic = false;
        boolean tryDirect = false;
        try {
            if (cancelled.get()) return;
            File parent = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (parent == null) parent = getFilesDir();
            staging = new File(parent, jobId);
            if (!staging.mkdirs() && !staging.isDirectory())
                throw new IOException("تعذّر إنشاء مجلد التنزيل المؤقت");

            if ("original".equals(extension)) {
                stage = "استلام الملف الأصلي عبر HTTPS";
                File file = downloadOriginal(url, staging);
                if (cancelled.get()) return;
                stage = "حفظ الملف في الهاتف";
                savePublicDownload(file);
                succeeded = true;
                progress = 100;
                getSharedPreferences("download_state", MODE_PRIVATE).edit()
                        .remove("last_error").remove("last_diagnostic").apply();
                updateState("✓ اكتمل حفظ الملف الأصلي • Download/Jack Downloader", 100, false);
                return;
            }

            stage = "تهيئة الرابط لمحرك التنزيل";
            String resolved = url; // The extractor handles ordinary share redirects itself.
            if (cancelled.get()) return;
            stage = "تشغيل محرك yt-dlp";
            YoutubeDL.getInstance().init(getApplicationContext());
            FFmpeg.getInstance().init(getApplicationContext());

            // At most three format attempts and one extra public generic-extractor attempt.
            for (int step = 0; step < formatAttempts + 1 && !cancelled.get(); step++) {
                File attemptDir = new File(staging, "attempt-" + (step + 1));
                if (!attemptDir.mkdirs() && !attemptDir.isDirectory())
                    throw new IOException("تعذّر تجهيز مساحة التنزيل");

                String processId = jobId + "_" + (step + 1);
                currentProcess = processId;
                progress = 0;
                try {
                    YoutubeDLRequest request = makeRequest(
                            resolved, extension, maxHeight, attemptDir, formatAttempt, generic);
                    showProgress(generic
                            ? "جارٍ اكتشاف الوسائط العامة عبر المستخرج العام..."
                            : formatAttempt == 0 ? "جارٍ تنزيل الفيديو أو الصوت..."
                            : "جارٍ تجربة صيغة تنزيل بديلة...", 0);

                    YoutubeDL.getInstance().execute(request, processId, (percent, etaSeconds, line) -> {
                        if (cancelled.get()) return Unit.INSTANCE;
                        int pct = Math.max(0, Math.min(100, Math.round(percent)));
                        long eta = Math.max(0L, etaSeconds);
                        showProgress(String.format(Locale.ROOT,
                                "جارٍ التنزيل %d%% • متبقٍ نحو %d ثانية", pct, eta), pct);
                        return Unit.INSTANCE;
                    });

                    if (cancelled.get()) return;

                    File[] downloaded = attemptDir.listFiles((folder, name) -> {
                        String n = name.toLowerCase(Locale.ROOT);
                        return isMediaFilename(n) && !n.contains(".part.");
                    });
                    if (downloaded == null || downloaded.length == 0)
                        throw new IOException("لم ينتج ملف مكتمل من رابط الفيديو");

                    showProgress("اكتمل الاستلام • جارٍ حفظ الملف في الهاتف...", 99);
                    int saved = 0;
                    for (File file : downloaded) {
                        if (cancelled.get()) return;
                        if (file.isFile() && file.length() > 0) {
                            try {
                                savePublicDownload(file);
                            } catch (IOException saveError) {
                                throw new IOException("تعذّر حفظ الملف: " + message(saveError), saveError);
                            }
                            saved++;
                        }
                    }
                    if (saved == 0) throw new IOException("لم يعثر على ملف نهائي صالح");
                    succeeded = true;
                    progress = 100;
                    getSharedPreferences("download_state", MODE_PRIVATE)
                            .edit().remove("last_error").remove("last_diagnostic").apply();
                    String result = formatAttempt > 0
                            ? "✓ اكتمل التنزيل بطريقة بديلة • تحقّق من صيغة الملف المحفوظ"
                            : "✓ اكتمل التنزيل • محفوظ في Download/Jack Downloader";
                    updateState(result, 100, false);
                    break;
                } catch (Exception problem) {
                    if (cancelled.get()) return;
                    lastFailure = friendlyFailure(problem);
                    diagnostic = PublicLinks.diagnostic(generic ? "المستخرج العام" : "محرك yt-dlp: استخراج/تنزيل", resolved, problem);
                    if (problem instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    String detail = problem.getMessage();
                    if (!generic && PublicDownloadPolicy.mayTryGeneric(detail)) {
                        generic = true;
                        showProgress("أجرّب اكتشاف الوسائط العامة في الصفحة...", 0);
                    } else if (PublicDownloadPolicy.mayTryDirect(extension, maxHeight, generic, detail)) {
                        tryDirect = true;
                        break;
                    } else if (formatAttempt + 1 < formatAttempts
                            && PublicDownloadPolicy.mayTryOtherFormat(detail)) {
                        formatAttempt++;
                        showProgress("تعذّرت الصيغة الحالية؛ أجرّب صيغة تنزيل أبسط...", 0);
                    } else {
                        break;
                    }
                } finally {
                    currentProcess = null;
                    deleteTree(attemptDir);
                }
            }
            if (!succeeded && tryDirect && !cancelled.get()) {
                // Only automatic source-quality mode, after an ordinary extraction failure.
                // Never attempt another route after a site denies access.
                diagnostic = "";
                stage = "فحص الملف العام المباشر";
                File file = downloadOriginal(resolved, staging);
                if (cancelled.get()) return;
                stage = "حفظ الملف في الهاتف";
                savePublicDownload(file);
                succeeded = true;
                progress = 100;
                getSharedPreferences("download_state", MODE_PRIVATE).edit()
                        .remove("last_error").remove("last_diagnostic").apply();
                updateState("✓ تم حفظ ملف المصدر بصيغته وجودته الأصلية • Download/Jack Downloader", 100, false);
                return;
            }
            if (!succeeded && !cancelled.get())
                throw new DownloadFailedException(lastFailure);
        } catch (Exception ex) {
            if (!cancelled.get()) {
                String error = ex instanceof DownloadFailedException ? ex.getMessage() : friendlyFailure(ex);
                if (diagnostic.isEmpty()) diagnostic = PublicLinks.diagnostic(stage, url, ex);
                getSharedPreferences("download_state", MODE_PRIVATE)
                        .edit().putString("last_error", error).putString("last_diagnostic", diagnostic).apply();
                updateState("فشل التنزيل: " + error, progress, false);
            }
        } finally {
            if (staging != null) deleteTree(staging);
            currentProcess = null;
            boolean wasCancelled = cancelled.get();
            running = false;
            if (wasCancelled) updateState("تم إلغاء التنزيل", 0, false);
            try { stopForeground(STOP_FOREGROUND_REMOVE); }
            catch (Exception ignored) { }
            if (succeeded) {
                notifyResult("اكتمل التنزيل ✓", "افتح Download/Jack Downloader", true);
            } else if (!wasCancelled) {
                notifyResult("لم يكتمل التنزيل", "افتح التطبيق لمعرفة السبب المحدّد", false);
            }
            stopSelf();
        }
    }

    private File downloadOriginal(String url, File staging) throws IOException {
        showProgress("جارٍ الاتصال برابط الملف المباشر...", 0);
        try (PublicLinks.Reply response = PublicLinks.openMedia(url)) {
            String ext = response.mediaExtension();
            if (ext == null) throw new IOException("ليس ملف وسائط مباشراً");
            File file = new File(staging, "Jack_" + System.currentTimeMillis() + "." + ext);
            long expected = response.length();
            long copied = 0;
            try (InputStream input = response.body(); OutputStream output = new FileOutputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (cancelled.get()) throw new IOException("تم الإلغاء");
                    output.write(buffer, 0, count);
                    copied += count;
                    int pct = expected > 0 ? (int)Math.min(98, 100.0 * copied / expected) : 0;
                    showProgress(String.format(Locale.ROOT, "جارٍ استلام الملف الأصلي • %.1f MB", copied / 1048576.0), pct);
                }
                output.flush();
            }
            if (copied == 0 || (expected >= 0 && copied != expected))
                throw new IOException("لم يصل الملف الأصلي كاملاً");
            return file;
        }
    }

    static YoutubeDLRequest publicRequest(String url, boolean generic) {
        YoutubeDLRequest request = new YoutubeDLRequest(url);
        addOptions(request, PublicDownloadPolicy.publicOptions(generic));
        return request;
    }

    private static void addOptions(YoutubeDLRequest request, java.util.List<String[]> options) {
        for (String[] value : options) {
            if (value.length == 1) request.addOption(value[0]);
            else request.addOption(value[0], value[1]);
        }
    }

    private YoutubeDLRequest makeRequest(String url, String extension,
            int maxHeight, File folder, int attempt, boolean generic) {
        YoutubeDLRequest request = new YoutubeDLRequest(url);
        addOptions(request, PublicDownloadPolicy.downloadOptions(extension, maxHeight, attempt, generic));
        request.addOption("-o",
                new File(folder, "%(title).100B [%(id)s].%(ext)s").getAbsolutePath());
        return request;
    }

    private static boolean isMediaFilename(String name) {
        return name.matches(".*\\.(mp4|m4v|mkv|webm|mov|avi|flv|3gp|ts|m2ts|mpg|mpeg|ogv|"
                + "mp3|m4a|aac|wav|flac|opus|ogg|oga|weba|wma|aiff|alac|mka|ac3)$");
    }

    static String friendlyFailure(Exception exception) {
        if (exception instanceof PublicLinks.LinkException) return exception.getMessage();
        String raw = exception.getMessage();
        if (TextUtils.isEmpty(raw)) raw = exception.getClass().getSimpleName();
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.contains("login required") || lower.contains("sign in")
                || lower.contains("authentication") || lower.contains("private video")
                || lower.contains("cookies")) {
            return "الموقع يطلب تسجيل الدخول أو أن الفيديو خاص. حاول رابطاً عاماً متاحاً.";
        }
        if (lower.contains("drm") || lower.contains("protected content")) {
            return "المحتوى محمي بنظام DRM ولا يمكن تنزيله بهذه الطريقة.";
        }
        if (lower.contains("403") || lower.contains("forbidden")) {
            return "رفض الموقع الوصول (403). قد يكون الرابط مقيداً أو يتطلب صلاحية.";
        }
        if (lower.contains("429") || lower.contains("too many requests")) {
            return "الموقع يقيّد كثرة الطلبات (429). جرّب لاحقاً.";
        }
        if (lower.contains("http error 404") || lower.contains("http error 410"))
            return "لم يعد الفيديو متاحاً على الرابط أو تم حذفه.";
        if (PublicDownloadPolicy.classify(raw) == PublicDownloadPolicy.Failure.RESTRICTED) {
            return "المصدر غير متاح للعامة أو يفرض قيود الوصول. جرّب رابطاً عاماً مصرحاً بتنزيله.";
        }
        if (lower.contains("unsupported url") || lower.contains("unsupported site")) {
            return "لم يجد المحرك وسائط عامة قابلة للتنزيل. جرّب رابط المنشور الأصلي أو تحديث المحرك.";
        }
        if (lower.contains("requested format is not available")
                || lower.contains("no video formats")) {
            return "الجودة أو الصيغة غير متاحة لهذا الرابط. اختر «تلقائي» أو جودة أقل.";
        }
        if (lower.contains("ffmpeg") || lower.contains("postprocess")) {
            return "تعذّر دمج أو تحويل المقطع. جرّب الصيغة التلقائية أو M4A للصوت.";
        }
        if (lower.contains("no space left") || lower.contains("enospc")
                || lower.contains("مساحة") || lower.contains("تعذّر حفظ")) {
            return "مساحة الهاتف غير كافية أو تعذر الحفظ. حرّر مساحة وأعد المحاولة.";
        }
        if (lower.contains("timed out") || lower.contains("timeout")
                || lower.contains("connection reset") || lower.contains("network is unreachable")) {
            return "انقطع الاتصال أو انتهت المهلة. افحص الإنترنت وأعد المحاولة.";
        }
        String technical = raw;
        int idx = Math.max(technical.lastIndexOf("ERROR:"), technical.lastIndexOf("Error:"));
        if (idx >= 0) technical = technical.substring(idx);
        technical = technical.split("\\r?\\n")[0].trim();
        technical = technical.replaceAll("https?://\\S+", "[رابط مخفي]");
        technical = technical.replaceAll("\\s+", " ");
        if (technical.length() > 250) technical = technical.substring(0, 250);
        if (TextUtils.isEmpty(technical)) technical = "خطأ غير معروف";
        return technical + " • جرّب وضع «تلقائي» أو رابطاً عاماً آخر.";
    }

    private void savePublicDownload(File source) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, source.getName());
            values.put(MediaStore.Downloads.MIME_TYPE, mimeFor(source.getName()));
            values.put(MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/Jack Downloader");
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("تعذر إنشاء الملف في مجلد التنزيلات");
            boolean copied = false;
            try {
                try (InputStream input = new FileInputStream(source);
                     OutputStream output = getContentResolver().openOutputStream(uri)) {
                    if (output == null) throw new IOException("تعذر فتح الملف للكتابة");
                    copyStream(input, output);
                }
                values.clear();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, values, null, null);
                copied = true;
            } finally {
                if (!copied) getContentResolver().delete(uri, null, null);
            }
        } else {
            File folder = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "Jack Downloader");
            if (!folder.exists() && !folder.mkdirs())
                throw new IOException("تعذر إنشاء مجلد التنزيلات");
            File output = findUniqueFile(folder, source.getName());
            boolean copied = false;
            try {
                try (InputStream input = new FileInputStream(source);
                     OutputStream stream = new FileOutputStream(output)) {
                    copyStream(input, stream);
                }
                copied = true;
            } finally {
                if (!copied) output.delete();
            }
            sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(output)));
        }
    }

    private void copyStream(InputStream input, OutputStream output) throws IOException {
        byte[] data = new byte[64 * 1024];
        int read;
        while ((read = input.read(data)) != -1) {
            if (cancelled.get()) throw new IOException("تم الإلغاء");
            output.write(data, 0, read);
        }
        output.flush();
    }

    private static File findUniqueFile(File folder, String name) {
        File file = new File(folder, name);
        int dot = name.lastIndexOf('.');
        String base = dot >= 0 ? name.substring(0, dot) : name;
        String suffix = dot >= 0 ? name.substring(dot) : "";
        int index = 1;
        while (file.exists()) file = new File(folder, base + " (" + (index++) + ")" + suffix);
        return file;
    }

    private static final class DownloadFailedException extends IOException {
        DownloadFailedException(String message) { super(message); }
    }

    private static String mimeFor(String filename) {
        int dot = filename.lastIndexOf('.');
        String ext = (dot >= 0 ? filename.substring(dot + 1) : "").toLowerCase(Locale.ROOT);
        switch (ext) {
            case "mp4":
            case "m4v": return "video/mp4";
            case "mkv": return "video/x-matroska";
            case "webm": return "video/webm";
            case "mov": return "video/quicktime";
            case "ts":
            case "m2ts": return "video/mp2t";
            case "avi": return "video/x-msvideo";
            case "flv": return "video/x-flv";
            case "3gp": return "video/3gpp";
            case "mpg":
            case "mpeg": return "video/mpeg";
            case "ogv": return "video/ogg";
            case "mp3": return "audio/mpeg";
            case "m4a": return "audio/mp4";
            case "wav": return "audio/wav";
            case "flac": return "audio/flac";
            case "opus": return "audio/opus";
            case "aac": return "audio/aac";
            case "ogg":
            case "oga": return "audio/ogg";
            case "weba": return "audio/webm";
            case "wma": return "audio/x-ms-wma";
            case "aiff": return "audio/aiff";
            case "alac": return "audio/mp4";
            case "mka": return "audio/x-matroska";
            case "ac3": return "audio/ac3";
            default: return "application/octet-stream";
        }
    }

    private static void deleteTree(File file) {
        if (file.isDirectory()) {
            File[] child = file.listFiles();
            if (child != null) for (File one : child) deleteTree(one);
        }
        file.delete();
    }

    private static String message(Exception error) {
        String msg = error.getMessage();
        if (TextUtils.isEmpty(msg)) return error.getClass().getSimpleName();
        return msg.length() > 170 ? msg.substring(0, 170) : msg;
    }

    @Override public void onTimeout(int startId, int foregroundServiceType) {
        cancelled.set(true);
        String process = currentProcess;
        if (process != null) {
            new Thread(() -> {
                try { YoutubeDL.getInstance().destroyProcessById(process); }
                catch (Exception ignored) { }
            }).start();
        }
        running = false;
        updateState("انتهت مدة التنزيل المسموحة في الخلفية", progress, false);
        stopSelf();
    }

    @Override public void onDestroy() {
        executor.shutdownNow();
        running = false;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
