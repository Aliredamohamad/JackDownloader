package com.jack.downloader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;

/** A user-driven public web browser; reads standard visible media elements, never intercepts requests. */
public class BrowserActivity extends Activity {
    static final String EXTRA_URL = "browser_url", EXTRA_DIRECT = "browser_direct";
    private static final int BG = 0xff0a1020, CARD = 0xff172941, TEXT = 0xffe7edf5, ACCENT = 0xff58d9c5;
    private WebView web;
    private EditText address;
    private TextView status;
    private ProgressBar progress;
    private Button usePage, mediaSources;
    private boolean mainFailed = false, loading = false;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setPadding(dp(10), dp(8), dp(10), dp(8));
        setContentView(root);
        ScreenInsets.apply(root);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button close = button("رجوع للتطبيق", false);
        close.setOnClickListener(v -> finish());
        top.addView(close, new LinearLayout.LayoutParams(-2, dp(48)));
        TextView title = new TextView(this);
        title.setText("Jack • المتصفح");
        title.setTextColor(TEXT);
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        root.addView(top);

        LinearLayout searchRow = new LinearLayout(this);
        address = new EditText(this);
        address.setSingleLine(true);
        address.setTextColor(TEXT);
        address.setHintTextColor(0xffa3b4ca);
        address.setTextSize(13);
        address.setPadding(dp(12), 0, dp(12), 0);
        address.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        address.setHint("https:// ... أو بحث");
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setBackground(surface(CARD));
        searchRow.addView(address, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button go = button("فتح", true);
        go.setOnClickListener(v -> navigateInput());
        searchRow.addView(go, new LinearLayout.LayoutParams(dp(70), dp(48)));
        root.addView(searchRow);
        address.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_GO) { navigateInput(); return true; }
            return false;
        });

        LinearLayout shortcuts = new LinearLayout(this);
        shortcut(shortcuts, "TikTok", "https://www.tiktok.com/");
        shortcut(shortcuts, "YouTube", "https://www.youtube.com/");
        shortcut(shortcuts, "Facebook", "https://www.facebook.com/");
        shortcut(shortcuts, "Vimeo", "https://vimeo.com/");
        root.addView(shortcuts);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));
        status = new TextView(this);
        status.setTextColor(0xffb3c2d7);
        status.setTextSize(12);
        status.setPadding(dp(3), dp(4), dp(3), dp(4));
        status.setText("افتح صفحة عامة أو اختر موقعاً.");
        root.addView(status);
        web = new WebView(this);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        if (android.os.Build.VERSION.SDK_INT >= 26) settings.setSafeBrowsingEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                if (PublicLinks.isHttps(request.getUrl().toString())) return false;
                return true; // no intent/file/javascript/non-HTTPS navigation
            }
            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                mainFailed = false; loading = true; refreshUse(); address.setText(url);
                status.setText("جارٍ فتح الصفحة...");
            }
            @Override public void onPageFinished(WebView v, String url) {
                loading = false; refreshUse();
                if (!mainFailed) status.setText("حلّل رابط الصفحة أو اختر مصادر الفيديو التي تعرضها.");
            }
            @Override public void onReceivedHttpError(WebView v, WebResourceRequest request, WebResourceResponse response) {
                if (request.isForMainFrame()) fail("استجابة الموقع: HTTP " + response.getStatusCode());
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) fail("تعذر فتح الصفحة.");
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int value) {
                progress.setProgress(value);
                progress.setVisibility(value >= 100 ? View.GONE : View.VISIBLE);
            }
        });
        // Standard WebView download notification only, not network/stream interception.
        web.setDownloadListener((url, userAgent, disposition, mime, length) -> {
            if (mainFailed || !PublicLinks.offeredMedia(url, mime, disposition)) {
                Toast.makeText(this, "اختر ملف فيديو أو صوت مباشر يتيحه الموقع.", Toast.LENGTH_SHORT).show();
                return;
            }
            new AlertDialog.Builder(this)
                .setTitle("الملف الأصلي")
                .setMessage("قدّم الموقع رابط ملف وسائط. نقله إلى واجهة التنزيل دون جلسة المتصفح؟ استخدمه فقط إذا كان التنزيل مصرحاً.")
                .setPositiveButton("اختيار الملف", (d, w) -> returnLink(url, true))
                .setNegativeButton("إلغاء", null).show();
        });

        LinearLayout bottom = new LinearLayout(this);
        Button back = button("السابق", false);
        back.setOnClickListener(v -> { if (web.canGoBack()) web.goBack(); });
        bottom.addView(back, new LinearLayout.LayoutParams(0, dp(50), 1));
        Button reload = button("تحديث", false);
        reload.setOnClickListener(v -> { if (web.getUrl() != null) web.reload(); });
        bottom.addView(reload, new LinearLayout.LayoutParams(0, dp(50), 1));
        usePage = button("تحليل رابط الصفحة", true);
        usePage.setOnClickListener(v -> {
            String url = web.getUrl();
            if (!mainFailed && !loading && PublicLinks.isHttps(url)) returnLink(url, false);
        });
        bottom.addView(usePage, new LinearLayout.LayoutParams(0, dp(50), 2));
        root.addView(bottom);
        mediaSources = button("مصادر الفيديو في الصفحة", true);
        mediaSources.setOnClickListener(v -> chooseVisibleMedia());
        root.addView(mediaSources, new LinearLayout.LayoutParams(-1, dp(48)));
        refreshUse();
        String incoming = getIntent().getStringExtra(EXTRA_URL);
        if (state != null) web.restoreState(state);
        else if (PublicLinks.isHttps(incoming)) web.loadUrl(incoming);
    }

    private void fail(String message) {
        mainFailed = true; loading = false; status.setText(message); refreshUse();
    }
    private void refreshUse() {
        boolean available = !mainFailed && !loading && web != null && PublicLinks.isHttps(web.getUrl());
        if (usePage != null) usePage.setEnabled(available);
        if (mediaSources != null) mediaSources.setEnabled(available);
    }
    // Inspect only standard, visible video elements and explicit download links
    // on the page the user opened; no requests are intercepted, no cookies or headers
    // are exported, and blob/DRM media is not used as a download source.
    private static final String VISIBLE_MEDIA_SCRIPT =
            "(function(){var out=[];function visible(e){var r=e.getBoundingClientRect(),s=getComputedStyle(e);"
            + "return r.width>0&&r.height>0&&s.visibility!=='hidden'&&s.display!=='none';}"
            + "function add(u,t,v){if(out.length>=40||!u)return;try{var a=new URL(u,document.baseURI);"
            + "if(a.protocol==='https:'&&!a.username&&!a.password)out.push({url:a.href,type:t||'',video:v});}catch(e){}}"
            + "document.querySelectorAll('video').forEach(function(v){if(!visible(v)||v.mediaKeys||"
            + "(v.currentSrc||'').startsWith('blob:'))return;"
            + "add(v.currentSrc,'',true);add(v.getAttribute('src'),v.getAttribute('type'),true);"
            + "v.querySelectorAll('source[src]').forEach(function(s){add(s.src,s.type,true);});});"
            + "document.querySelectorAll('a[download][href]').forEach(function(a){if(visible(a))add(a.href,a.type,false);});"
            + "return out;})()";

    private void chooseVisibleMedia() {
        if (mainFailed || loading || web == null) return;
        final String page = web.getUrl();
        if (!PublicLinks.isHttps(page)) return;
        mediaSources.setEnabled(false);
        status.setText("جارٍ قراءة مصادر الفيديو الظاهرة في الصفحة...");
        web.evaluateJavascript(VISIBLE_MEDIA_SCRIPT, raw -> {
            if (isFinishing() || isDestroyed() || web == null) return;
            refreshUse();
            if (mainFailed || loading || !page.equals(web.getUrl())) return;
            LinkedHashMap<String, Integer> found = new LinkedHashMap<>();
            try {
                JSONArray items = new JSONArray(raw);
                for (int i = 0; i < items.length() && found.size() < 20; i++) {
                    JSONObject item = items.optJSONObject(i);
                    if (item == null) continue;
                    String url = item.optString("url");
                    int kind = PublicLinks.pageMediaKind(url, item.optString("type"), item.optBoolean("video"));
                    if (kind != 0) {
                        Integer previous = found.get(url);
                        if (previous == null || kind == 2) found.put(url, kind);
                    }
                }
            } catch (Exception ignored) { }
            if (found.isEmpty()) {
                status.setText("لم يظهر مصدر فيديو مباشر في الصفحة. يمكنك تحليل رابط الصفحة.");
                return;
            }
            ArrayList<String> urls = new ArrayList<>(found.keySet());
            String[] labels = new String[urls.size()];
            for (int i = 0; i < urls.size(); i++) {
                String url = urls.get(i);
                String host = PublicLinks.host(url);
                Uri uri = Uri.parse(url);
                String name = uri.getLastPathSegment();
                if (name == null || name.isEmpty()) name = "فيديو";
                if (name.length() > 50) name = name.substring(0, 50) + "…";
                labels[i] = (found.get(url) == 2 ? "بث HLS/DASH" : "ملف وسائط") + " • " + host + "\n" + name;
            }
            status.setText(String.format(Locale.ROOT, "عُثر على %d مصدر وسائط ظاهر.", urls.size()));
            new AlertDialog.Builder(this).setTitle("اختر الفيديو الذي يحق لك حفظه")
                    .setItems(labels, (dialog, index) -> {
                        String url = urls.get(index);
                        if (!mainFailed && !loading && page.equals(web.getUrl()))
                            returnLink(url, found.get(url) == 1);
                    })
                    .setNegativeButton("إلغاء", null).show();
        });
    }

    private void navigateInput() {
        String text = address.getText().toString().trim();
        if (text.isEmpty()) return;
        String url;
        if (PublicLinks.isHttps(text)) url = text;
        else if (text.matches("[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}(/.*)?") && PublicLinks.isHttps("https://" + text)) url = "https://" + text;
        else if (text.contains("://")) {
            Toast.makeText(this, "المتصفح يدعم HTTPS فقط.", Toast.LENGTH_SHORT).show(); return;
        } else url = "https://www.google.com/search?q=" + Uri.encode(text);
        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(address.getWindowToken(), 0);
        web.loadUrl(url);
    }
    private void shortcut(LinearLayout row, String text, String url) {
        Button b = button(text, false);
        b.setTextSize(11);
        b.setOnClickListener(v -> web.loadUrl(url));
        row.addView(b, new LinearLayout.LayoutParams(0, dp(44), 1));
    }
    private void returnLink(String url, boolean direct) {
        if (!PublicLinks.isHttps(url)) return;
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_URL, url).putExtra(EXTRA_DIRECT, direct));
        finish();
    }
    private Button button(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text); b.setAllCaps(false); b.setTextSize(12);
        b.setTextColor(primary ? BG : TEXT);
        b.setBackground(surface(primary ? ACCENT : CARD));
        b.setPadding(dp(4), 0, dp(4), 0);
        return b;
    }
    private GradientDrawable surface(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(10)); d.setColor(color); d.setStroke(dp(1), BG); return d;
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    @Override protected void onSaveInstanceState(Bundle state) { super.onSaveInstanceState(state); web.saveState(state); }
    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else finish(); }
    @Override protected void onDestroy() {
        if (web != null) { web.stopLoading(); if (web.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup)web.getParent()).removeView(web); web.destroy(); }
        super.onDestroy();
    }
}
