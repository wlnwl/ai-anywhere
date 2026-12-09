package local.ai.anywhere;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Gives the launcher's static shortcut its own task so it cannot clear an ongoing chat. */
public final class PhoneAgentShortcut extends Activity {
    static final String OPEN = "local.ai.anywhere.OPEN_PHONE_AGENT";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (OPEN.equals(getIntent().getAction())) {
            startActivity(new Intent(this, MainActivity.class).setAction(OPEN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
        finish();
    }
}
