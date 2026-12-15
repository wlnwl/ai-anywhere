package local.ai.anywhere;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewPropertyAnimator;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shared native popup surfaces; owns presentation only, never requests or credentials. */
final class DialogUi {
    private static final PathInterpolator MODAL_ENTER = new PathInterpolator(.23f, 1f, .32f, 1f);
    private static final PathInterpolator SHEET_ENTER = new PathInterpolator(.32f, .72f, 0f, 1f);
    private final Activity activity;
    private AppPalette palette;

    DialogUi(Activity activity, AppPalette palette) {
        this.activity = activity;
        this.palette = palette;
    }

    void setPalette(AppPalette palette) {
        this.palette = palette;
    }

    int accentColor() {
        return palette.accent;
    }

    Sheet create(String eyebrow, String title, String description) {
        return new Sheet(eyebrow, title, description);
    }

    int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    TextView label(String value) {
        TextView label = text(value, 11, palette.tertiary);
        label.setLetterSpacing(DesignTokens.TRACKING_MICRO_CJK);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(8);
        label.setLayoutParams(layout);
        return label;
    }

    EditText field(String hint, String value, boolean multi) {
        EditText input = new EditText(activity);
        input.setTextColor(palette.text);
        input.setHintTextColor(palette.tertiary);
        input.setTextSize(15);
        input.setHighlightColor(palette.highlight);
        input.setPadding(dp(14), dp(13), dp(14), dp(13));
        input.setMinHeight(dp(52));
        input.setSingleLine(!multi);
        input.setGravity(multi ? Gravity.TOP | Gravity.START : Gravity.CENTER_VERTICAL | Gravity.START);
        input.setInputType(InputType.TYPE_CLASS_TEXT | (multi
                ? InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                : InputType.TYPE_TEXT_VARIATION_URI));
        if (multi) {
            input.setMinLines(2);
            input.setMaxLines(4);
        }
        input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused},
                rounded(palette.panelStrongSurface, palette.glowRim, DesignTokens.RADIUS_ICON_TILE));
        background.addState(new int[]{},
                rounded(palette.panelSurface, palette.rim, DesignTokens.RADIUS_ICON_TILE));
        input.setBackground(background);
        if (Build.VERSION.SDK_INT >= 29) {
            GradientDrawable cursor = rounded(palette.glow, Color.TRANSPARENT, 1);
            cursor.setSize(dp(2), dp(24));
            input.setTextCursorDrawable(cursor);
        }
        input.setHint(hint == null ? "" : hint);
        input.setText(value == null ? "" : value);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(16);
        input.setLayoutParams(layout);
        return input;
    }

    View actionCard(String title, String subtitle, boolean selected, Runnable action) {
        boolean hasDetail = subtitle != null && !subtitle.isEmpty();
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setMinimumHeight(dp(hasDetail ? 66 : DesignTokens.SIZE_ROW_HEIGHT));
        card.setSelected(selected);
        card.setBackground(ripple(rounded(selected ? palette.well : palette.panelSurface,
                selected ? palette.glowRim : palette.divider, DesignTokens.RADIUS_ICON_TILE),
                DesignTokens.RADIUS_ICON_TILE));
        DesignTokens.attachPressScale(card);
        LinearLayout.LayoutParams cardLayout = new LinearLayout.LayoutParams(-1, -2);
        cardLayout.bottomMargin = dp(8);
        card.setLayoutParams(cardLayout);

        LinearLayout copy = new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        TextView heading = text(title, 15, palette.text);
        heading.setLetterSpacing(DesignTokens.TRACKING_ROW_TITLE);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        copy.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        if (hasDetail) {
            TextView detail = text(subtitle, 13, selected ? palette.selectedMuted : palette.muted);
            detail.setLineSpacing(dp(3), 1f);
            detail.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams detailLayout = new LinearLayout.LayoutParams(-1, -2);
            detailLayout.topMargin = dp(4);
            copy.addView(detail, detailLayout);
        }
        card.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView check = text(selected ? "✓" : "", 14, palette.primaryCtaInk);
        check.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        check.setGravity(Gravity.CENTER);
        GradientDrawable circle = rounded(selected ? palette.primaryCtaFill : Color.TRANSPARENT,
                selected ? palette.primaryCtaFill : palette.indicatorOutline, DesignTokens.RADIUS_PILL);
        check.setBackground(circle);
        check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams checkLayout = new LinearLayout.LayoutParams(dp(23), dp(23));
        checkLayout.setMarginStart(dp(12));
        card.addView(check, checkLayout);

        card.setContentDescription(title + (hasDetail ? "，" + subtitle : ""));
        card.setFocusable(true);
        card.setOnClickListener(view -> {
            if (action != null) action.run();
        });
        card.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.RadioButton");
                info.setCheckable(true);
                info.setChecked(selected);
            }
        });
        return card;
    }

    View actionLink(String title, String subtitle, Runnable action) {
        LinearLayout card = (LinearLayout) actionCard(title, subtitle, false, action);
        TextView trailing = (TextView) card.getChildAt(1);
        trailing.setText("›");
        trailing.setTextSize(21);
        trailing.setTextColor(palette.muted);
        trailing.setBackground(null);
        card.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
                info.setCheckable(false);
            }
        });
        return card;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(activity);
        view.setText(value == null ? "" : value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        return view;
    }

    private GradientDrawable rounded(int fill, int stroke, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT) background.setStroke(dp(1), stroke);
        return background;
    }

    private Drawable ripple(Drawable content, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(palette.ripple), content,
                rounded(Color.WHITE, Color.TRANSPARENT, radius));
    }

    private Button footerButton(boolean primary) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(primary ? palette.primaryCtaInk : palette.text);
        button.setMinHeight(dp(50));
        button.setMinimumHeight(dp(50));
        button.setMinimumWidth(0);
        button.setPadding(dp(16), dp(10), dp(16), dp(10));
        DesignTokens.attachPressScale(button);
        button.setBackground(ripple(rounded(primary ? palette.primaryCtaFill : palette.panelStrongSurface,
                primary ? Color.TRANSPARENT : palette.rim, DesignTokens.RADIUS_PILL), DesignTokens.RADIUS_PILL));
        return button;
    }

    final class Sheet {
        private static final int MIN_EDITOR_WITH_HEADER_DP = 202;
        final Dialog dialog;
        final LinearLayout content;
        private final LinearLayout panel;
        private final ScrollView scroller;
        private final View grabber;
        private final TextView error;
        private final LinearLayout footer;
        private final Button primary;
        private final Button secondary;
        private final ViewTreeObserver.OnGlobalLayoutListener keyboardWatcher = this::syncKeyboardHeight;
        private int lastVisibleHeight;
        private boolean primaryEnabled = true;
        private boolean busy;
        private String primaryTitle = "";

        Sheet(String eyebrow, String title, String description) {
            dialog = new Dialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);

            LinearLayout header = new LinearLayout(activity);
            grabber = new View(activity);
            // A floating window can still report its old keyboard bounds after the IME leaves.
            View owner = activity.getWindow().getDecorView();
            panel = new LinearLayout(activity) {
                @Override protected void onAttachedToWindow() {
                    super.onAttachedToWindow();
                    lastVisibleHeight = visibleDialogHeight();
                    owner.getViewTreeObserver().addOnGlobalLayoutListener(keyboardWatcher);
                }

                @Override protected void onDetachedFromWindow() {
                    owner.getViewTreeObserver().removeOnGlobalLayoutListener(keyboardWatcher);
                    super.onDetachedFromWindow();
                }

                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
                    // The owner already refreshes this on attach and each keyboard/window layout.
                    int visibleHeight = lastVisibleHeight > 0 ? lastVisibleHeight : visibleDialogHeight();
                    int cap = Math.min(screenHeight - dp(48), Math.max(dp(120), visibleHeight - dp(20)));
                    int supplied = View.MeasureSpec.getSize(heightSpec);
                    if (View.MeasureSpec.getMode(heightSpec) != View.MeasureSpec.UNSPECIFIED && supplied > 0) {
                        cap = Math.min(cap, supplied);
                    }
                    boolean compact = activity.getResources().getDisplayMetrics().widthPixels < dp(600);
                    boolean typing = dialog.getCurrentFocus() instanceof EditText && visibleHeight < screenHeight - dp(48);
                    boolean shortWindow = typing && cap < dp(280);
                    grabber.setVisibility(compact && !shortWindow ? VISIBLE : GONE);
                    boolean tiny = shortWindow && cap < dp(MIN_EDITOR_WITH_HEADER_DP);
                    boolean validation = error.length() > 0;
                    header.setVisibility(tiny || (shortWindow && validation) ? GONE : VISIBLE);
                    error.setVisibility(validation && !tiny ? VISIBLE : GONE);
                    setPadding(dp(20), dp(shortWindow ? 5 : compact ? 10 : 18), dp(20), dp(shortWindow ? 5 : 20));
                    super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST));
                }
            };
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setFocusableInTouchMode(true);
            FrostedSurface.attach(dialog.getWindow(), panel, DesignTokens.sheetSurface(palette,
                    dp(DesignTokens.RADIUS_PANEL_HERO), dp(DesignTokens.STROKE_RIM_DP)));

            grabber.setBackground(rounded(palette.indicatorOutline, Color.TRANSPARENT, DesignTokens.RADIUS_PILL));
            grabber.setAlpha(.55f);
            grabber.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams grabberLayout = new LinearLayout.LayoutParams(dp(36), dp(5));
            grabberLayout.gravity = Gravity.CENTER_HORIZONTAL;
            grabberLayout.bottomMargin = dp(10);
            panel.addView(grabber, grabberLayout);

            header.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout titles = new LinearLayout(activity);
            titles.setOrientation(LinearLayout.VERTICAL);
            if (eyebrow != null && !eyebrow.isEmpty()) {
                TextView small = text(eyebrow, 11, palette.tertiary);
                small.setLetterSpacing(DesignTokens.TRACKING_MICRO_CJK);
                small.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                LinearLayout.LayoutParams smallLayout = new LinearLayout.LayoutParams(-1, -2);
                smallLayout.bottomMargin = dp(4);
                titles.addView(small, smallLayout);
            }
            TextView heading = text(title, 21, palette.text);
            heading.setLetterSpacing(DesignTokens.TRACKING_HEADLINE);
            heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            heading.setLineSpacing(dp(2), 1f);
            if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
            titles.addView(heading, new LinearLayout.LayoutParams(-1, -2));
            header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
            Button close = footerButton(false);
            close.setText("×");
            close.setTextSize(22);
            close.setTextColor(palette.iconTint);
            close.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
            close.setMinHeight(0);
            close.setMinimumHeight(0);
            close.setPadding(0, 0, 0, dp(1));
            close.setBackground(ripple(rounded(palette.panelSurface, palette.rim, DesignTokens.RADIUS_PILL),
                    DesignTokens.RADIUS_PILL));
            DesignTokens.attachPressScale(close);
            close.setContentDescription("关闭弹窗");
            close.setOnClickListener(view -> dismiss());
            LinearLayout.LayoutParams closeLayout = new LinearLayout.LayoutParams(dp(44), dp(44));
            closeLayout.setMarginStart(dp(12));
            header.addView(close, closeLayout);
            panel.addView(header, new LinearLayout.LayoutParams(-1, -2));

            LinearLayout body = new LinearLayout(activity);
            body.setOrientation(LinearLayout.VERTICAL);
            if (description != null && !description.isEmpty()) {
                TextView descriptionView = text(description, 13, palette.muted);
                descriptionView.setLineSpacing(dp(4), 1f);
                LinearLayout.LayoutParams descriptionLayout = new LinearLayout.LayoutParams(-1, -2);
                descriptionLayout.topMargin = dp(8);
                body.addView(descriptionView, descriptionLayout);
            }

            scroller = new ScrollView(activity);
            scroller.setFillViewport(false);
            scroller.setClipToPadding(false);
            scroller.setVerticalScrollBarEnabled(false);
            scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams fields = new LinearLayout.LayoutParams(-1, -2);
            fields.topMargin = dp(16);
            body.addView(content, fields);
            scroller.addView(body, new ScrollView.LayoutParams(-1, -2));
            panel.addView(scroller, new LinearLayout.LayoutParams(-1, -2, 1f));
            scroller.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (b - t != ob - ot) scroller.post(this::revealFocusedField);
            });

            error = text("", 12, palette.error);
            error.setLineSpacing(dp(3), 1f);
            error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            error.setPadding(dp(12), dp(10), dp(12), dp(10));
            error.setBackground(rounded(palette.errorSurface, palette.errorBorder, 12));
            error.setVisibility(View.GONE);
            LinearLayout.LayoutParams errorLayout = new LinearLayout.LayoutParams(-1, -2);
            errorLayout.topMargin = dp(10);
            panel.addView(error, errorLayout);

            footer = new LinearLayout(activity);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            primary = footerButton(true);
            secondary = footerButton(false);
            secondary.setVisibility(View.GONE);
            primary.setVisibility(View.GONE);
            footer.addView(secondary, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams primaryLayout = new LinearLayout.LayoutParams(0, -2, 1.25f);
            primaryLayout.setMarginStart(dp(10));
            footer.addView(primary, primaryLayout);
            footer.setVisibility(View.GONE);
            LinearLayout.LayoutParams footerLayout = new LinearLayout.LayoutParams(-1, -2);
            footerLayout.topMargin = dp(14);
            panel.addView(footer, footerLayout);
            dialog.setContentView(panel);

            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawableResource(android.R.color.transparent);
                window.setWindowAnimations(0);
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                WindowManager.LayoutParams attributes = window.getAttributes();
                attributes.dimAmount = .58f;
                window.setAttributes(attributes);
            }
        }

        void show() {
            if (activity.isFinishing() || activity.isDestroyed() || dialog.isShowing()) return;
            int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
            boolean compact = screenWidth < dp(600);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setLayout(Math.min(screenWidth - dp(24), dp(520)), ViewGroup.LayoutParams.WRAP_CONTENT);
                window.setGravity(compact ? Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL : Gravity.CENTER);
                WindowManager.LayoutParams attributes = window.getAttributes();
                attributes.y = compact ? dp(12) : 0;
                window.setAttributes(attributes);
            }
            // Keep the dialog anchored while it measures and responds to the keyboard.
            boolean animate = ValueAnimator.areAnimatorsEnabled();
            panel.animate().cancel();
            panel.setTranslationY(animate && compact ? dp(24) : 0f);
            float initialScale = animate && !compact ? .97f : 1f;
            panel.setScaleX(initialScale);
            panel.setScaleY(initialScale);
            dialog.show();
            if (!animate) return;
            ViewPropertyAnimator entrance = panel.animate()
                    .setDuration(compact ? 240 : 210)
                    .setInterpolator(compact ? SHEET_ENTER : MODAL_ENTER);
            if (compact) entrance.translationY(0f);
            else entrance.scaleX(1f).scaleY(1f);
            entrance.start();
        }

        private int visibleDialogHeight() {
            View source = activity.getWindow().getDecorView();
            Rect visible = new Rect();
            source.getWindowVisibleDisplayFrame(visible);
            int height = visible.height() > 0 ? visible.height() : activity.getResources().getDisplayMetrics().heightPixels;
            if (Build.VERSION.SDK_INT >= 30 && source.isAttachedToWindow()) {
                WindowInsets wi = source.getRootWindowInsets();
                if (wi != null) {
                    Insets bars = wi.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                    // The dialog wraps its content; its own height cannot bound the next measurement.
                    int windowHeight = activity.getWindowManager().getCurrentWindowMetrics().getBounds().height();
                    int insetHeight = windowHeight - bars.top - bars.bottom;
                    if (insetHeight > 0) height = Math.min(height, insetHeight);
                }
            }
            return height;
        }

        private void revealFocusedField() {
            View focused = dialog.getCurrentFocus();
            if (focused == null) return;
            ViewParent parent = focused.getParent();
            boolean inScroller = false;
            while (parent != null) {
                if (parent == scroller) { inScroller = true; break; }
                parent = parent.getParent();
            }
            if (!inScroller) return;
            Rect field = new Rect();
            focused.getDrawingRect(field);
            Rect position = new Rect(field);
            scroller.offsetDescendantRectToMyCoords(focused, position);
            // Restore the label above the field when the whole first section fits again.
            if (position.bottom <= scroller.getHeight()) scroller.scrollTo(0, 0);
            else focused.requestRectangleOnScreen(field, false);
        }

        private void syncKeyboardHeight() {
            int next = visibleDialogHeight();
            if (next != lastVisibleHeight) {
                lastVisibleHeight = next;
                panel.requestLayout();
            }
        }

        void dismiss() {
            panel.animate().cancel();
            dialog.dismiss();
        }

        void setPrimary(String title, Runnable action) {
            primaryTitle = title;
            if (!busy) primary.setText(title);
            primary.setVisibility(View.VISIBLE);
            primary.setOnClickListener(view -> {
                if (primaryEnabled && !busy && action != null) action.run();
            });
            footer.setVisibility(View.VISIBLE);
            updateFooter();
            setPrimaryEnabled(primaryEnabled);
        }

        void setSecondary(String title, Runnable action) {
            secondary.setText(title);
            secondary.setVisibility(View.VISIBLE);
            secondary.setOnClickListener(view -> {
                if (action != null) action.run();
                else dismiss();
            });
            footer.setVisibility(View.VISIBLE);
            updateFooter();
        }

        void setError(String message) {
            if (error.length() == 0 && (message == null || message.isEmpty())) return;
            error.setText(message == null ? "" : message);
            // A landscape IME can leave room for just the editor and the buttons.
            if (error.length() > 0 && panel.getHeight() < dp(MIN_EDITOR_WITH_HEADER_DP)
                    && dialog.getCurrentFocus() instanceof EditText) {
                activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(panel.getWindowToken(), 0);
            }
            panel.requestLayout();
        }

        void setPrimaryEnabled(boolean enabled) {
            primaryEnabled = enabled;
            primary.setEnabled(enabled && !busy);
            primary.setAlpha(enabled && !busy ? 1f : .55f);
        }

        void setBusy(boolean value, String label) {
            busy = value;
            primary.setText(value && label != null && !label.isEmpty() ? label : primaryTitle);
            setPrimaryEnabled(primaryEnabled);
        }

        private void updateFooter() {
            LinearLayout.LayoutParams primaryLayout = (LinearLayout.LayoutParams) primary.getLayoutParams();
            primaryLayout.setMarginStart(secondary.getVisibility() == View.VISIBLE ? dp(10) : 0);
            primary.setLayoutParams(primaryLayout);
        }
    }
}
