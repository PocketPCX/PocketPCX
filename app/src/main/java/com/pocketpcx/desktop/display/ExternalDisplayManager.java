package com.pocketpcx.desktop.display;

import android.app.Presentation;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.widget.LinearLayout;
import com.pocketpcx.desktop.core.UiKit;
import java.util.ArrayList;
import java.util.List;

/** Real Android DisplayManager external HDMI/USB-C display detector and Presentation host. */
public final class ExternalDisplayManager {
    private static Presentation activePresentation;

    private ExternalDisplayManager() {}

    public static List<Display> listDisplays(Context ctx) {
        List<Display> out = new ArrayList<>();
        DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) return out;
        for (Display d : dm.getDisplays()) out.add(d);
        return out;
    }

    public static List<Display> listExternalDisplays(Context ctx) {
        List<Display> out = new ArrayList<>();
        DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) return out;
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) out.add(d);
        return out;
    }

    public static String describeDisplay(Display d) {
        Display.Mode mode = d.getMode();
        return d.getName() + " • " + mode.getPhysicalWidth() + "x" + mode.getPhysicalHeight() + " @ " + Math.round(mode.getRefreshRate()) + "Hz";
    }

    public static boolean showStatusOnExternal(Context ctx, Display target, String sessionLabel) {
        dismiss();
        if (target == null) return false;
        try {
            activePresentation = new Presentation(ctx, target) {
                @Override
                protected void onCreate(Bundle savedInstanceState) {
                    super.onCreate(savedInstanceState);
                    LinearLayout root = new LinearLayout(getContext());
                    root.setOrientation(LinearLayout.VERTICAL);
                    root.setGravity(Gravity.CENTER);
                    root.setBackgroundColor(UiKit.BG);
                    root.addView(UiKit.text(getContext(), "PocketPCX — External Display", 24, UiKit.ACCENT, true));
                    root.addView(UiKit.text(getContext(), sessionLabel, 14, UiKit.TEXT, false));
                    root.addView(UiKit.text(getContext(), describeDisplay(target), 12, UiKit.MUTED, false));
                    setContentView(root);
                }
            };
            activePresentation.show();
            return true;
        } catch (Throwable t) {
            activePresentation = null;
            return false;
        }
    }

    public static void dismiss() {
        try {
            if (activePresentation != null) activePresentation.dismiss();
        } catch (Throwable ignored) {}
        activePresentation = null;
    }
}
