package local.ai.anywhere;

import android.content.res.ColorStateList;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Map;

/** Read-only native queries. Opening, refreshing or switching range never contacts a model. */
final class LocalAgentUsageUi {
    private final MainActivity activity;
    private final DialogUi ui;
    private final LocalAgentUsageLedger ledger;
    private DialogUi.Sheet sheet;
    private int generation;
    private LocalAgentUsageLedger.Range range = LocalAgentUsageLedger.Range.TODAY;

    LocalAgentUsageUi(MainActivity activity) {
        this(activity, new LocalAgentUsageLedger(activity));
    }
    LocalAgentUsageUi(MainActivity activity, LocalAgentUsageLedger ledger) {
        this.activity = activity; ui = activity.popupUi; this.ledger = ledger;
    }
    void open() {
        close();
        DialogUi.Sheet current = ui.create("本机 Agent", "模型用量", "只记录本机 Agent 已收到 HTTP 成功响应的模型请求；失败的 HTTP 请求不计入。按记录时手机的自然日汇总。只保存日期、协议、模型与实际计数，不保存对话、密钥或服务地址，也不估算费用。");
        sheet = current;
        RadioGroup choices = new RadioGroup(activity); choices.setOrientation(RadioGroup.HORIZONTAL);
        String[] labels = { "今天", "近 7 日", "全部" };
        LocalAgentUsageLedger.Range[] ranges = LocalAgentUsageLedger.Range.values();
        for (int i = 0; i < labels.length; i++) {
            RadioButton button = new RadioButton(activity); button.setId(View.generateViewId());
            button.setText(labels[i]); button.setContentDescription("用量范围：" + labels[i]);
            button.setTextColor(ui.label("").getCurrentTextColor()); button.setButtonTintList(ColorStateList.valueOf(ui.accentColor()));
            choices.addView(button);
            if (ranges[i] == range) choices.check(button.getId());
            final LocalAgentUsageLedger.Range selected = ranges[i];
            button.setOnCheckedChangeListener((view, checked) -> { if (checked) { range = selected; reload(current); } });
        }
        current.content.addView(choices);
        LinearLayout results = new LinearLayout(activity); results.setOrientation(LinearLayout.VERTICAL); results.setTag("usage-results");
        current.content.addView(results);
        current.setPrimary("刷新", () -> reload(current));
        current.setSecondary("关闭", this::close);
        current.dialog.setOnDismissListener(dialog -> { if (sheet == current) { sheet = null; generation++; } });
        current.show(); reload(current);
    }
    void close() { generation++; DialogUi.Sheet old = sheet; sheet = null; if (old != null) old.dismiss(); }
    private void reload(DialogUi.Sheet current) {
        if (sheet != current) return;
        final int expected = ++generation;
        final LocalAgentUsageLedger.Range selected = range;
        LinearLayout results = current.content.findViewWithTag("usage-results");
        if (results == null) return;
        results.removeAllViews(); results.addView(ui.label("正在读取本机统计…")); current.setError(null);
        new Thread(() -> {
            LocalAgentUsageLedger.Report report;
            try { report = ledger.report(selected); }
            catch (IOException | ArithmeticException error) {
                activity.runOnUiThread(() -> {
                    if (sheet != current || generation != expected) return;
                    results.removeAllViews(); current.setError("未能读取本机用量统计，原数据已保留。");
                });
                return;
            }
            activity.runOnUiThread(() -> {
                if (sheet != current || generation != expected) return;
                results.removeAllViews();
                if (selected == LocalAgentUsageLedger.Range.LAST_7_DAYS) results.addView(ui.label(report.today.minusDays(6) + " 至 " + report.today + " · 含今天"));
                addCounts(results, "合计", report.total);
                results.addView(ui.label("输入与输出是服务返回的统一总口径。缓存读取、缓存写入属于输入，推理属于输出，不重复相加。服务报告总量单独展示，不与其他字段相加，也不据此推算缺失字段。字段未返回时显示“未提供”；部分请求有值时仅合计已返回值。"));
                if (report.total.requests == 0) { results.addView(ui.label("这个范围还没有模型用量记录。旧聊天不会补算。")); return; }
                results.addView(ui.label("按协议与模型"));
                for (LocalAgentUsageLedger.Model model : report.models) addCounts(results, protocol(model.provider) + " · " + model.name, model.counts);
                results.addView(ui.label("按自然日"));
                for (Map.Entry<LocalDate, LocalAgentUsageLedger.Counts> day : report.days.entrySet()) addCounts(results, day.getKey().toString(), day.getValue());
            });
        }, "local-agent-usage-read").start();
    }
    private void addCounts(LinearLayout results, String title, LocalAgentUsageLedger.Counts counts) {
        TextView heading = ui.label(title); heading.setTextSize(16); results.addView(heading);
        TextView text = ui.label(describe(counts)); text.setTextSize(13); text.setTextIsSelectable(true); results.addView(text);
    }
    static String describe(LocalAgentUsageLedger.Counts counts) {
        return LocalAgentUsageLedger.describe(counts);
    }
    private static String protocol(LocalAgentRunner.Provider provider) {
        switch (provider) {
            case ANTHROPIC: return "Anthropic Messages";
            case GEMINI: return "Gemini";
            case OPENAI_RESPONSES: return "OpenAI Responses";
            default: return "OpenAI 兼容";
        }
    }
}
