package com.wangzan101.mika.localread.fixture;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.Bundle;

import com.wangzan101.mika.core.agent.TaskState;
import com.wangzan101.mika.core.remote.RemoteTask;
import com.wangzan101.mika.task.RemoteTaskReceipts;
import com.wangzan101.mika.task.RemoteTaskRecord;

import java.io.File;
import java.util.Collections;

/** Separate signed test APK. No task submission, model, shell, network or production hooks. */
public final class LocalReadHistoryFixture extends Instrumentation {
    public static final String ID = "34aa7234-6270-4a11-b33e-c01bac8a19f4";
    public static final String CONVERSATION = "mcp-" + ID;
    public static final String GOAL = "QA 本机只读历史：合成完成任务 34aa7234";
    public static final String ANSWER = "QA 合成答复：这是一条由隔离测试写入的已完成记录；没有执行手机操作、Shell 或模型。标记 LOCAL_READ_FIXTURE_34AA7234。";
    private static final String NOTE = "隔离验收合成记录，未执行任务。";
    private static final String UNCONFIRMED = "未执行任何实际任务";
    private static final String DATABASE = "remote-tasks.db";
    private String mode;
    private int checks;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        mode = args == null ? null : args.getString("mode");
        start();
    }

    // This seed/cleanup process must not start Mika's helper, recovery, triggers or other startup work.
    // The later AIA verification starts Mika normally and exercises the real ContentProvider.
    @Override public void callApplicationOnCreate(Application application) { }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context target = getTargetContext();
            require("com.wangzan101.mika.dev".equals(target.getPackageName()), "unexpected target");
            require((target.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0, "Dev target required");
            require("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE), "isolated emulator only");
            KeyguardManager keyguard = (KeyguardManager) target.getSystemService(Context.KEYGUARD_SERVICE);
            require(keyguard != null && !keyguard.isDeviceLocked() && !keyguard.isKeyguardLocked(), "emulator must be unlocked");
            require("seed".equals(mode) || "verify".equals(mode) || "cleanup".equals(mode), "mode must be seed, verify or cleanup");
            File path = target.getDatabasePath(DATABASE);
            // RemoteTaskReceipts has startup recovery/pruning. Refuse any other receipt BEFORE opening it.
            if (path.exists()) {
                try (SQLiteDatabase before = SQLiteDatabase.openDatabase(path.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
                    require(otherRows(before) == 0, "fixture requires an otherwise empty remote task store");
                    try (Cursor row = before.rawQuery("SELECT conversation,goal,started,result FROM receipts WHERE id=?", new String[] {ID})) {
                        if (row.moveToFirst()) {
                            require(!row.isNull(3), "existing receipt is not a completed fixture");
                            owned(new RemoteTask(ID, row.getString(0), row.getString(1), row.getLong(2),
                                    RemoteTaskRecord.INSTANCE.decode(row.getString(3)), Collections.emptyList()));
                        }
                    }
                }
            } else if (!"seed".equals(mode)) {
                require("cleanup".equals(mode), "seed record is missing");
                result.putBoolean("absent", true);
                success(result);
                return;
            }
            try (RemoteTaskReceipts store = new RemoteTaskReceipts(target, DATABASE,
                    System::currentTimeMillis, RemoteTaskReceipts.KEEP)) {
                SQLiteDatabase db = store.getWritableDatabase();
                db.beginTransaction();
                try {
                    require(otherRows(db) == 0, "unexpected task appeared");
                    RemoteTask existing = store.find(ID, null, null);
                    if ("seed".equals(mode) && existing == null) {
                        RemoteTask task = new RemoteTask(ID, CONVERSATION, GOAL, System.currentTimeMillis(), null, Collections.emptyList());
                        store.insert(task, true);
                        TaskState.Succeeded state = new TaskState.Succeeded(ANSWER, false, NOTE,
                                Collections.emptyList(), Collections.singletonList(UNCONFIRMED), true);
                        require(store.finish(ID, state, Collections.emptyList(), true), "terminal receipt was not saved");
                        existing = store.find(ID, null, null);
                    }
                    if (existing != null) {
                        owned(existing);
                        require(store.recent(50).size() == 1, "expected exactly one fixture receipt");
                    } else require("cleanup".equals(mode), "fixture receipt is missing");
                    if ("cleanup".equals(mode) && existing != null) {
                        // Normal deletion first removes the public receipt. Remove only its exact tombstone.
                        store.forget(CONVERSATION);
                        require(db.delete("receipts", "id=? AND conversation IS NULL AND goal IS NULL AND result IS NULL",
                                new String[] {ID}) == 1, "own tombstone was not deleted");
                        require(store.find(ID, null, null) == null && store.recent(50).isEmpty(), "cleanup incomplete");
                    }
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
            }
            if (!"cleanup".equals(mode)) {
                // Reopen through the same production codec to prove this is durable, not only live state.
                try (RemoteTaskReceipts reopened = new RemoteTaskReceipts(target, DATABASE,
                        System::currentTimeMillis, RemoteTaskReceipts.KEEP)) {
                    owned(reopened.find(ID, null, null));
                    require(reopened.recent(50).size() == 1, "reopened list does not contain fixture");
                }
            }
            success(result);
        } catch (Throwable error) {
            result.putString("error", error.getClass().getSimpleName() + ": " + error.getMessage());
            result.putInt("checks", checks);
            result.putString("mode", mode);
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private long otherRows(SQLiteDatabase db) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM receipts WHERE id<>?", new String[] {ID})) {
            require(cursor.moveToFirst(), "receipt count unavailable");
            return cursor.getLong(0);
        }
    }

    private void owned(RemoteTask task) {
        require(task != null, "missing fixture");
        require(ID.equals(task.getId()) && CONVERSATION.equals(task.getConversation()) && GOAL.equals(task.getGoal()), "fixture ownership mismatch");
        require(task.getState() instanceof TaskState.Succeeded, "fixture is not terminal success");
        TaskState.Succeeded state = (TaskState.Succeeded) task.getState();
        require(ANSWER.equals(state.getAnswer()) && !state.getVerified() && state.getReviewed()
                && NOTE.equals(state.getNote()) && Collections.singletonList(UNCONFIRMED).equals(state.getUnconfirmed()), "fixture answer mismatch");
        require(task.getSteers().isEmpty() && state.getSources().isEmpty(), "unexpected fixture data");
    }

    private void require(boolean condition, String message) {
        checks++;
        if (!condition) throw new IllegalStateException(message);
    }

    private void success(Bundle result) {
        result.putBoolean("completed", true);
        result.putInt("checks", checks);
        result.putString("mode", mode);
        result.putString("taskId", ID);
        result.putString("conversation", CONVERSATION);
        result.putString("goal", GOAL);
        result.putString("answer", ANSWER);
        finish(Activity.RESULT_OK, result);
    }
}
