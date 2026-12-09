package local.ai.anywhere;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Exact human intents become a native editable schema draft, never executable app code. */
final class MiniAppsRequest {
  enum Kind {
    OPEN,
    WATER_OPEN,
    TODAY,
    WEEK,
    ADD,
    UNDO,
    CREATE,
    PRICE
  }

  final Kind kind;
  final String name, definition, url, dropMode, drop;
  final int amount;
  final boolean strict;

  private MiniAppsRequest(
      Kind kind, String name, String definition, int amount, String url, String mode, String drop) {
    this(kind, name, definition, amount, url, mode, drop, false);
  }

  private MiniAppsRequest(
      Kind kind,
      String name,
      String definition,
      int amount,
      String url,
      String mode,
      String drop,
      boolean strict) {
    this.kind = kind;
    this.name = name;
    this.definition = definition;
    this.amount = amount;
    this.url = url;
    dropMode = mode;
    this.drop = drop;
    this.strict = strict;
  }

  private static MiniAppsRequest simple(Kind kind) {
    return new MiniAppsRequest(kind, "", "", 0, "", "", "");
  }

  static MiniAppsRequest parse(String text) {
    if (text == null) return null;
    String value = text.trim();
    if (value.equals("/小工具") || value.equals("打开本机小工具")) return simple(Kind.OPEN);
    if (value.matches("(?:给我做个喝水记录|打开喝水记录|打开喝水小工具)[。！!]?")) return simple(Kind.WATER_OPEN);
    if (value.matches("(?:/喝水(?: 查询)?|今天喝了多少水[？?]?|查询喝水记录)")) return simple(Kind.TODAY);
    if (value.matches("(?:/喝水 本周|(?:这周|本周)喝了多少水[？?]?)")) return simple(Kind.WEEK);
    if (value.matches("(?:/喝水 撤消|撤消上一条喝水记录)")) return simple(Kind.UNDO);
    Matcher add =
        Pattern.compile(
                "(?:/喝水\\s+([0-9]{1,4})(?:\\s*毫升)?|(?:记录喝水|喝了)\\s*([0-9]{1,4})\\s*毫升(?:水)?)")
            .matcher(value);
    if (add.matches())
      return new MiniAppsRequest(
          Kind.ADD,
          "",
          "",
          Integer.parseInt(add.group(1) == null ? add.group(2) : add.group(1)),
          "",
          "",
          "");
    Matcher price =
        Pattern.compile(
                "(?:/价格提醒|监控价格|降价提醒)\\s+(https://\\S+)\\s+(?:下降|降价)(超过)?([0-9]{1,12}(?:\\.[0-9]{1,4})?)\\s*(元|块|%|％)(?:(?:就?提醒我)|告诉我)?[。]?")
            .matcher(value);
    if (price.matches())
      return new MiniAppsRequest(
          Kind.PRICE,
          "",
          "",
          0,
          price.group(1),
          price.group(4).matches("元|块") ? "amount" : "percent",
          price.group(3),
          price.group(2) != null);
    Matcher missingUrl =
        Pattern.compile(
                "(?:这件|这个商品|该商品)?(?:降价|价格下降|下降)(超过|至少)([0-9]{1,12}(?:\\.[0-9]{1,4})?)(?:元|块)(?:就?提醒我|告诉我)[。]?")
            .matcher(value);
    if (missingUrl.matches())
      return new MiniAppsRequest(
          Kind.PRICE,
          "",
          "",
          0,
          "",
          "amount",
          missingUrl.group(2),
          "超过".equals(missingUrl.group(1)));
    Matcher create =
        Pattern.compile(
                "(?:给我做个|帮我做个|创建一个)([^，,。！？!?\\n"
                    + "]{1,25}?记录)(?:[，,]\\s*(?:字段(?:是|为|包括)?|记录)[:：]?\\s*([^。！？!?\\n"
                    + "]{1,200}))?[。]?")
            .matcher(value);
    if (!create.matches()) return null;
    String name = create.group(1).trim();
    if (name.contains("并") || name.contains("发送") || name.contains("上传") || name.contains("脚本"))
      return null;
    String definition;
    if (create.group(2) != null) {
      String[] labels = create.group(2).split("[、,，]|和");
      StringBuilder fields = new StringBuilder();
      for (String raw : labels) {
        String label = raw.trim();
        if (label.isEmpty()) continue;
        if (label.matches(".*[:：].*")) {
          fields.append(label).append('\n');
          continue;
        }
        if (!label.matches("[\\p{L}\\p{N} _（）()]{1,40}")) return null;
        String type =
            label.startsWith("是否") || label.startsWith("已完成")
                ? "是非"
                : label.matches(".*(?:数量|金额|价格|次数|页数|字数|体重|步数|公里数|分钟|小时|毫升|得分)$") ? "数字" : "文字";
        fields.append(label).append(':').append(type).append('\n');
      }
      definition = fields.toString().trim();
    } else if (name.contains("读书")) definition = "书名:文字\n页数:数字\n是否读完:是非";
    else if (name.contains("支出") || name.contains("记账")) definition = "用途:文字\n金额:数字";
    else if (name.contains("跑步") || name.contains("运动")) definition = "项目:文字\n分钟:数字";
    else definition = "内容:文字";
    if (definition.isEmpty()) return null;
    return new MiniAppsRequest(Kind.CREATE, name, definition, 0, "", "", "");
  }

  static List<MiniAppsStore.Field> fields(String text) {
    List<MiniAppsStore.Field> result = new ArrayList<>();
    for (String line : text.split("\\r?\\n")) {
      if (line.trim().isEmpty()) continue;
      String[] parts = line.trim().split("[:：]", -1);
      if (parts.length != 2) throw new IllegalArgumentException("字段格式应为：名称:文字、名称:数字 或 名称:是非。");
      MiniAppsStore.Type type;
      switch (parts[1].trim()) {
        case "文字":
          type = MiniAppsStore.Type.TEXT;
          break;
        case "数字":
          type = MiniAppsStore.Type.NUMBER;
          break;
        case "是非":
          type = MiniAppsStore.Type.BOOLEAN;
          break;
        default:
          throw new IllegalArgumentException("字段类型只支持文字、数字、是非。");
      }
      result.add(new MiniAppsStore.Field(parts[0].trim(), type));
    }
    return result;
  }
}
