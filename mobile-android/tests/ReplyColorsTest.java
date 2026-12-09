package local.ai.anywhere;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** JVM coverage for reply contrast on light, dark and borderline surfaces, plus room color identity. */
public final class ReplyColorsTest {
    private static final int MANY_AGENTS = 96;

    public static void main(String[] args) {
        same(21.0, ReplyColors.contrast(0xff000000, 0xffffffff));
        same(0xff808080, ReplyColors.mix(0xff000000, 0xffffffff, .5));
        same(0xff808080, ReplyColors.over(0x80ffffff, 0xff000000));
        same(0xffc7d9ff, ReplyColors.readable(0xffc7d9ff, 0xff17212f));

        int[][] themeRoles = {
                {0xff1d1b18, 0xfff3efe6, 0xffffd18a, 0xfff5a8a0},
                {0xff1c1c1e, 0xfff5f5f7, 0xff86c9f8, 0xffd6bbfb},
                {0xffffffff, 0xff16202c, 0xff1253ab, 0xff78378e},
                {0xfffbf9f4, 0xff24211c, 0xff1c54ae, 0xff923a71},
                {0xff767676, 0xff888888, 0xff939393, 0xff6c6c6c}
        };
        for (int[] theme : themeRoles) {
            checkRoles(theme[0], theme);
            for (int slot = 0; slot < MANY_AGENTS; slot++) {
                for (boolean light : Arrays.asList(true, false)) {
                    int panel = RoomReplySurfaces.panel(slot, light, theme[0]);
                    checkRoles(panel, theme);
                    readable(RoomReplySurfaces.identity(slot, light, panel), panel);
                    readable(ReplyColors.readable(theme[1], panel), panel);
                }
            }
        }

        // These two distinct IDs hash to the same home slot.
        String first = "agent-2", second = "agent-17";
        int home = RoomReplySurfaces.assign(Collections.singleton(first), Collections.emptyList()).get(first);
        same(home, RoomReplySurfaces.assign(Collections.singleton(second), Collections.emptyList()).get(second));
        List<String> members = Arrays.asList(second, first, first);
        Map<String, Integer> slots = RoomReplySurfaces.assign(members, Arrays.asList(first, "bot-a", "bot-b"));
        same(slots, RoomReplySurfaces.assign(Arrays.asList(first, second),
                Arrays.asList("bot-a", first, "bot-b", "bot-a")));
        same(4, new HashSet<>(slots.values()).size());
        for (Map.Entry<String, Integer> entry : slots.entrySet()) {
            same(entry.getValue(), RoomReplySurfaces.assign(members,
                    Arrays.asList(first, "bot-a", "bot-b", "new-bot")).get(entry.getKey()));
        }

        List<String> many = new ArrayList<>();
        for (int n = 0; n < MANY_AGENTS; n++) many.add("agent-" + n);
        Map<String, Integer> room = RoomReplySurfaces.assign(many, Collections.emptyList());
        same(MANY_AGENTS, new HashSet<>(room.values()).size());
        for (boolean light : Arrays.asList(true, false)) {
            Set<Integer> fills = new HashSet<>();
            for (int slot : room.values()) {
                int surface = RoomReplySurfaces.surface(slot, light);
                same(255, surface >>> 24);
                fills.add(surface);
            }
            same(MANY_AGENTS, fills.size());
        }
        System.out.println("ReplyColorsTest passed");
    }

    private static void checkRoles(int fill, int[] theme) {
        ReplyColors colors = new ReplyColors(fill, theme[1], theme[2], theme[3]);
        readable(colors.body, fill);
        readable(colors.primary, fill);
        readable(colors.secondary, fill);
        readable(colors.code, colors.detail);
    }

    private static void readable(int foreground, int background) {
        same(255, foreground >>> 24);
        same(255, background >>> 24);
        if (ReplyColors.contrast(foreground, background) < 4.5) {
            throw new AssertionError(String.format("Low contrast %08x on %08x", foreground, background));
        }
    }

    private static void same(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
