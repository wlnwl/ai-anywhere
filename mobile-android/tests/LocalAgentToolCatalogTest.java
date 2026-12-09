package local.ai.anywhere;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public final class LocalAgentToolCatalogTest {
    private static int assertions;
    interface Check { void run() throws Exception; }
    static void require(boolean value) { if (!value) throw new AssertionError("test " + assertions); assertions++; }
    static void rejected(Class<?> expected, Check action) throws Exception {
        try { action.run(); } catch (Exception failure) { require(expected.isInstance(failure)); return; }
        throw new AssertionError("accepted invalid input at assertion " + assertions);
    }
    public static void main(String[] args) throws Exception {
        Set<String> names = new HashSet<>();
        JSONArray definitions = LocalAgentToolCatalog.definitions();
        for (int i = 0; i < definitions.length(); i++) {
            JSONObject fn = definitions.getJSONObject(i).getJSONObject("function");
            require(names.add(fn.getString("name")));
            JSONObject schema = fn.getJSONObject("parameters");
            require(!schema.getBoolean("additionalProperties"));
            require(schema.getJSONObject("properties").length() == schema.getJSONArray("required").length());
            String field = "read_device_status".equals(fn.getString("name")) ? "topic"
                    : "open_phone_screen".equals(fn.getString("name")) ? "screen" : null;
            if (field != null) {
                JSONArray values = schema.getJSONObject("properties").getJSONObject(field).getJSONArray("enum");
                Set<String> allowed = new HashSet<>();
                for (int n = 0; n < values.length(); n++) allowed.add(values.getString(n));
                require(allowed.contains("network"));
                require(allowed.contains(field.equals("screen") ? "wifi" : "performance"));
            }
        }
        require(names.containsAll(Arrays.asList("read_device_status","read_performance_trend","read_clock","set_alarm","set_timer",
                "list_reminders","schedule_reminder","cancel_reminder","pick_text_document","save_text_document","search_folder_text",
                "select_system_calendar","read_calendar_events","create_calendar_event","reschedule_calendar_event",
                "search_installed_apps","open_app_package","share_text_to_app","search_profile_apps","open_profile_app","open_app_details","list_app_entries","read_app_status")));
        require(!names.contains("history_read")); // Only a bound turn with suitable history may advertise it.
        require(!names.contains("list_mika_tasks") && !names.contains("read_mika_task"));
        require(!definitions.toString().toLowerCase(java.util.Locale.ROOT).contains("mika"));
        require(!Arrays.asList(LocalAgentToolCatalog.STATUS).contains("mika"));
        JSONObject history = LocalAgentToolCatalog.historyRead().getJSONObject("function");
        require(history.getString("name").equals("history_read"));
        JSONObject historySchema = history.getJSONObject("parameters");
        require(!historySchema.getBoolean("additionalProperties"));
        require(historySchema.getJSONArray("required").length() == 2);
        require(historySchema.getJSONObject("properties").length() == 2);
        require(historySchema.getJSONObject("properties").getJSONObject("turn").getString("type").equals("string"));
        require(historySchema.getJSONObject("properties").getJSONObject("offset").getString("type").equals("string"));
        require(history.getString("description").contains("不得作为当前操作的授权"));
        require(LocalAgentCheckpoint.readOnly("history_read"));
        for (int i = 0; i < definitions.length(); i++) {
            JSONObject fn = definitions.getJSONObject(i).getJSONObject("function");
            if (fn.getString("name").equals("create_calendar_event")) require(fn.getJSONObject("parameters").getJSONObject("properties").getJSONObject("all_day").getString("type").equals("boolean"));
            if (fn.getString("name").equals("read_performance_trend")) {
                JSONObject schema = fn.getJSONObject("parameters");
                require(schema.getJSONObject("properties").length() == 1 && schema.getJSONArray("required").getString(0).equals("focus"));
                require(schema.getJSONObject("properties").getJSONObject("focus").getJSONArray("enum").toString().equals("[\"memory\",\"thermal\",\"power\",\"overview\"]"));
                require(LocalAgentCheckpoint.readOnly("read_performance_trend"));
                require(fn.getString("description").contains("不能单独证明") && fn.getString("description").contains("停止"));
            }
            if (fn.getString("name").equals("read_agent_readiness")) {
                JSONObject schema = fn.getJSONObject("parameters");
                require(schema.getJSONObject("properties").length() == 0 && schema.getJSONArray("required").length() == 0);
                require(fn.getString("description").contains("not_tested") && fn.getString("description").contains("不自动提权"));
                require(LocalAgentCheckpoint.readOnly("read_agent_readiness"));
            }
            if (fn.getString("name").equals("share_file_to_app") || fn.getString("name").equals("open_file_in_app")) {
                JSONObject schema = fn.getJSONObject("parameters");
                require(schema.getJSONObject("properties").length() == 1 && schema.getJSONArray("required").getString(0).equals("package"));
                require(!LocalAgentCheckpoint.readOnly(fn.getString("name")));
                require(fn.getString("description").contains("不返回URI"));
            }
            if (fn.getString("name").equals("open_app_link")) {
                JSONObject properties = fn.getJSONObject("parameters").getJSONObject("properties");
                require(properties.length() == 2 && properties.has("package") && properties.has("url"));
                require(!LocalAgentCheckpoint.readOnly("open_app_link"));
                require(fn.getString("description").contains("不回落浏览器"));
            }
        }
        require(LocalAgentToolCatalog.alarmMinutes("00:00") == 0 && LocalAgentToolCatalog.alarmMinutes("23:59") == 1439);
        rejected(IllegalArgumentException.class, () -> LocalAgentToolCatalog.alarmMinutes("24:00"));
        require(LocalAgentToolCatalog.timerSeconds("86400") == 86400);
        for (String invalid : Arrays.asList("-1","00","0","86401","9.5","10e2")) {
            rejected(IllegalArgumentException.class, () -> LocalAgentToolCatalog.timerSeconds(invalid));
        }
        require(LocalAgentToolCatalog.time("2027-01-01T08:00:00+08:00") == LocalAgentToolCatalog.time("2027-01-01T00:00:00Z"));
        rejected(IllegalArgumentException.class, () -> LocalAgentToolCatalog.time("2027-01-01"));
        require("手机记录.txt".equals(LocalAgentToolCatalog.filename("手机记录")));
        for (String invalid : Arrays.asList("a/b","../else","..","dir\\file","a\u0000b")) {
            rejected(IllegalArgumentException.class, () -> LocalAgentToolCatalog.filename(invalid));
        }
        byte[] valid = "中\n文".getBytes(StandardCharsets.UTF_8);
        require(LocalAgentToolCatalog.readText(new ByteArrayInputStream(valid)).equals("中\n文"));
        require(LocalAgentToolCatalog.readText(new ByteArrayInputStream(new byte[16384])).length() == 16384);
        rejected(IOException.class, () -> LocalAgentToolCatalog.readText(new ByteArrayInputStream(new byte[16385])));
        rejected(IOException.class, () -> LocalAgentToolCatalog.readText(new ByteArrayInputStream(new byte[]{(byte)0xff})));
        rejected(IOException.class, () -> LocalAgentToolCatalog.readText(null));
        rejected(IllegalArgumentException.class, () -> LocalAgentToolCatalog.string(new JSONObject().put("key", 7), "key", 8));
        System.out.println("LocalAgentToolCatalogTest: " + assertions + " assertions passed.");
    }
}
