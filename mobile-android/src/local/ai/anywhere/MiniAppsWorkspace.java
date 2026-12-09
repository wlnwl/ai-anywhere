package local.ai.anywhere;

import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Native mini-app workspace. Only explicit human input records data; never executes user code. */
final class MiniAppsWorkspace {
  private final MainActivity activity;
  private final MiniAppsStore store;
  private final List<DialogUi.Sheet> sheets = new ArrayList<>();
  private final RoutineWorkspace routines;
  private long generation;

  MiniAppsWorkspace(MainActivity activity) {
    this.activity = activity;
    store = new MiniAppsStore(activity.getNoBackupFilesDir());
    routines = new RoutineWorkspace(activity);
  }

  void open() {
    DialogUi.Sheet page = sheet("本机小工具", "独立界面与本机数据。自建字段只定义表单，不运行脚本；数据不会自动交给模型。");
    page.setPrimary("新建小工具", () -> create(page));
    page.content.addView(
        activity.popupUi.actionLink("定时与价格提醒", "本地定时通知；用户指定的公开商品价格条件", routines::open));
    page.setSecondary("关闭", page::dismiss);
    page.show();
    work(
        page,
        () -> store.list(),
        apps -> {
          for (MiniAppsStore.App app : apps)
            page.content.addView(
                activity.popupUi.actionLink(
                    app.name, app.records.size() + " 条记录", () -> showApp(app.id)));
        });
    RoutineScheduler.restore(activity);
    MiniAppRecordScheduler.restore(activity);
  }

  private DialogUi.Sheet sheet(String title, String description) {
    DialogUi.Sheet sheet = activity.popupUi.create("本机小工具", title, description);
    sheets.add(sheet);
    return sheet;
  }

  void close() {
    generation++;
    routines.close();
    for (DialogUi.Sheet sheet : new ArrayList<>(sheets)) sheet.dismiss();
    sheets.clear();
  }

  private void showApp(String id) {
    DialogUi.Sheet page = sheet("小工具数据", "正在读取本机记录…");
    page.setSecondary("关闭", page::dismiss);
    page.show();
    work(
        page,
        () -> store.get(id),
        app -> {
          page.content.addView(activity.popupUi.label(app.name));
          if (MiniAppsStore.WATER.equals(id))
            page.content.addView(
                activity.popupUi.label(
                    MiniAppsStore.waterReport(
                        app, System.currentTimeMillis(), ZoneId.systemDefault())));
          page.setPrimary("添加记录", () -> add(app, page));
          page.content.addView(activity.popupUi.actionLink("定时记一条提醒", "选择计划字段和时间；只记录提醒触发，不代表测量或行为已经发生", () -> add(app, page, true)));
          page.content.addView(activity.popupUi.actionLink("查看定时记录", app.schedules.size() + " 项计划与历史，可取消未触发项", () -> scheduled(app.id, page)));
          if (!app.records.isEmpty())
            page.content.addView(
                activity.popupUi.actionLink(
                    "撤消上一条",
                    recordText(app, app.records.get(app.records.size() - 1)),
                    () -> undo(app, page, () -> true, null)));
          int from = Math.max(0, app.records.size() - 50);
          page.content.addView(
              activity.popupUi.label(
                  "共有 " + app.records.size() + " 条，显示最近 " + (app.records.size() - from) + " 条。"));
          for (int i = app.records.size() - 1; i >= from; i--)
            page.content.addView(activity.popupUi.label(recordText(app, app.records.get(i))));
          if (!MiniAppsStore.WATER.equals(id))
            page.content.addView(
                activity.popupUi.actionLink(
                    "删除小工具",
                    "同时删除它的全部本机记录",
                    () -> {
                      DialogUi.Sheet confirm =
                          sheet(
                              "删除“" + app.name + "”？", "此操作会删除它的 " + app.records.size() + " 条记录。");
                      confirm.setPrimary(
                          "删除小工具",
                          () ->
                              work(
                                  confirm,
                                  () -> store.delete(id),
                                  removed -> {
                                    confirm.dismiss();
                                    page.dismiss();
                                    MiniAppRecordScheduler.restore(activity);
                                    open();
                                  }));
                      confirm.setSecondary("保留", confirm::dismiss);
                      confirm.show();
                    }));
        });
  }

