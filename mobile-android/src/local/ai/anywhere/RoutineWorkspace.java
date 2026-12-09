package local.ai.anywhere;

import android.content.Intent;
import android.provider.Settings;
import android.text.InputType;
import android.widget.EditText;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/** Explicit user forms for timers and fixed public-price conditions. */
final class RoutineWorkspace {
  private final MainActivity activity;
  private final List<DialogUi.Sheet> sheets = new ArrayList<>();
  private long generation;

  RoutineWorkspace(MainActivity activity) {
    this.activity = activity;
  }

  void open() {
    DialogUi.Sheet page =
        sheet("定时与价格提醒", "定时通知在本机安排；价格提醒按所选间隔检查公开 HTTPS 商品页面，系统休眠、无网络或强行停止应用会延迟。不会登录、下单或执行脚本。");
    page.content.addView(activity.popupUi.actionLink("新建倒计时", "到期通知，不启动其他应用", this::timer));
    page.content.addView(
        activity.popupUi.actionLink(
            "管理本机定时提醒", "查看、调整或取消一次和周期提醒", () -> new LocalAgentReminderUi(activity).open()));
    page.setPrimary("新建降价提醒", () -> priceForm(page));
    page.setSecondary("关闭", page::dismiss);
    page.show();
    work(
        page,
        () -> RoutineScheduler.store(activity).list(),
        entries -> {
          if (entries.isEmpty()) page.content.addView(activity.popupUi.label("没有价格条件。"));
          for (RoutineStore.Entry entry : entries)
            page.content.addView(
                activity.popupUi.actionLink(
                    entry.name,
                    (entry.enabled ? "检查中" : entry.alerted ? "已提醒并停止" : "已暂停")
                        + " · "
                        + entry.condition(),
                    () -> detail(entry.id)));
        });
    RoutineScheduler.restore(activity);
  }

  private void timer() {
    DialogUi.Sheet form = sheet("新建倒计时", "确认后保存本机通知。系统节电可能延迟通知，可在本机定时提醒中取消。");
    EditText title = activity.popupUi.field("倒计时名称", "喝水休息", false),
        minutes = activity.popupUi.field("分钟（1 至 10080）", "10", false);
    minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
    form.content.addView(title);
    form.content.addView(minutes);
    form.setPrimary(
        "开始倒计时",
        () -> {
          int amount;
          try {
            amount = Integer.parseInt(minutes.getText().toString());
            if (amount < 1 || amount > 10080) throw new NumberFormatException();
          } catch (NumberFormatException error) {
            form.setError("请输入 1 至 10080 分钟。");
            return;
          }
          if (!LocalAgentReminders.notificationsEnabled(activity)) {
            notifications(form);
            return;
          }
          String label = title.getText().toString();
          long at = System.currentTimeMillis() + amount * 60_000L;
          work(
              form,
              () -> LocalAgentReminders.add(activity, label, at),
              entry -> {
                form.dismiss();
                new LocalAgentReminderUi(activity).open();
              });
        });
    form.setSecondary("取消", form::dismiss);
    form.show();
  }

  private void priceForm(DialogUi.Sheet parent) {
    priceForm(parent, "", "percent", "10", false);
  }

  void openPriceDraft(String url, String mode, String drop) {
    priceForm(null, url, mode, drop, false);
  }

  void openPriceDraft(String url, String mode, String drop, boolean strict) {
    priceForm(null, url, mode, drop, strict);
  }

