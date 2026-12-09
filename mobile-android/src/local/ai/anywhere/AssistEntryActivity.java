package local.ai.anywhere;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.EditText;

/** Public system ASSIST / PROCESS_TEXT entry. External text is always previewed, never executed. */
public final class AssistEntryActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        AppPalette palette = AppPalette.read(this);
        FrostedSurface.applyActivityTheme(this, palette);
        super.onCreate(state);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (keyguard == null || keyguard.isDeviceLocked() || keyguard.isKeyguardLocked()) { finish(); return; }
        if (Intent.ACTION_ASSIST.equals(getIntent().getAction()) && AssistVoiceService.showAssistant()) { finish(); return; }
        DialogUi ui = new DialogUi(this, palette);
        DialogUi.Sheet sheet = ui.create("", "预览助理文字", "仅使用系统选中的文字。核对来源和内容后加入手机 Agent 草稿，不会自动发送。");
        CharSequence selected = Intent.ACTION_PROCESS_TEXT.equals(getIntent().getAction()) ? getIntent().getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) : null;
        if(selected!=null && LocalCodePreview.show(this,selected.toString(),this::finish))return;
        EditText source = ui.field("群聊或资料名称", "", false);
        EditText body = ui.field("选中的文字", selected == null ? "" : selected.toString(), true);
        body.setMaxLines(12); sheet.content.addView(source); sheet.content.addView(body);
        sheet.setPrimary("加入手机 Agent 草稿", () -> {
            if (keyguard.isDeviceLocked() || keyguard.isKeyguardLocked()) { finish(); return; }
            try {
                String value = AssistTextPolicy.reference(source.getText().toString(), body.getText().toString());
                startActivity(new Intent(this, MainActivity.class).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value)); finish();
            } catch (IllegalArgumentException invalid) { sheet.setError(invalid.getMessage()); }
        });
        sheet.setSecondary("取消", this::finish); sheet.dialog.setOnDismissListener(ignored -> finish()); sheet.show();
    }
}
