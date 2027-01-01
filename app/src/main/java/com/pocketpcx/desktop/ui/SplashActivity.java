package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.pocketpcx.desktop.R;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;

/** Startup splash screen displaying the user's custom PocketPC X splash artwork and real readiness pills. */
public class SplashActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SandboxPaths.ensureAll(this);
        getWindow().setStatusBarColor(Color.parseColor("#00050F"));
        getWindow().setNavigationBarColor(Color.parseColor("#00050F"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#00050F"));
        root.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 24), UiKit.dp(this, 18), UiKit.dp(this, 28));

        ImageView art = new ImageView(this);
        art.setImageResource(R.drawable.splash_art);
        art.setScaleType(ImageView.ScaleType.FIT_CENTER);
        art.setAdjustViewBounds(true);
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        artLp.bottomMargin = UiKit.dp(this, 18);
        root.addView(art, artLp);

        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown";
        LinearLayout pillRow = UiKit.row(this);
        pillRow.setGravity(Gravity.CENTER);
        pillRow.addView(UiKit.badge(this, abi.toUpperCase(), UiKit.SURFACE_ALT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = UiKit.dp(this, 8);
        TextView core = UiKit.badge(this, NativeCore.isLoaded() ? "CORE OK" : "CORE ERR",
                NativeCore.isLoaded() ? UiKit.OK : UiKit.ERR);
        pillRow.addView(core, lp);
        TextView eng = UiKit.badge(this, SandboxPaths.hasPocketNtKernel(this) ? "ENGINE READY" : "NO ENGINE",
                SandboxPaths.hasPocketNtKernel(this) ? UiKit.ACCENT : UiKit.WARN);
        pillRow.addView(eng, lp);
        root.addView(pillRow);
        setContentView(root);

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            startActivity(new Intent(SplashActivity.this, HomeActivity.class));
            finish();
        }, 1200);
    }
}