  private void priceForm(
      DialogUi.Sheet parent,
      String proposedUrl,
      String proposedMode,
      String proposedDrop,
      boolean proposedStrict) {
    DialogUi.Sheet form =
        sheet(
            "新建降价提醒",
            "填写公开商品网址，先主动读取基准价；确认商品、币种和降幅后才启动后台检查。只支持页面提供唯一 Product/Offer 结构化报价，不执行网页脚本。");
    EditText url = activity.popupUi.field("公开商品 HTTPS 网址", proposedUrl, true),
        percent = activity.popupUi.field("下降值", proposedDrop, false),
        interval = activity.popupUi.field("检查间隔分钟（至少 15）", "60", false);
    percent.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    interval.setInputType(InputType.TYPE_CLASS_NUMBER);
    form.content.addView(url);
    android.widget.RadioGroup types = new android.widget.RadioGroup(activity);
    android.widget.RadioButton percentage = new android.widget.RadioButton(activity),
        amount = new android.widget.RadioButton(activity);
    percentage.setId(android.view.View.generateViewId());
    amount.setId(android.view.View.generateViewId());
    percentage.setText("按百分比下降");
    amount.setText("按金额下降（页面币种）");
    types.addView(percentage);
    types.addView(amount);
    types.check("amount".equals(proposedMode) ? amount.getId() : percentage.getId());
    form.content.addView(types);
    Runnable hint =
        () -> percent.setHint(amount.isChecked() ? "相对基准下降金额，例如 50" : "相对本次基准下降百分比（1 至 99）");
    hint.run();
    types.setOnCheckedChangeListener((group, id) -> hint.run());
    form.content.addView(percent);
    android.widget.CheckBox strict = new android.widget.CheckBox(activity);
    strict.setText("超过该降幅才提醒（不含刚好相等）");
    strict.setChecked(proposedStrict);
    form.content.addView(strict);
    form.content.addView(interval);
    form.setPrimary(
        "读取公开基准价",
        () -> {
          final String address;
          final String mode = amount.isChecked() ? "amount" : "percent";
          final boolean strictly = strict.isChecked();
          final String drop;
          final int every;
          try {
            address = PricePageReader.address(url.getText().toString()).toASCIIString();
            drop = percent.getText().toString().trim();
            every = Integer.parseInt(interval.getText().toString());
            if (!drop.matches("[0-9]{1,12}(?:\\.[0-9]{1,4})?")
                || new java.math.BigDecimal(drop).signum() <= 0
                || every < 15
                || every > 10080)
              throw new IllegalArgumentException("请输入正的下降金额或 1 至 99 的整数百分比；间隔为 15 至 10080 分钟。");
            if ("percent".equals(mode)
                && (!drop.matches("[0-9]{1,2}") || Integer.parseInt(drop) < 1))
              throw new IllegalArgumentException("百分比应为 1 至 99 的整数。");
          } catch (IllegalArgumentException error) {
            form.setError(error.getMessage());
            return;
          }
          work(
              form,
              () -> PricePageReader.read(address),
              price -> {
                if ("amount".equals(mode)
                    && new java.math.BigDecimal(drop).compareTo(price.amount) >= 0) {
                  form.setError("下降金额应小于本次基准价格。");
                  return;
                }
                if (parent == null
                    && "amount".equals(proposedMode)
                    && "amount".equals(mode)
                    && !"CNY".equals(price.currency)) {
                  form.setError("原句使用“元”，但页面报告 " + price.currency + "；未建立条件。请在小工具页面按实际币种重新填写。");
                  return;
                }
                long observed = System.currentTimeMillis();
                DialogUi.Sheet confirm =
                    sheet(
                        "启用此价格条件？",
                        "商品："
                            + price.name
                            + "\n来源："
                            + address
                            + "\n本次公开报价："
                            + price.display()
                            + "\n条件：相对这次基准下降"
                            + (strictly ? "超过 " : "至少 ")
                            + drop
                            + ("amount".equals(mode) ? " " + price.currency : "%")
                            + "\n间隔："
                            + every
                            + " 分钟（系统可能延迟）\n达到条件只通知一次并停止；不代表结算价，也不会购买。");
                confirm.setPrimary(
                    "确认启用后台检查",
                    () -> {
                      if (System.currentTimeMillis() - observed > 10 * 60_000L) {
                        confirm.setError("基准已超过 10 分钟，请返回重新读取。");
                        return;
                      }
                      if (!RoutineScheduler.notificationsEnabled(activity)) {
                        notifications(confirm);
                        return;
                      }
                      work(
                          confirm,
                          () -> {
                            RoutineStore.Entry entry =
                                RoutineScheduler.store(activity)
                                    .create(
                                        address,
                                        price,
                                        mode,
                                        drop,
                                        strictly,
                                        every,
                                        System.currentTimeMillis());
                            RoutineScheduler.sync(activity);
                            return entry;
                          },
                          entry -> {
                            confirm.dismiss();
                            form.dismiss();
                            if (parent != null) parent.dismiss();
                            detail(entry.id);
                          });
                    });
                confirm.setSecondary("取消", confirm::dismiss);
                confirm.show();
              });
        });
    form.setSecondary("取消", form::dismiss);
    form.show();
  }

