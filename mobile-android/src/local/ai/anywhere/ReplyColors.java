package local.ai.anywhere;

/** Semantic reply colors derived from the actual opaque bubble fill. */
final class ReplyColors {
    private static final double MIN_CONTRAST = 4.5;
    private static final int BLACK = 0xff000000;
    private static final int WHITE = 0xffffffff;
    private static final double[] LINEAR = new double[256];

    static {
        for (int i = 0; i < LINEAR.length; i++) {
            double channel = i / 255.0;
            LINEAR[i] = channel <= .04045 ? channel / 12.92 : Math.pow((channel + .055) / 1.055, 2.4);
        }
    }

    final int body, primary, secondary, code, detail;

    ReplyColors(int surface, int text, int accent, int secondaryAccent) {
        int ink = neutralInk(surface);
        body = readable(mix(text, accent, .34), surface);
        primary = readable(accent, surface);
        secondary = readable(secondaryAccent, surface);

        // Keep the code surface close enough to the bubble to support the same neutral ink.
        int tint = mix(surface, accent, .11);
        detail = adjust(tint, surface, ink);
        code = readable(ink == BLACK ? 0xff096b59 : 0xff9de8ca, detail);
    }

    static int over(int foreground, int background) {
        return mix(background, foreground, (foreground >>> 24) / 255.0);
    }

    static int mix(int from, int to, double amount) {
        int red = interpolate((from >> 16) & 255, (to >> 16) & 255, amount);
        int green = interpolate((from >> 8) & 255, (to >> 8) & 255, amount);
        int blue = interpolate(from & 255, to & 255, amount);
        return 0xff000000 | (red << 16) | (green << 8) | blue;
    }

    private static int interpolate(int from, int to, double amount) {
        return (int) Math.round(from + (to - from) * amount);
    }

    private static double luminance(int color) {
        return .2126 * LINEAR[(color >> 16) & 255] + .7152 * LINEAR[(color >> 8) & 255]
                + .0722 * LINEAR[color & 255];
    }

    static double contrast(int first, int second) {
        double a = luminance(first), b = luminance(second);
        return (Math.max(a, b) + .05) / (Math.min(a, b) + .05);
    }

    static int readable(int color, int background) {
        return adjust(over(color, background), neutralInk(background), background);
    }

    private static int neutralInk(int background) {
        return contrast(BLACK, background) >= contrast(WHITE, background) ? BLACK : WHITE;
    }

    private static int adjust(int color, int fallback, int background) {
        if (contrast(color, background) >= MIN_CONTRAST) return color;
        for (int step = 1; step < 10; step++) {
            int adjusted = mix(color, fallback, step / 10.0);
            if (contrast(adjusted, background) >= MIN_CONTRAST) return adjusted;
        }
        return fallback;
    }
}
