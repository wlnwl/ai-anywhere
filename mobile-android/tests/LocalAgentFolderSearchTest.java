package local.ai.anywhere;

/** Pure matcher checks; actual ContentResolver paging/grants are covered by FolderSmoke. */
public final class LocalAgentFolderSearchTest {
    private static int checks;
    private static void check(boolean condition, String detail) { if (!condition) throw new AssertionError(detail); checks++; }
    public static void main(String[] args) throws Exception {
        String text = "header\r\nERROR [a+b] first\rinfo\nERROR [a+b] second\n";
        LocalAgentFolder.MatchPage found = LocalAgentFolder.matchLines(text, "[a+b]", 20);
        check(found.total == 2 && found.matches.length() == 2, "literal regex metacharacters match exactly");
        check(found.matches.getJSONObject(0).getInt("line") == 2 && found.matches.getJSONObject(1).getInt("line") == 4, "CRLF, CR and LF all use correct one-based line numbers");
        check(LocalAgentFolder.matchLines("aaaab\na+b\n[a+b]", "[a+b]", 20).total == 1, "keyword is never executed as a regex");
        check(LocalAgentFolder.matchLines("Error\nERROR\nerror", "ERROR", 20).total == 1, "case-sensitive matching follows declared contract");
        check(LocalAgentFolder.matchLines("日志故障\n正常", "故障", 20).matches.getJSONObject(0).getInt("line") == 1, "Chinese keyword supported");
        check(LocalAgentFolder.matchLines("needle twice needle", "needle", 20).total == 1, "at most one result per matching line");
        StringBuilder many = new StringBuilder(); for (int i = 0; i < 35; i++) many.append("needle line ").append(i).append('\n');
        LocalAgentFolder.MatchPage limited = LocalAgentFolder.matchLines(many.toString(), "needle", 20);
        check(limited.total == 35 && limited.matches.length() == 20, "output limit still reports omitted matching lines accurately");
        check(LocalAgentFolder.matchLines(many.toString(), "needle", 0).total == 35 && LocalAgentFolder.matchLines(many.toString(), "needle", 0).matches.length() == 0, "exhausted page budget counts without leaking extra snippets");
        String keyword = repeat('k', 128), longLine = repeat('x', 500) + keyword + repeat('y', 500);
        String snippet = LocalAgentFolder.matchLines(longLine, keyword, 20).matches.getJSONObject(0).getString("text");
        check(snippet.length() <= 160 && snippet.contains(keyword), "even the maximum keyword fits fully in a bounded snippet");
        check(snippet.startsWith("…") && snippet.endsWith("…"), "omitted line context is marked");
        String emoji = ""; for (int i = 0; i < 100; i++) emoji += "🦊";
        snippet = LocalAgentFolder.matchLines(emoji + "needle" + emoji, "needle", 20).matches.getJSONObject(0).getString("text");
        check(snippet.length() <= 160 && !Character.isLowSurrogate(snippet.charAt(1)) && !Character.isHighSurrogate(snippet.charAt(snippet.length()-2)), "snippet boundaries do not split surrogate pairs");
        check(LocalAgentFolder.matchLines("", "needle", 20).total == 0, "empty file has no phantom line");
        check(LocalAgentFolder.matchLines(repeat('\n', 65536), "absent", 20).total == 0, "many short nonmatching lines remain bounded");
        check(LocalAgentFolder.matchLines("\n\nneedle", "needle", 20).matches.getJSONObject(0).getInt("line") == 3, "empty leading lines count");
        for (String invalid : new String[]{null,""," ","a\nb","a\rb","a\0b",repeat('x',129)}) {
            boolean rejected = false; try { LocalAgentFolder.validateKeyword(invalid); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "invalid single-line keyword rejected");
        }
        check(LocalAgentCheckpoint.readOnly("search_folder_text"), "recovery classifies folder search as read-only");
        org.json.JSONArray matches = new org.json.JSONArray(), issues = new org.json.JSONArray();
        for (int i = 0; i < 20; i++) matches.put(new org.json.JSONObject().put("file", "fixed-handle").put("name", repeat('\u0001', 180)).put("text", repeat('\u0002', 160)).put("line", i + 1));
        for (int i = 0; i < 64; i++) issues.put(new org.json.JSONObject().put("file", "fixed-handle").put("name", repeat('\u0003', 180)).put("reason", "unreadable_or_binary"));
        org.json.JSONObject huge = new org.json.JSONObject().put("matches", matches).put("issues", issues).put("matches_omitted", 0).put("issues_omitted", 0).put("complete", true).put("partial", false);
        String bounded = LocalAgentFolder.boundedResult(huge);
        org.json.JSONObject parsed = new org.json.JSONObject(bounded);
        check(bounded.length() <= 15000, "JSON-escaped output fits below Runner truncation boundary");
        check(parsed.getJSONArray("matches").length() + parsed.getInt("matches_omitted") == 20, "serialization-budget trimming counts all omitted matches");
        check(parsed.getJSONArray("issues").length() + parsed.getInt("issues_omitted") == 64, "serialization-budget trimming also counts omitted issue records");
        check(parsed.getBoolean("partial") && !parsed.getBoolean("complete") && parsed.getBoolean("output_limited"), "trimmed JSON never claims complete coverage");
        System.out.println("LocalAgentFolderSearchTest: " + checks + " checks passed");
    }
    private static String repeat(char ch, int count) { char[] chars = new char[count]; java.util.Arrays.fill(chars, ch); return new String(chars); }
}