  private void create(DialogUi.Sheet parent) {
    create(parent, "", "内容:文字\n数量:数字");
  }

  private void create(DialogUi.Sheet parent, String proposedName, String proposedFields) {
    DialogUi.Sheet form = sheet("新建小工具", "每行定义一个字段：字段名:文字、字段名:数字 或 字段名:是非。最多 8 项。");
    EditText name = activity.popupUi.field("小工具名称", proposedName, false),
        definition = activity.popupUi.field("字段定义（每行一个）", proposedFields, true);
    form.content.addView(name);
    form.content.addView(definition);
    form.setPrimary(
        "创建小工具",
        () -> {
          final List<MiniAppsStore.Field> fields;
          try {
            fields = fields(definition.getText().toString());
          } catch (IllegalArgumentException error) {
            form.setError(error.getMessage());
            return;
          }
          String title = name.getText().toString();
          work(
              form,
              () -> store.create(title, fields),
              app -> {
                form.dismiss();
                if (parent != null) parent.dismiss();
                showApp(app.id);
              });
        });
    form.setSecondary("取消", form::dismiss);
    form.show();
  }

  static List<MiniAppsStore.Field> fields(String text) {
    return MiniAppsRequest.fields(text);
  }

  private void add(MiniAppsStore.App app, DialogUi.Sheet parent) {
    add(app, parent, false);
  }

