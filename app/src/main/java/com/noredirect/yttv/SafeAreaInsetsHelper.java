package com.noredirect.yttv;

import android.os.Build;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.OnApplyWindowInsetsListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Applies Android system bar + display cutout (notch / punch-hole) safe-area padding
 * consistently across Android 4.4 through Android 15+.
 */
public final class SafeAreaInsetsHelper {

    public interface InsetsCallback {
        void onInsets(int left, int top, int right, int bottom);
    }

    private SafeAreaInsetsHelper() {}

    public static void applyTopBottom(final View target) {
        applyPadding(target, true, true);
    }

    public static void applyTopOnly(final View target) {
        applyPadding(target, true, false);
    }

    public static void applyPadding(final View target, final boolean applyTop, final boolean applyBottom) {
        if (target == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT) {
            return;
        }
        final int baseLeft = target.getPaddingLeft();
        final int baseTop = target.getPaddingTop();
        final int baseRight = target.getPaddingRight();
        final int baseBottom = target.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(target, new OnApplyWindowInsetsListener() {
            @NonNull
            @Override
            public WindowInsetsCompat onApplyWindowInsets(@NonNull View v, @NonNull WindowInsetsCompat windowInsets) {
                Insets bars = windowInsets.getInsets(
                        WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(
                        baseLeft + bars.left,
                        baseTop + (applyTop ? bars.top : 0),
                        baseRight + bars.right,
                        baseBottom + (applyBottom ? bars.bottom : 0)
                );
                return windowInsets;
            }
        });
        ViewCompat.requestApplyInsets(target);
    }

    public static void listenInsets(final View target, final InsetsCallback callback) {
        if (target == null || callback == null) {
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT) {
            callback.onInsets(0, 0, 0, 0);
            return;
        }
        ViewCompat.setOnApplyWindowInsetsListener(target, new OnApplyWindowInsetsListener() {
            @NonNull
            @Override
            public WindowInsetsCompat onApplyWindowInsets(@NonNull View v, @NonNull WindowInsetsCompat windowInsets) {
                Insets bars = windowInsets.getInsets(
                        WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                callback.onInsets(bars.left, bars.top, bars.right, bars.bottom);
                return windowInsets;
            }
        });
        ViewCompat.requestApplyInsets(target);
    }
}
