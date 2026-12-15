package local.ai.anywhere;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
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
        canvas.setBackground(DesignTokens.canvasBackground(palette));
        LinearLayout root = new LinearLayout(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = Math.min(MeasureSpec.getSize(widthSpec), activity.dp(640));
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightSpec);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        int padH = activity.dp(palette.compact ? DesignTokens.SPACE_MARGIN_COMPACT : DesignTokens.SPACE_MARGIN);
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
        float r = activity.dp(DesignTokens.RADIUS_PANEL - 2);
        float tail = activity.dp(6);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(own ? palette.userBubble : palette.assistantBubble);
        boolean tailEnd = own != rtl;
        shape.setCornerRadii(tailEnd
                ? new float[]{r, r, r, r, tail, tail, r, r}
                : new float[]{r, r, r, r, r, r, tail, tail});
        if (palette.isObsidianMist) shape.setStroke(activity.dp(DesignTokens.STROKE_RIM_DP), palette.rim);
        else if (!own) shape.setStroke(activity.dp(1), palette.softBorder);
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
        DesignTokens.attachPressScale(button);
        button.setOnClickListener(ignored -> action.run());
        styleHeaderIconButton(activity, button, palette, shape, active);
        return button;
    }

    static void styleHeaderIconButton(MainActivity activity, Button button, AppPalette palette,
                                      UiIcon.Shape shape, boolean active) {
        int fill = active ? palette.well : palette.panelSurface;
        int stroke = active ? palette.glowRim : palette.rim;
        int tint = active ? (palette.isObsidianMist ? palette.text : palette.accent) : palette.iconTint;
        button.setBackgroundTintList(null);
        button.setBackground(ripple(activity, palette, fill, stroke, DesignTokens.RADIUS_PILL));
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
        DesignTokens.attachPressScale(button);
        button.setOnClickListener(ignored -> action.run());
        stylePillButton(activity, button, palette, primary, tinted, true);
        return button;
    }

    static void stylePillButton(MainActivity activity, Button button, AppPalette palette,
                                boolean primary, boolean tinted, boolean enabled) {
        int fill = !enabled ? palette.panelSurface
                : primary ? palette.primaryCtaFill
                : tinted ? palette.well
                : palette.panelStrongSurface;
        int stroke = !enabled ? palette.divider
                : primary ? Color.TRANSPARENT
                : tinted ? palette.glowRim
                : palette.rim;
        int textColor = !enabled ? palette.tertiary
                : primary ? palette.primaryCtaInk
                : tinted ? (palette.isObsidianMist ? palette.text : palette.accent)
                : palette.text;
        button.setTypeface(Typeface.DEFAULT, primary || tinted ? Typeface.BOLD : Typeface.NORMAL);
        button.setTextColor(textColor);
        button.setBackgroundTintList(null);
        button.setBackground(ripple(activity, palette, fill, stroke, DesignTokens.RADIUS_PILL));
    }

    static SendFlightButton createSendButton(MainActivity activity, AppPalette palette, Runnable action) {
        SendFlightButton button = new SendFlightButton(activity);
        button.setAllCaps(false);
        button.setContentDescription("发送消息");
        button.setTooltipText("发送消息");
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(activity.dp(44));
        button.setMinimumHeight(activity.dp(44));
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(ignored -> action.run());
        styleSendButton(activity, button, palette, false, false);
        return button;
    }

    static void styleSendButton(MainActivity activity, SendFlightButton button, AppPalette palette,
                                boolean enabled, boolean retryMode) {
        button.setBackgroundTintList(null);
        button.appearance(palette, enabled, retryMode);
        if (retryMode) {
            button.setText("重试");
            button.setTextSize(13);
            button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            button.setCompoundDrawablesRelative(null, null, null, null);
            button.setPadding(activity.dp(14), 0, activity.dp(14), 0);
            int fill = enabled ? palette.connecting : palette.panelSurface;
            int stroke = enabled ? Color.TRANSPARENT : palette.rim;
            button.setTextColor(enabled ? (palette.isObsidianMist ? DesignTokens.DARK_CANVAS : Color.WHITE) : palette.tertiary);
            button.setBackground(ripple(activity, palette, fill, stroke, DesignTokens.RADIUS_PILL));
            button.setContentDescription("重试发送");
        } else {
            button.setText("");
            button.setPadding(activity.dp(11), 0, activity.dp(11), 0);
            int fill = enabled ? palette.primaryCtaFill : palette.panelSurface;
            int stroke = enabled ? Color.TRANSPARENT : palette.rim;
            button.setBackground(ripple(activity, palette, fill, stroke, DesignTokens.RADIUS_PILL));
            button.setCompoundDrawablesRelative(null, null, null, null);
            button.setContentDescription("发送消息");
        }
    }

    static void styleComposerCard(MainActivity activity, LinearLayout card, AppPalette palette, boolean focused) {
        card.setElevation(0f);
        card.setBackground(rounded(activity,
                focused ? palette.panelStrongSurface : palette.panelSurface,
                focused ? palette.glowRim : palette.rim,
                DesignTokens.RADIUS_PANEL));
    }

    static void styleCursor(MainActivity activity, EditText input, AppPalette palette) {
        if (Build.VERSION.SDK_INT >= 29) {
            GradientDrawable cursor = new GradientDrawable();
            cursor.setColor(palette.glow);
            cursor.setSize(activity.dp(2), activity.dp(22));
            input.setTextCursorDrawable(cursor);
        }
    }

    static void styleBanner(MainActivity activity, TextView view, AppPalette palette, boolean error) {
        view.setTextColor(error ? palette.error : palette.muted);
        view.setBackground(rounded(activity,
                error ? palette.errorSurface : palette.panelSurface,
                error ? palette.errorBorder : palette.divider,
                DesignTokens.RADIUS_ICON_TILE));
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
        chip.setBackground(rounded(activity, fill, stroke, DesignTokens.RADIUS_PILL));
        return chip;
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
        if ("collab_room_tool_denied".equals(code))
            return "工具调用未获批准，本轮没有生成回复";
        if ("collab_room_no_final_reply".equals(code))
            return "助手已结束本轮，但没有生成回复正文";
        if (code.startsWith("collab_managed_budget_reached")) return "本轮已到时，核对已有成果后可继续原帖";
        if (code.startsWith("collab_managed_invalid_handoff")) return "接管条件已改变，请核对授权、基线和原补丁";
        if ("agent_probe_unavailable".equals(code)) return "这个服务不支持只读检查，请核对最近的回复";
        if ("agent_probe_model_missing".equals(code)) return "服务的模型列表里找不到当前模型";
        if ("agent_probe_upgrade_required".equals(code)) return "请更新对应设备的 BotArk 原生服务";
        if ("collab_room_retry_confirm".equals(code)) return "请先核对原会话的送达结果";
        if ("collab_room_retry_changed".equals(code)) return "回复状态已变化，请查看原帖";
        if ("collab_room_retry_unavailable".equals(code)) return "该成员暂不可用，请检查通道或更换成员";
        if ("agent_channel_busy".equals(code) || "botark_native_busy".equals(code)) return "助手正忙，请稍后再试";
        if ("agent_cooling_down".equals(code)) return "连续失败已暂停派发，可在通道健康中重新检查";
        if ("dot_no_subscription".equals(code)) return "Dot 订阅失效，请恢复订阅";
        if ("botark_native_login_required".equals(code)) return "请在对应设备的 BotArk 中重新登录并检查通道";
        if ("agent_login_required".equals(code) || "agent_api_http_401".equals(code) || "agent_api_http_403".equals(code))
            return "通道授权失效，请检查登录或密钥";
        if ("botark_native_account_changed".equals(code) || "botark_native_unauthorized".equals(code)) return "请检查所选账号和通道绑定";
        if ("botark_native_limited".equals(code) || "agent_api_http_429".equals(code)) return "请求限流中，请稍后重试或切换成员";
        if ("botark_native_quota".equals(code) || "agent_api_http_402".equals(code) || "agent_api_quota".equals(code)) return "额度不足，请补充额度或切换成员";
        if ("botark_native_not_ready".equals(code) || "botark_native_unavailable".equals(code) || "botark_cloud_unreachable".equals(code) || "agent_api_unavailable".equals(code)
                || code.matches("agent_api_http_5[0-9]{2}")) return "服务暂不可用，请先核对原会话";
        if ("botark_cloud_invalid_response".equals(code) || "botark_native_turn_failed".equals(code) || "botark_native_unconfirmed".equals(code)
                || "botark_native_turn_aborted".equals(code) || "botark_dot_reply_timeout".equals(code) || "dot_unreachable".equals(code)
                || "agent_api_timeout".equals(code) || "direct_delivery_unknown".equals(code)) return "未确认最终回复，重试前请先核对原会话";
        if ("botark_reply_timeout".equals(code))
            return "助手回复超时，请先核对原会话再重试";
        if ("botark_reply_aborted".equals(code))
            return "助手回复中断，请先核对原会话再重试";
        if ("collab_room_invalid_targets".equals(code) || "collab_unknown_target".equals(code))
            return "所选渠道已变更，请重新选择";
        return code;
    }
}
