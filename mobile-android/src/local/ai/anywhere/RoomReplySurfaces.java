package local.ai.anywhere;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/** Matches the web project's opaque light and dark agent tints and stable ID allocation. */
final class RoomReplySurfaces {
    private static final int[][] SURFACES = {
            {0xffd8e9ff, 0xff253c5d}, {0xffffe8b8, 0xff543d1f}, {0xffe8ddff, 0xff422f5d},
            {0xffd4f1db, 0xff234938}, {0xfffadae8, 0xff572d46}, {0xffc8eeea, 0xff1d4948},
            {0xffffddd2, 0xff613931}, {0xffdce1fa, 0xff343861}, {0xffe7edc1, 0xff454b26},
            {0xfff2d9f6, 0xff503457}, {0xfff2e0ca, 0xff473927}, {0xffd4edf7, 0xff21495b}
    };

    static Map<String, Integer> assign(Iterable<String> memberIds, Iterable<String> replyIds) {
        TreeSet<String> members = new TreeSet<>();
        for (String id : memberIds) members.add(id);
        Map<String, Integer> slots = new LinkedHashMap<>();
        boolean[] used = new boolean[SURFACES.length];
        for (String id : members) reserve(id, slots, used);
        for (String id : replyIds) reserve(id, slots, used);
        return slots;
    }

    private static void reserve(String id, Map<String, Integer> slots, boolean[] used) {
        if (id.isEmpty() || slots.containsKey(id)) return;
        if (slots.size() >= used.length) {
            slots.put(id, slots.size());
            return;
        }
        int hash = 0x811c9dc5;
        for (int i = 0; i < id.length(); i++) hash = (hash ^ id.charAt(i)) * 0x01000193;
        int slot = (int) (Integer.toUnsignedLong(hash) % used.length);
        while (used[slot]) slot = (slot + 1) % used.length;
        used[slot] = true;
        slots.put(id, slot);
    }

    static int surface(int slot, boolean day) {
        int base = SURFACES[slot % SURFACES.length][day ? 0 : 1];
        int tier = slot / SURFACES.length;
        double fade = .55 * tier / (tier + 4);
        return ReplyColors.mix(base, day ? 0xffffffff : 0xff000000, fade);
    }

    static int panel(int slot, boolean day, int background) {
        return ReplyColors.mix(surface(slot, day), background, .55);
    }

    static int identity(int slot, boolean day, int panel) {
        int[] pair = SURFACES[slot % SURFACES.length];
        return ReplyColors.readable(ReplyColors.mix(pair[0], pair[1], day ? .85 : .15), panel);
    }
}
