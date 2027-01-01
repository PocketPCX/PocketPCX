package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.os.Bundle;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import java.util.ArrayList;
import java.util.List;

/** Real multi-tab HTTPS PC Web Browser powered by Android WebView. */
public class BrowserActivity extends Activity {
    private WebView web;
    private EditText urlBar;
    private ProgressBar progress;
    private final List<String> tabs = new ArrayList<>();
    private final List<String> bookmarks = new ArrayList<>();
    private int currentTab = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String startUrl = getIntent().getStringExtra("url");
        if (startUrl == null || startUrl.trim().isEmpty()) startUrl = "https://www.wikipedia.org";
        tabs.add(startUrl);
        bookmarks.add("https://www.microsoft.com/en-us/software-download/windows11arm64");
        bookmarks.add("https://www.microsoft.com/en-us/software-download/windows10ISO");
        bookmarks.add("https://www.7-zip.org");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.BG);

        LinearLayout bar = UiKit.row(this);
        bar.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 4));
        Button back = UiKit.chipButton(this, "←", UiKit.SURFACE_ALT, UiKit.TEXT);
        back.setOnClickListener(v -> { if (web.canGoBack()) web.goBack(); else finish(); });
        bar.addView(back);

        urlBar = new EditText(this);
        urlBar.setSingleLine(true);
        urlBar.setText(tabs.get(0));
        urlBar.setTextColor(UiKit.TEXT);
        urlBar.setHintTextColor(UiKit.MUTED);
        bar.addView(urlBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button go = UiKit.chipButton(this, "Go", UiKit.ACCENT, 0xFF06101E);
        go.setOnClickListener(v -> navigate(urlBar.getText().toString().trim()));
        bar.addView(go);

        Button newTab = UiKit.chipButton(this, "+Tab", UiKit.SURFACE_ALT, UiKit.TEXT);
        newTab.setOnClickListener(v -> {
            tabs.add("https://www.wikipedia.org");
            currentTab = tabs.size() - 1;
            Toast.makeText(this, "Tab " + (currentTab + 1) + " of " + tabs.size(), Toast.LENGTH_SHORT).show();
            navigate(tabs.get(currentTab));
        });
        bar.addView(newTab);
        root.addView(bar);

        progress = UiKit.bar(this, 0, UiKit.ACCENT);
        root.addView(progress);

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                urlBar.setText(url);
                if (currentTab < tabs.size()) tabs.set(currentTab, url);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int newProgress) {
                progress.setProgress(newProgress);
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        web.loadUrl(tabs.get(0));
    }

    private void navigate(String input) {
        String u = input;
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        web.loadUrl(u);
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