  private void detail(String id) {
    DialogUi.Sheet page = sheet("价格条件", "正在读取本机条件…");
    page.setSecondary("关闭", page::dismiss);
    page.show();
    work(
        page,
        () -> RoutineScheduler.store(activity).get(id),
        entry -> {
          if (entry == null) {
            page.setError("这项条件已被删除。");
            return;
          }
          page.content.addView(activity.popupUi.label(describe(entry)));
          page.content.addView(
              activity.popupUi.actionLink(
                  entry.enabled ? "暂停检查" : "重新启用",
                  "仍使用已确认的原基准价",
                  () ->
                      work(
                          page,
                          () -> {
                            if (!entry.enabled && !RoutineScheduler.notificationsEnabled(activity))
                              throw new IllegalArgumentException("请先开启应用通知。");
                            return RoutineScheduler.setEnabled(activity, id, !entry.enabled);
                          },
                          updated -> {
                            page.dismiss();
                            detail(id);
                          })));
          if (entry.enabled)
            page.setPrimary(
                "立即检查一次",
                () ->
                    work(
                        page,
                        () ->
                            RoutineScheduler.check(
                                activity, entry, () -> !Thread.currentThread().isInterrupted()),
                        result -> {
                          page.dismiss();
                          detail(id);
                        }));
          page.content.addView(
              activity.popupUi.actionLink(
                  "删除此条件",
                  "停止后台检查，移除本机保存的网址和价格",
                  () -> {
                    DialogUi.Sheet confirm = sheet("删除价格条件？", entry.name);
                    confirm.setPrimary(
                        "删除条件",
                        () ->
                            work(
                                confirm,
                                () -> {
                                  return RoutineScheduler.remove(activity, id);
                                },
                                removed -> {
                                  confirm.dismiss();
                                  page.dismiss();
                                  open();
                                }));
                    confirm.setSecondary("保留", confirm::dismiss);
                    confirm.show();
                  }));
        });
  }

  static String describe(RoutineStore.Entry entry) {
    String checked =
        entry.checkedAt == 0
            ? "未检查"
            : DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(entry.checkedAt));
    return entry.name
        + "\n"
        + entry.url
        + "\n基准："
        + entry.currency
        + " "
        + entry.baseline
        + (entry.strict ? "\n低于 " : "\n达到 ")
        + entry.threshold()
        + (entry.strict ? " 时通知（不含相等；" : " 或更低时通知（")
        + entry.condition()
        + "）\n检查间隔："
        + entry.minutes
        + " 分钟\n状态："
        + (entry.enabled ? "已启用" : entry.alerted ? "已达到条件并停止" : "已暂停")
        + "\n最近检查："
        + checked
        + "\n最近成功报价："
        + (entry.lastPrice.isEmpty() ? "未获取" : entry.currency + " " + entry.lastPrice)
        + (entry.error.isEmpty() ? "" : "\n本次未获取：" + entry.error);
  }

  private void notifications(DialogUi.Sheet owner) {
    owner.setError("请先开启应用通知，然后回来确认。此时还没有创建任务。");
    owner.content.addView(
        activity.popupUi.actionLink(
            "打开通知设置",
            null,
            () ->
                activity.startActivity(
                    new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()))));
  }

  private DialogUi.Sheet sheet(String title, String description) {
    DialogUi.Sheet sheet = activity.popupUi.create("定时与价格提醒", title, description);
    sheets.add(sheet);
    return sheet;
  }

  void close() {
    generation++;
    for (DialogUi.Sheet sheet : new ArrayList<>(sheets)) sheet.dismiss();
    sheets.clear();
  }

  private <T> void work(DialogUi.Sheet owner, Callable<T> action, Consumer<T> done) {
    long ticket = generation;
    owner.setBusy(true, "处理中…");
    new Thread(
            () -> {
              T value = null;
              String error = null;
              try {
                value = action.call();
              } catch (Exception e) {
                error = e.getMessage() == null ? "无法完成检查。" : e.getMessage();
              }
              final T result = value;
              final String failure = error;
              activity.runOnUiThread(
                  () -> {
                    if (ticket != generation || !owner.dialog.isShowing()) return;
                    owner.setBusy(false, null);
                    if (failure != null) owner.setError(failure);
                    else done.accept(result);
                  });
            },
            "local-routine-ui")
        .start();
  }
}
