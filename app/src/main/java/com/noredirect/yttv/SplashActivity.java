package com.noredirect.yttv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AlphaAnimation;
import android.widget.TextView;

/**
 * Initial splash screen displayed on app launch before opening MainActivity.
 */
public class SplashActivity extends Activity {

    private static final long SPLASH_DURATION_MS = 1800L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable launchMainRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing()) {
                Intent intent = new Intent(SplashActivity.this, MainActivity.class);
                startActivity(intent);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
                finish();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyEdgeToEdge();
        setContentView(R.layout.activity_splash);

        View content = findViewById(R.id.splash_content);
        if (content != null) {
            AlphaAnimation fadeIn = new AlphaAnimation(0.0f, 1.0f);
            fadeIn.setDuration(450);
            content.startAnimation(fadeIn);
        }

        TextView creditView = findViewById(R.id.splash_credit_text);
        if (creditView != null) {
            String credit = getString(R.string.splash_credit);
            int idx = credit.indexOf("Minhaj");
            if (idx >= 0) {
                SpannableString styled = new SpannableString(credit);
                styled.setSpan(
                        new ForegroundColorSpan(Color.parseColor("#FF2636")),
                        idx,
                        idx + "Minhaj".length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                );
                creditView.setText(styled);
            }
            AlphaAnimation creditFade = new AlphaAnimation(0.0f, 1.0f);
            creditFade.setDuration(450);
            creditView.startAnimation(creditFade);
        }

        handler.postDelayed(launchMainRunnable, SPLASH_DURATION_MS);
    }

    @SuppressWarnings("deprecation")
    private void applyEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Window window = getWindow();
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.parseColor("#161A28"));
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            );
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(launchMainRunnable);
        super.onDestroy();
    }
}
