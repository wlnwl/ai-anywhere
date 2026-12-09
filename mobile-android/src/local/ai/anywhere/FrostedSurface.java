package local.ai.anywhere;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import java.util.function.Consumer;

/** Draws the panel tint separately from the system blur, keeping text and controls sharp. */
final class FrostedSurface {
    private FrostedSurface() {}

    static void applyActivityTheme(Activity activity, AppPalette palette) {
        String style = palette.day ? "AnywhereDay" : "AnywhereNight";
        // The lightweight APK build packages resources without generating an R.java.
        activity.setTheme(activity.getResources().getIdentifier(style, "style", activity.getPackageName()));
    }

    static void attach(Window window, View panel, GradientDrawable surface) {
        panel.setBackground(surface);
        if (window == null || Build.VERSION.SDK_INT < 31) return;

        WindowManager manager = window.getWindowManager();
        WindowManager.LayoutParams params = window.getAttributes();
        params.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
        params.setBlurBehindRadius(Math.round(24 * panel.getResources().getDisplayMetrics().density));
        window.setAttributes(params);

        // Start opaque. The system also notifies us when power saving disables blur mid-dialog.
        // Match the web panel's 97% tint while the compositor supplies the blur.
        Consumer<Boolean> updateTint = enabled -> surface.setAlpha(enabled ? 247 : 255);
        View.OnAttachStateChangeListener listener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                manager.addCrossWindowBlurEnabledListener(updateTint);
            }
            @Override public void onViewDetachedFromWindow(View view) {
                manager.removeCrossWindowBlurEnabledListener(updateTint);
                surface.setAlpha(255);
            }
        };
        panel.addOnAttachStateChangeListener(listener);
        if (panel.isAttachedToWindow()) listener.onViewAttachedToWindow(panel);
    }
}
