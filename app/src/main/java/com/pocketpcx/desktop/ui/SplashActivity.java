package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import com.pocketpcx.desktop.R;
import com.pocketpcx.desktop.security.SandboxPaths;

/**
 * Clean fullscreen animated startup intro playing res/raw/intro_video.mp4
 * directly via TextureView + MediaPlayer + AssetFileDescriptor (reliable on Android 8-16).
 *
 * - Plays at 2.15x speed (~3.7s total instead of 8s) so launch feels crisp and instant.
 * - Zero static app icon flash, zero Skip button, zero overlapping bottom badges.
 * - Automatic safety cutoff ensures the splash screen never hangs on any device.
 */
public class SplashActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final int BG_COLOR = Color.parseColor("#040B2A");
    private static final float INTRO_SPEED = 2.15f;
    private static final long SAFETY_TIMEOUT_MS = 4600L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextureView textureView;
    private MediaPlayer mediaPlayer;
    private Surface videoSurface;
    private int videoW = 1080;
    private int videoH = 1920;
    private volatile boolean navigated = false;

    private final Runnable goHomeRunnable = this::navigateHome;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SandboxPaths.ensureAll(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG_COLOR);

        textureView = new TextureView(this);
        textureView.setSurfaceTextureListener(this);
        root.addView(textureView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
        applyFullscreen();

        // Hard safety timeout: never keep user waiting longer than ~4.6s even if decoder stalls
        handler.postDelayed(goHomeRunnable, SAFETY_TIMEOUT_MS);
    }

    private void applyFullscreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int width, int height) {
        startPlayback(surfaceTexture, width, height);
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surfaceTexture, int width, int height) {
        applyCenterCropTransform(width, height);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surfaceTexture) {
        releasePlayer();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surfaceTexture) { }

    private void startPlayback(SurfaceTexture st, int viewW, int viewH) {
        if (navigated || isFinishing() || isDestroyed()) return;
        releasePlayer();
        AssetFileDescriptor afd = null;
        try {
            afd = getResources().openRawResourceFd(R.raw.intro_video);
            if (afd == null) {
                navigateHome();
                return;
            }
            videoSurface = new Surface(st);
            final MediaPlayer mp = new MediaPlayer();
            mediaPlayer = mp;
            mp.setSurface(videoSurface);
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build());
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            mp.setLooping(false);
            mp.setOnVideoSizeChangedListener((player, vw, vh) -> {
                if (vw > 0 && vh > 0) {
                    videoW = vw;
                    videoH = vh;
                    applyCenterCropTransform(textureView.getWidth(), textureView.getHeight());
                }
            });
            mp.setOnPreparedListener(player -> {
                if (navigated || isFinishing() || isDestroyed()) return;
                applyCenterCropTransform(viewW, viewH);
                try {
                    PlaybackParams params = player.getPlaybackParams();
                    params.setSpeed(INTRO_SPEED);
                    params.setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_MUTE);
                    player.setPlaybackParams(params);
                } catch (Throwable t1) {
                    try {
                        PlaybackParams fallback = new PlaybackParams().setSpeed(1.5f);
                        fallback.setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_MUTE);
                        player.setPlaybackParams(fallback);
                    } catch (Throwable ignored) { }
                }
                player.start();
            });
            mp.setOnCompletionListener(player -> navigateHome());
            mp.setOnErrorListener((player, what, extra) -> {
                navigateHome();
                return true;
            });
            mp.prepareAsync();
        } catch (Throwable t) {
            navigateHome();
        } finally {
            if (afd != null) {
                try { afd.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private void applyCenterCropTransform(int viewW, int viewH) {
        if (textureView == null || viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return;
        float scaleX = (float) viewW / videoW;
        float scaleY = (float) viewH / videoH;
        // Center-crop in portrait so the animation fills edge-to-edge with zero borders
        float scale = Math.max(scaleX, scaleY);
        float scaledW = videoW * scale;
        float scaledH = videoH * scale;
        Matrix matrix = new Matrix();
        matrix.setScale(scaledW / viewW, scaledH / viewH, viewW * 0.5f, viewH * 0.5f);
        textureView.setTransform(matrix);
    }

    private void releasePlayer() {
        MediaPlayer mp = mediaPlayer;
        mediaPlayer = null;
        if (mp != null) {
            try { mp.stop(); } catch (Throwable ignored) { }
            try { mp.reset(); } catch (Throwable ignored) { }
            try { mp.release(); } catch (Throwable ignored) { }
        }
        Surface s = videoSurface;
        videoSurface = null;
        if (s != null) {
            try { s.release(); } catch (Throwable ignored) { }
        }
    }

    private void navigateHome() {
        if (navigated || isFinishing()) return;
        navigated = true;
        handler.removeCallbacks(goHomeRunnable);
        releasePlayer();
        startActivity(new Intent(SplashActivity.this, HomeActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    @Override
    protected void onPause() {
        super.onPause();
        MediaPlayer mp = mediaPlayer;
        if (mp != null) {
            try { if (mp.isPlaying()) mp.pause(); } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
        super.onDestroy();
    }
}