  private void add(MiniAppsStore.App app, DialogUi.Sheet parent, boolean scheduled) {
    DialogUi.Sheet form = sheet(scheduled ? "定时记一条提醒" : "添加“" + app.name + "”记录",
        scheduled ? "到点只追加一条带来源的“提醒已触发”记录。下面是你预先填写的计划值，不是实际测量，不计入喝水统计；无通知、模型或外部操作。系统省电可能延迟，重启后补记一次。" : "保存后才写入本机数据。");
    EditText when = scheduled ? activity.popupUi.field("触发时间（yyyy-MM-dd HH:mm）",
        java.time.LocalDateTime.now().plusHours(1).withSecond(0).withNano(0).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")), false) : null;
    if (when != null) form.content.addView(when);
    Map<String, android.view.View> inputs = new LinkedHashMap<>();
    for (MiniAppsStore.Field f : app.fields) {
      android.view.View input;
      if (f.type == MiniAppsStore.Type.BOOLEAN) {
        CheckBox check = new CheckBox(activity);
        check.setText(f.name);
        input = check;
      } else {
        EditText edit = activity.popupUi.field(f.name, "", f.type == MiniAppsStore.Type.TEXT);
        if (f.type == MiniAppsStore.Type.NUMBER)
          edit.setInputType(
              InputType.TYPE_CLASS_NUMBER
                  | InputType.TYPE_NUMBER_FLAG_DECIMAL
                  | InputType.TYPE_NUMBER_FLAG_SIGNED);
        input = edit;
      }
      input.setContentDescription("小工具字段：" + f.name);
      form.content.addView(input);
      inputs.put(f.name, input);
    }
    form.setPrimary(
        scheduled ? "保存定时记录" : "保存记录",
        () -> {
          JSONObject values = new JSONObject();
          final long at;
          try { at = scheduled ? MiniAppRecordScheduler.time(when.getText().toString(), ZoneId.systemDefault(), System.currentTimeMillis()) : System.currentTimeMillis(); }
          catch (IllegalArgumentException invalid) { form.setError(invalid.getMessage()); return; }
          try {
            for (Map.Entry<String, android.view.View> item : inputs.entrySet()) {
              android.view.View view = item.getValue();
              values.put(
                  item.getKey(),
                  view instanceof CheckBox
                      ? ((CheckBox) view).isChecked()
                      : ((EditText) view).getText().toString());
            }
          } catch (org.json.JSONException impossible) {
            throw new IllegalStateException(impossible);
          }
          work(
              form,
              () -> {
                if (scheduled) {
                  MiniAppsStore.Schedule result = store.schedule(app.id, values, at, System.currentTimeMillis());
                  try { MiniAppRecordScheduler.sync(activity); }
                  catch (RuntimeException | java.io.IOException failure) { return "计划已保存，但系统未能安排触发。请打开“查看定时记录”重试；不要重复创建。"; }
                  return result;
                }
                return store.append(app.id, values, at);
              },
              record -> {
                form.dismiss();
                parent.dismiss();
                showApp(app.id);
                if (record instanceof String) activity.notice((String) record);
              });
        });
    form.setSecondary("取消", form::dismiss);
    form.show();
  }

  private void scheduled(String appId, DialogUi.Sheet parent) {
    DialogUi.Sheet page = sheet("定时记录", "一次计划只触发一次。取消不会撤消已触发记录；删除或撤消记录也不会让旧计划重新触发。");
    page.setSecondary("关闭", page::dismiss);
    page.setPrimary("刷新并重新安排", () -> { page.dismiss(); scheduled(appId, parent); });
    page.show();
    MiniAppRecordScheduler.restore(activity);
    work(page, () -> store.get(appId), app -> {
      if (app.schedules.isEmpty()) page.content.addView(activity.popupUi.label("还没有定时记录。"));
      for (int i = app.schedules.size() - 1; i >= 0; i--) {
        MiniAppsStore.Schedule item = app.schedules.get(i);
        String state = item.state.equals("pending") ? "等待触发" : item.state.equals("cancelled") ? "已取消" : item.state.equals("fired") ? "提醒已触发" : "未追加：记录已满";
        StringBuilder detail = new StringBuilder(state + " · " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(item.at)));
        for (MiniAppsStore.Field field : app.fields) detail.append("\n计划 ").append(field.name).append("：").append(item.values().opt(field.name));
        page.content.addView(activity.popupUi.label(detail.toString()));
        if (item.state.equals("pending")) page.content.addView(activity.popupUi.actionLink("取消这项定时记录", "保留已取消状态，不再追加", () -> work(page,
            () -> { boolean removed = store.cancelSchedule(app.id, item.id); MiniAppRecordScheduler.restore(activity); return removed; },
            removed -> { page.dismiss(); scheduled(appId, parent); })));
      }
    });
  }

  private void undo(
      MiniAppsStore.App app,
      DialogUi.Sheet parent,
      BooleanSupplier current,
      Consumer<String> receipt) {
    if (app.records.isEmpty()) {
      if (receipt != null && current.getAsBoolean()) receipt.accept("还没有可撤消的喝水记录。");
      return;
    }
    MiniAppsStore.Record last = app.records.get(app.records.size() - 1);
    DialogUi.Sheet confirm = sheet("撤消上一条记录？", recordText(app, last));
    confirm.setPrimary(
        "撤消这条记录",
        () -> {
          if (!current.getAsBoolean()) {
            confirm.dismiss();
            return;
          }
          work(
              confirm,
              () -> store.undo(app.id, last.id),
              removed -> {
                confirm.dismiss();
                if (parent != null) {
                  parent.dismiss();
                  showApp(app.id);
                }
                if (receipt != null && current.getAsBoolean())
                  receipt.accept("reminder".equals(last.source)
                      ? "已撤消上一条提醒触发记录，实际喝水量未改变；该定时计划不会重新触发。"
                      : "已撤消上一条喝水记录。仅修改本机小工具。");
              });
        });
    confirm.setSecondary("保留", confirm::dismiss);
    confirm.show();
  }

