package com.jack.downloader;

import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

final class ScreenInsets {
    private ScreenInsets() {}
    static void apply(View view) {
        if (Build.VERSION.SDK_INT < 35) return;
        final int left = view.getPaddingLeft(), top = view.getPaddingTop(),
                right = view.getPaddingRight(), bottom = view.getPaddingBottom();
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom);
            return insets;
        });
        view.requestApplyInsets();
    }
}
