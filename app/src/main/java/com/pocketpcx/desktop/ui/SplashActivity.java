package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.VideoView;
import com.pocketpcx.desktop.R;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;

/**
 * Animated startup intro screen playing the custom PocketPCX mascot video (res/raw/intro_video.mp4),
 * with graceful static logo fallback, Skip button, safety timeout, and real readiness badges.
 */
public class SplashActivity extends Activity {
    private static final String BG_HEX = "#030A2E";
    private static final long FALLBACK_DELAY_MS = 1400L;
    private static final long SAFETY_TIMEOUT_MS = 9500L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private VideoView videoView;
    private ImageView fallbackArt;
    private volatile boolean navigated = false;

    private final Runnable goHomeRunnable = this::navigateHome;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SandboxPaths.ensureAll(this);
        getWindow().setStatusBarColor(Color.parseColor(BG_HEX));
        getWindow().setNavigationBarColor(Color.parseColor(BG_HEX));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor(BG_HEX));

        // Static fallback logo (also visible immediately before first video frame decodes)
        fallbackArt = new ImageView(this);
        fallbackArt.setImageResource(R.drawable.splash_art);
        fallbackArt.setScaleType(ImageView.ScaleType.FIT_CENTER);
        fallbackArt.setAdjustViewBounds(true);
        FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        int pad = UiKit.dp(this, 36);
        fallbackArt.setPadding(pad, pad, pad, UiKit.dp(this, 88));
        root.addView(fallbackArt, fbLp);

        // Full-bleed aspect-preserving animated intro video
        videoView = new VideoView(this);
        videoView.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams vidLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        root.addView(videoView, vidLp);

        // Top-right Skip pill for instant entry
        TextView skipBtn = new TextView(this);
        skipBtn.setText("Skip  ›");
        skipBtn.setTextSize(12);
        skipBtn.setTextColor(Color.WHITE);
        skipBtn.setBackground(UiKit.pill(0x9908143A, 0x77FFFFFF, this));
        skipBtn.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 7), UiKit.dp(this, 14), UiKit.dp(this, 7));
        skipBtn.setOnClickListener(v -> navigateHome());
        FrameLayout.LayoutParams skipLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        skipLp.topMargin = UiKit.dp(this, 40);
        skipLp.rightMargin = UiKit.dp(this, 18);
        root.addView(skipBtn, skipLp);

        // Bottom live readiness pills
        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown";
        LinearLayout pillRow = UiKit.row(this);
        pillRow.setGravity(Gravity.CENTER);
        pillRow.addView(UiKit.badge(this, abi.toUpperCase(), 0xCC0C1A42));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = UiKit.dp(this, 8);
        TextView core = UiKit.badge(this, NativeCore.isLoaded() ? "CORE OK" : "CORE ERR",
                NativeCore.isLoaded() ? UiKit.OK : UiKit.ERR);
        pillRow.addView(core, lp);
        TextView eng = UiKit.badge(this, SandboxPaths.hasPocketNtKernel(this) ? "ENGINE READY" : "NO ENGINE",
                SandboxPaths.hasPocketNtKernel(this) ? UiKit.ACCENT : UiKit.WARN);
        pillRow.addView(eng, lp);
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        pillLp.bottomMargin = UiKit.dp(this, 32);
        root.addView(pillRow, pillLp);

        setContentView(root);
        startIntroVideo();
    }

    private void startIntroVideo() {
        handler.postDelayed(goHomeRunnable, SAFETY_TIMEOUT_MS);
        try {
            Uri uri = Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.intro_video);
            videoView.setOnPreparedListener(mp -> {
                if (navigated || isFinishing() || isDestroyed()) return;
                mp.setLooping(false);
                mp.setOnInfoListener((m, what, extra) -> {
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        videoView.setVisibility(View.VISIBLE);
                        fallbackArt.animate().alpha(0f).setDuration(180).withEndAction(
                                () -> fallbackArt.setVisibility(View.GONE)).start();
                        return true;
                    }
                    return false;
                });
                videoView.setVisibility(View.VISIBLE);
                videoView.start();
            });
            videoView.setOnCompletionListener(mp -> navigateHome());
            videoView.setOnErrorListener((mp, what, extra) -> {
                fallbackToStatic();
                return true;
            });
            videoView.setVideoURI(uri);
        } catch (Throwable ignored) {
            fallbackToStatic();
        }
    }

    private void fallbackToStatic() {
        if (videoView != null) videoView.setVisibility(View.GONE);
        if (fallbackArt != null) {
            fallbackArt.setAlpha(1f);
            fallbackArt.setVisibility(View.VISIBLE);
        }
        handler.removeCallbacks(goHomeRunnable);
        handler.postDelayed(goHomeRunnable, FALLBACK_DELAY_MS);
    }

    private void navigateHome() {
        if (navigated || isFinishing()) return;
        navigated = true;
        handler.removeCallbacks(goHomeRunnable);
        try {
            if (videoView != null && videoView.isPlaying()) videoView.stopPlayback();
        } catch (Throwable ignored) { }
        startActivity(new Intent(SplashActivity.this, HomeActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            if (videoView != null && videoView.isPlaying()) videoView.pause();
        } catch (Throwable ignored) { }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try {
            if (videoView != null) videoView.stopPlayback();
        } catch (Throwable ignored) { }
        super.onDestroy();
    }
}