  private static String recordText(MiniAppsStore.App app, MiniAppsStore.Record record) {
    StringBuilder text =
        new StringBuilder(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(record.at)));
    JSONObject values = record.values();
    if ("reminder".equals(record.source)) text.append("\n提醒已触发 · 来源：本机定时记录\n预定时间：")
        .append(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(record.scheduledAt)))
        .append("\n以下是预设计划值，不代表实际完成或测量：");
    else text.append("\n来源：手动记录");
    for (MiniAppsStore.Field field : app.fields)
      text.append("\n").append(field.name).append("：").append(values.opt(field.name));
    return text.toString();
  }

  private <T> void work(DialogUi.Sheet owner, Callable<T> action, Consumer<T> result) {
    long ticket = generation;
    owner.setBusy(true, "处理中…");
    new Thread(
            () -> {
              T value = null;
              String error = null;
              try {
                value = action.call();
              } catch (Exception e) {
                error = e.getMessage() == null ? "无法处理本机资料。" : e.getMessage();
              }
              final T completed = value;
              final String failure = error;
              activity.runOnUiThread(
                  () -> {
                    if (ticket != generation || !owner.dialog.isShowing()) return;
                    owner.setBusy(false, null);
                    if (failure != null) owner.setError(failure);
                    else result.accept(completed);
                  });
            },
            "mini-app-storage")
        .start();
  }

  static boolean matches(String text) {
    return MiniAppsRequest.parse(text) != null;
  }

  boolean handle(String text, BooleanSupplier current, Consumer<String> receipt) {
    MiniAppsRequest request = MiniAppsRequest.parse(text);
    if (request == null) return false;
    if (!current.getAsBoolean()) return true;
    if (request.kind == MiniAppsRequest.Kind.OPEN) {
      open();
      return true;
    }
    if (request.kind == MiniAppsRequest.Kind.WATER_OPEN) {
      showApp(MiniAppsStore.WATER);
      return true;
    }
    if (request.kind == MiniAppsRequest.Kind.CREATE) {
      create(null, request.name, request.definition);
      return true;
    }
    if (request.kind == MiniAppsRequest.Kind.PRICE) {
      routines.openPriceDraft(request.url, request.dropMode, request.drop, request.strict);
      return true;
    }
    DialogUi.Sheet pending = sheet("喝水记录", "本机数据，不调用模型。");
    pending.setSecondary("关闭", pending::dismiss);
    if (request.kind == MiniAppsRequest.Kind.TODAY || request.kind == MiniAppsRequest.Kind.WEEK) {
      pending.show();
      work(
          pending,
          () ->
              request.kind == MiniAppsRequest.Kind.WEEK
                  ? store.waterWeekReport(System.currentTimeMillis(), ZoneId.systemDefault())
                  : store.waterReport(System.currentTimeMillis(), ZoneId.systemDefault()),
          report -> {
            pending.dismiss();
            if (current.getAsBoolean()) receipt.accept(report);
          });
    } else if (request.kind == MiniAppsRequest.Kind.UNDO) {
      pending.show();
      work(
          pending,
          () -> store.get(MiniAppsStore.WATER),
          app -> {
            pending.dismiss();
            if (current.getAsBoolean()) undo(app, null, current, receipt);
          });
    } else {
      int amount = request.amount;
      pending.content.addView(activity.popupUi.label("记录这次喝水：" + amount + " 毫升。"));
      pending.setPrimary(
          "确认记录",
          () -> {
            if (!current.getAsBoolean()) {
              pending.dismiss();
              return;
            }
            work(
                pending,
                () ->
                    store.append(
                        MiniAppsStore.WATER,
                        new JSONObject().put("毫升", String.valueOf(amount)),
                        System.currentTimeMillis()),
                record -> {
                  pending.dismiss();
                  if (current.getAsBoolean())
                    receipt.accept("已在本机喝水小工具记录 " + amount + " 毫升。可用“/喝水 查询”查看或“/喝水 撤消”撤消上一条。");
                });
          });
      pending.show();
    }
    return true;
  }
}
