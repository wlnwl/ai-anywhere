package local.ai.anywhere;

import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.URLSpan;
import android.view.View;
import android.widget.TextView;

/** Binds the same reply typography to device, private assistant and project chat bubbles. */
final class ReplyText {
    private static final int SPAN = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;

    private final MessageLinks.Rendered rendered;

    ReplyText(String source) {
        rendered = MessageLinks.renderReply(source);
    }

    void apply(MainActivity activity, TextView view, ReplyColors colors) {
        view.setTextColor(colors.body);
        view.setLinkTextColor(colors.primary);
        if (rendered.styles.isEmpty() && rendered.links.isEmpty()) {
            view.setText(rendered.text);
            return;
        }

        SpannableString rich = new SpannableString(rendered.text);
        for (MessageLinks.StyledRange range : rendered.styles) {
            int start = range.start, end = range.end;
            switch (range.format) {
                case HEADING:
                    rich.setSpan(new RelativeSizeSpan(1.13f), start, end, SPAN);
                    rich.setSpan(new StyleSpan(Typeface.BOLD), start, end, SPAN);
                    rich.setSpan(new ForegroundColorSpan(colors.primary), start, end, SPAN);
                    break;
                case STRONG:
                case EMPHASIS:
                case STRONG_EMPHASIS:
                    int style = range.format == MessageLinks.Format.STRONG ? Typeface.BOLD
                            : range.format == MessageLinks.Format.EMPHASIS ? Typeface.ITALIC : Typeface.BOLD_ITALIC;
                    rich.setSpan(new StyleSpan(style), start, end, SPAN);
                    rich.setSpan(new ForegroundColorSpan(colors.secondary), start, end, SPAN);
                    break;
                case CODE:
                    rich.setSpan(new TypefaceSpan("monospace"), start, end, SPAN);
                    rich.setSpan(new BackgroundColorSpan(colors.detail), start, end, SPAN);
                    rich.setSpan(new ForegroundColorSpan(colors.code), start, end, SPAN);
                    break;
            }
        }
        setLinkedText(activity, view, rendered, rich);
    }

    static void applyLinks(MainActivity activity, TextView view, String source, int linkColor) {
        MessageLinks.Rendered rendered = MessageLinks.render(source == null ? "" : source);
        view.setLinkTextColor(linkColor);
        if (rendered.links.isEmpty()) view.setText(rendered.text);
        else setLinkedText(activity, view, rendered, new SpannableString(rendered.text));
    }

    private static void setLinkedText(MainActivity activity, TextView view, MessageLinks.Rendered rendered,
                                      SpannableString text) {
        for (MessageLinks.Link link : rendered.links) {
            text.setSpan(new URLSpan(link.url) {
                @Override public void onClick(View widget) { activity.openMessageLink(getURL()); }
            }, link.start, link.end, SPAN);
        }
        view.setText(text, TextView.BufferType.SPANNABLE);
        if (!rendered.links.isEmpty()) view.setMovementMethod(LinkMovementMethod.getInstance());
    }
}
