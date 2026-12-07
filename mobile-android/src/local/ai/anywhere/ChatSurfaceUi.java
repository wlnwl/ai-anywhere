package local.ai.anywhere;

import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Shared native chat chrome, bubbles, pills, and safe-area helpers for room and direct chats. */
final class ChatSurfaceUi {
    private ChatSurfaceUi() {}

    static final class Screen {
        final Dialog dialog;
        final FrameLayout canvas;
        final LinearLayout root;

        Screen(Dialog dialog, FrameLayout canvas, LinearLayout root) {
            this.dialog = dialog;
            this.canvas = canvas;
            this.root = root;
        }
    }

    static Screen createFullscreen(MainActivity activity, AppPalette palette) {
        Dialog dialog = new Dialog(activity, palette.day
                ? android.R.style.Theme_Material_Light_NoActionBar
                : android.R.style.Theme_Material_NoActionBar);
        FrameLayout canvas = new FrameLayout(activity);
        canvas.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{palette.canvasStart, palette.canvasEnd}));
        LinearLayout root = new LinearLayout(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = Math.min(MeasureSpec.getSize(widthSpec), activity.dp(640));
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightSpec);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        int padH = activity.dp(palette.compact ? 10 : 14);
        root.setPadding(padH, activity.dp(palette.compact ? 4 : 6), padH, activity.dp(palette.compact ? 6 : 10));
        root.setClipChildren(true);
        root.setFocusableInTouchMode(true);
        canvas.addView(root, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL));
        if (Build.VERSION.SDK_INT >= 30) {
            canvas.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets pad = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                view.setPadding(pad.left, pad.top, pad.right, pad.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        dialog.setContentView(canvas);
        Window window = dialog.getWindow();
        if (window != null) {
            if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            palette.applySystemBars(window);
            window.setLayout(-1, -1);
        }
        return new Screen(dialog, canvas, root);
    }

    static GradientDrawable rounded(MainActivity activity, int fill, int stroke, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(activity.dp(radiusDp));
        if (stroke != Color.TRANSPARENT) shape.setStroke(activity.dp(1), stroke);
        return shape;
    }

    static Drawable ripple(MainActivity activity, AppPalette palette, int fill, int stroke, int radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(palette.ripple),
                rounded(activity, fill, stroke, radiusDp),
                rounded(activity, Color.WHITE, Color.TRANSPARENT, radiusDp));
    }

    static GradientDrawable bubble(MainActivity activity, AppPalette palette, boolean own) {
        boolean rtl = activity.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        float r = activity.dp(19);
        float tail = activity.dp(6);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(own ? palette.userBubble : palette.assistantBubble);
        boolean tailEnd = own != rtl;
        shape.setCornerRadii(tailEnd
                ? new float[]{r, r, r, r, tail, tail, r, r}
                : new float[]{r, r, r, r, r, r, tail, tail});
        if (!own) shape.setStroke(activity.dp(1), palette.softBorder);
        return shape;
    }

    static UiIcon icon(MainActivity activity, UiIcon.Shape shape, int color, int sizeDp) {
        UiIcon drawable = new UiIcon(shape, color);
        drawable.setBounds(0, 0, activity.dp(sizeDp), activity.dp(sizeDp));
        return drawable;
    }

    static Button headerIconButton(MainActivity activity, AppPalette palette, UiIcon.Shape shape,
                                   String label, boolean active, Runnable action) {
        Button button = new Button(activity);
        button.setText("");
        button.setAllCaps(false);
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(activity.dp(44));
        button.setMinimumHeight(activity.dp(44));
        button.setPadding(activity.dp(11), 0, activity.dp(11), 0);
        button.setStateListAnimator(null);
        button.setOnClickListener(ignored -> action.run());
        styleHeaderIconButton(activity, button, palette, shape, active);
        return button;
    }

    static void styleHeaderIconButton(MainActivity activity, Button button, AppPalette palette,
                                      UiIcon.Shape shape, boolean active) {
        int fill = active ? palette.selectedSurface : palette.headerButtonSurface;
        int stroke = active ? palette.accent : palette.headerButtonBorder;
        int tint = active ? palette.accent : palette.text;
        button.setBackgroundTintList(null);
        button.setBackground(ripple(activity, palette, fill, stroke, 22));
        button.setCompoundDrawablesRelative(icon(activity, shape, tint, 20), null, null, null);
    }

    static Button pillButton(MainActivity activity, AppPalette palette, String text,
                             boolean primary, boolean tinted, Runnable action) {
        Button button = new Button(activity);
        button.setText(text);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setSingleLine();
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(activity.dp(38));
        button.setMinimumHeight(activity.dp(38));
        button.setPadding(activity.dp(13), activity.dp(6), activity.dp(13), activity.dp(6));
        button.setStateListAnimator(null);
        button.setOnClickListener(ignored -> action.run());
        stylePillButton(activity, button, palette, primary, tinted, true);
        return button;
    }

    static void stylePillButton(MainActivity activity, Button button, AppPalette palette,
                                boolean primary, boolean tinted, boolean enabled) {
        int fill = !enabled ? palette.statusSurface
                : primary ? palette.accent
                : tinted ? palette.selectedSurface
                : palette.buttonSurface;
        int stroke = !enabled ? palette.softBorder
                : primary ? palette.accent
                : tinted ? palette.accent
                : palette.softBorder;
        int textColor = !enabled ? palette.hint
                : primary ? palette.onAccent
                : tinted ? palette.accent
                : palette.text;
        button.setTypeface(Typeface.DEFAULT, primary || tinted ? Typeface.BOLD : Typeface.NORMAL);
        button.setTextColor(textColor);
        button.setBackgroundTintList(null);
        button.setBackground(ripple(activity, palette, fill, stroke, 19));
    }

    static Button createSendButton(MainActivity activity, AppPalette palette, Runnable action) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setContentDescription("发送消息");
        button.setTooltipText("发送消息");
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(activity.dp(44));
        button.setMinimumHeight(activity.dp(44));
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(ignored -> action.run());
        if (ValueAnimator.areAnimatorsEnabled()) {
            StateListAnimator feedback = new StateListAnimator();
            feedback.addState(new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled}, scaleAnimator(button, .95f));
            feedback.addState(new int[]{}, scaleAnimator(button, 1f));
            button.setStateListAnimator(feedback);
        } else {
            button.setStateListAnimator(null);
        }
        styleSendButton(activity, button, palette, false, false);
        return button;
    }

    private static ObjectAnimator scaleAnimator(View view, float scale) {
        ObjectAnimator motion = ObjectAnimator.ofPropertyValuesHolder(view,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, scale));
        motion.setDuration(110);
        motion.setInterpolator(new PathInterpolator(.23f, 1f, .32f, 1f));
        return motion;
    }

    static void styleSendButton(MainActivity activity, Button button, AppPalette palette,
                                boolean enabled, boolean retryMode) {
        button.setBackgroundTintList(null);
        if (retryMode) {
            button.setText("重试");
            button.setTextSize(13);
            button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            button.setCompoundDrawablesRelative(null, null, null, null);
            button.setPadding(activity.dp(14), 0, activity.dp(14), 0);
            int fill = enabled ? palette.connecting : palette.buttonSurface;
            button.setTextColor(enabled ? Color.WHITE : palette.hint);
            button.setBackground(ripple(activity, palette, fill, Color.TRANSPARENT, 22));
            button.setContentDescription("重试发送");
        } else {
            button.setText("");
            button.setPadding(activity.dp(11), 0, activity.dp(11), 0);
            int fill = enabled ? palette.accent : palette.buttonSurface;
            button.setBackground(ripple(activity, palette, fill, Color.TRANSPARENT, 22));
            button.setCompoundDrawablesRelative(
                    icon(activity, UiIcon.Shape.SEND, enabled ? palette.onAccent : palette.hint, 22),
                    null, null, null);
            button.setContentDescription("发送消息");
        }
    }

    static void styleComposerCard(MainActivity activity, LinearLayout card, AppPalette palette, boolean focused) {
        card.setBackground(rounded(activity, palette.cardSurface, focused ? palette.accent : palette.border, 24));
    }

    static void styleCursor(MainActivity activity, EditText input, AppPalette palette) {
        if (Build.VERSION.SDK_INT >= 29) {
            GradientDrawable cursor = new GradientDrawable();
            cursor.setColor(palette.accent);
            cursor.setSize(activity.dp(2), activity.dp(22));
            input.setTextCursorDrawable(cursor);
        }
    }

    static void styleBanner(MainActivity activity, TextView view, AppPalette palette, boolean error) {
        view.setTextColor(error ? palette.error : palette.muted);
        view.setBackground(rounded(activity,
                error ? palette.errorSurface : palette.statusSurface,
                error ? palette.errorBorder : Color.TRANSPARENT,
                12));
    }

    static TextView avatarBadge(MainActivity activity, String name, int fill, int textColor, int sizeDp) {
        String initial = "?";
        if (name != null) {
            String trimmed = name.trim();
            if (!trimmed.isEmpty()) initial = trimmed.substring(0, 1).toUpperCase(Locale.ROOT);
        }
        TextView badge = new TextView(activity);
        badge.setText(initial);
        badge.setTextSize(sizeDp >= 40 ? 18 : 12);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(textColor);
        badge.setGravity(Gravity.CENTER);
        badge.setIncludeFontPadding(false);
        badge.setBackground(rounded(activity, fill, Color.TRANSPARENT, sizeDp));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return badge;
    }

    static TextView statusPill(MainActivity activity, String label, int fill, int textColor, int stroke) {
        TextView chip = new TextView(activity);
        chip.setText(label);
        chip.setTextSize(11);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setTextColor(textColor);
        chip.setIncludeFontPadding(false);
        chip.setPadding(activity.dp(8), activity.dp(3), activity.dp(8), activity.dp(3));
        chip.setBackground(rounded(activity, fill, stroke, 10));
        return chip;
    }

    static void applyLinks(MainActivity activity, TextView view, String source, int linkColor) {
        String safe = source == null ? "" : source;
        MessageLinks.Rendered rendered = MessageLinks.render(safe);
        view.setLinkTextColor(linkColor);
        if (rendered.links.isEmpty()) {
            view.setText(rendered.text);
            return;
        }
        SpannableString linked = new SpannableString(rendered.text);
        for (MessageLinks.Link link : rendered.links) {
            linked.setSpan(new URLSpan(link.url) {
                @Override public void onClick(View widget) { activity.openMessageLink(getURL()); }
            }, link.start, link.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        view.setText(linked, TextView.BufferType.SPANNABLE);
        view.setMovementMethod(LinkMovementMethod.getInstance());
    }

    static String formatTime(long epochMs) {
        if (epochMs <= 0L) return "";
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(epochMs);
        boolean sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
        String pattern = sameDay ? "HH:mm" : "M/d HH:mm";
        return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date(epochMs));
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00ffffff) | ((alpha & 0xff) << 24);
    }

    static String friendlyError(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "请求失败，请稍后重试";
        String code = raw.trim();
        if ("direct_delivery_unknown".equals(code) || "room_delivery_unknown".equals(code))
            return "发送回执待确认，正在自动核对历史记录";
        if ("direct_channel_unavailable".equals(code))
            return "该助手当前不可用，请刷新助手列表";
        if ("relay_disconnected".equals(code))
            return "中继连接已断开，重连后可继续";
        if ("collab_room_busy".equals(code))
            return "聊天室有多条回复处理中，请稍候再发";
        if ("collab_web_search_unavailable".equals(code))
            return "所选渠道不支持联网搜索，请取消勾选或更换渠道";
        if ("botark_reply_timeout".equals(code))
            return "助手回复超时，可稍后重试";
        if ("botark_reply_aborted".equals(code))
            return "助手回复被中断，请重新发送";
        if ("collab_room_invalid_targets".equals(code) || "collab_unknown_target".equals(code))
            return "所选渠道已变更，请重新选择";
        return code;
    }
}
