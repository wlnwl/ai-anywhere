package local.ai.anywhere;

/** Local revocation of model-recipient permissions; does not change Mika's own pairing. */
final class MikaTaskConsentUi {
    private final MainActivity activity;
    MikaTaskConsentUi(MainActivity activity) { this.activity = activity; }
    void open() {
        DialogUi.Sheet sheet = activity.popupUi.create("Mika · 模型资料授权", "管理发送给模型的授权",
                "仅在你明确查询 Mika 任务时允许相应模型接收当轮结果。更换模型配置、协议、地址或模型名称需重新授权。撤销后再次查询会重新询问，不影响 Mika 的本机连接。");
        MikaTaskConsent consent = new MikaTaskConsent(activity);
        try {
            java.util.List<MikaTaskConsent.Grant> grants = consent.list();
            if (grants.isEmpty()) sheet.content.addView(activity.popupUi.label("尚未记住任何模型授权。"));
            for (MikaTaskConsent.Grant grant : grants) {
                sheet.content.addView(activity.popupUi.label(grant.label + "\n" + grant.provider + " · " + grant.model + "\n" + grant.endpoint));
                sheet.content.addView(activity.popupUi.actionLink("撤销", "撤销此模型接收 Mika 任务资料的持久授权", () -> {
                    try { consent.revoke(grant.id); sheet.dismiss(); open(); }
                    catch (java.io.IOException error) { sheet.setError(error.getMessage()); }
                }));
            }
        } catch (java.io.IOException error) { sheet.setError(error.getMessage()); }
        sheet.setPrimary("关闭", sheet::dismiss);
        sheet.show();
    }
}
