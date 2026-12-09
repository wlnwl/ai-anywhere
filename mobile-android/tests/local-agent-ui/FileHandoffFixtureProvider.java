package local.ai.anywhere.qa;

import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;

/** Separate-UID observations of synthetic file grants; no network or sending behavior. */
public final class FileHandoffFixtureProvider extends ContentProvider {
  static final String PACKAGE = HandoffFixtureProvider.PACKAGE;
  static final String MIME = "application/octet-stream";
  static final String ALTERNATE = "local.ai.anywhere.qa.AlternateFile";
  static final Uri URI = Uri.parse("content://local.ai.anywhere.qa.file-handoff");

  static byte[] payload() {
    byte[] bytes = new byte[8192];
    for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) ((i * 73 + 19) & 255);
    return bytes;
  }

  static String digest(byte[] bytes) throws Exception {
    StringBuilder value = new StringBuilder();
    for (byte part : MessageDigest.getInstance("SHA-256").digest(bytes))
      value.append(String.format(java.util.Locale.ROOT, "%02x", part & 255));
    return value.toString();
  }

  private static SharedPreferences prefs(Context context) {
    return context.getSharedPreferences("file-handoff-fixture", Context.MODE_PRIVATE);
  }

  @Override
  public boolean onCreate() {
    return true;
  }

  @Override
  public synchronized Bundle call(String method, String nonce, Bundle extras) {
    guard();
    Context context = getContext();
    if (context.getPackageManager().checkSignatures(Binder.getCallingUid(), Process.myUid())
        != PackageManager.SIGNATURE_MATCH) throw new SecurityException("Signed QA caller required");
    if (nonce == null || !nonce.matches("[a-f0-9]{32}"))
      throw new IllegalArgumentException("Fixture nonce required");
    SharedPreferences state = prefs(context);
    if ("begin".equals(method)) {
      if (!state.getAll().isEmpty())
        throw new IllegalStateException("Previous file fixture must be cleared");
      if (!state.edit().putString("nonce", nonce).commit())
        throw new IllegalStateException("Fixture save failed");
    } else {
      if (!nonce.equals(state.getString("nonce", "")))
        throw new SecurityException("Inactive fixture");
      if ("probe".equals(method)) {
        Uri uri = Uri.parse(extras.getString("uri", ""));
        long identity = Binder.clearCallingIdentity();
        try {
          return read(context, uri);
        } finally {
          Binder.restoreCallingIdentity(identity);
        }
      } else if ("clear".equals(method)) {
        restore(context, state);
        if (!state.edit().clear().commit())
          throw new IllegalStateException("Fixture cleanup failed");
      } else if ("enable_alias".equals(method)) {
        ComponentName alias = new ComponentName(PACKAGE, ALTERNATE);
        int original = context.getPackageManager().getComponentEnabledSetting(alias);
        if (!state.contains("original_alias")
            && !state.edit().putInt("original_alias", original).commit())
          throw new IllegalStateException("Cannot remember alias state");
        context
            .getPackageManager()
            .setComponentEnabledSetting(
                alias,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP);
      } else if ("restore_alias".equals(method)) restore(context, state);
      else if (!"status".equals(method))
        throw new IllegalArgumentException("Unknown fixture method");
    }
    Bundle result = new Bundle();
    for (String key :
        new String[] {
          "action", "type", "component", "user", "stream", "data", "clip", "sha256", "read_error"
        }) result.putString(key, state.getString(key, ""));
    for (String key : new String[] {"count", "flags", "clip_count", "bytes"})
      result.putInt(key, state.getInt(key, 0));
    result.putBoolean("readable", state.getBoolean("readable", false));
    result.putBoolean("foreground", state.getBoolean("foreground", false));
    result.putInt("uid", Process.myUid());
    result.putInt(
        "alias_state",
        context
            .getPackageManager()
            .getComponentEnabledSetting(new ComponentName(PACKAGE, ALTERNATE)));
    return result;
  }

  private static void restore(Context context, SharedPreferences state) {
    if (!state.contains("original_alias")) return;
    context
        .getPackageManager()
        .setComponentEnabledSetting(
            new ComponentName(PACKAGE, ALTERNATE),
            state.getInt("original_alias", PackageManager.COMPONENT_ENABLED_STATE_DEFAULT),
            PackageManager.DONT_KILL_APP);
    if (!state.edit().remove("original_alias").commit())
      throw new IllegalStateException("Alias cleanup failed");
  }

  static void record(Context context, Intent intent) {
    guard();
    SharedPreferences state = prefs(context);
    if (state.getString("nonce", "").isEmpty())
      throw new SecurityException("No active file fixture");
    if (!Intent.ACTION_SEND.equals(intent.getAction())
        && !Intent.ACTION_VIEW.equals(intent.getAction()))
      throw new SecurityException("Only file handoff actions");
    Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
    Uri uri = Intent.ACTION_VIEW.equals(intent.getAction()) ? intent.getData() : stream;
    Bundle observation = read(context, uri);
    Uri clip =
        intent.getClipData() == null || intent.getClipData().getItemCount() == 0
            ? null
            : intent.getClipData().getItemAt(0).getUri();
    if (!state
        .edit()
        .putInt("count", state.getInt("count", 0) + 1)
        .putString("action", intent.getAction())
        .putString("type", intent.getType())
        .putString("component", intent.getComponent().flattenToString())
        .putString("user", Process.myUserHandle().toString())
        .putInt("flags", intent.getFlags())
        .putInt(
            "clip_count", intent.getClipData() == null ? 0 : intent.getClipData().getItemCount())
        .putString("stream", stream == null ? "" : stream.toString())
        .putString("data", intent.getDataString() == null ? "" : intent.getDataString())
        .putString("clip", clip == null ? "" : clip.toString())
        .putBoolean("readable", observation.getBoolean("readable"))
        .putInt("bytes", observation.getInt("bytes"))
        .putString("sha256", observation.getString("sha256", ""))
        .putString("read_error", observation.getString("read_error", ""))
        .commit()) throw new IllegalStateException("File receipt not saved");
  }

  private static Bundle read(Context context, Uri uri) {
    if (uri == null
        || !"content".equals(uri.getScheme())
        || !("media".equals(uri.getAuthority())
            || "com.android.providers.downloads.documents".equals(uri.getAuthority())
            || "com.android.providers.media.documents".equals(uri.getAuthority())))
      throw new SecurityException("Only this isolated MediaStore/SAF fixture source is accepted");
    Bundle result = new Bundle();
    try (InputStream input = context.getContentResolver().openInputStream(uri)) {
      if (input == null) throw new IllegalStateException("No stream");
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      byte[] buffer = new byte[2048];
      for (int length; (length = input.read(buffer)) != -1; ) {
        if (output.size() + length > 65536)
          throw new IllegalStateException("Fixture read limit exceeded");
        output.write(buffer, 0, length);
      }
      result.putBoolean("readable", true);
      result.putInt("bytes", output.size());
      result.putString("sha256", digest(output.toByteArray()));
    } catch (Exception error) {
      result.putBoolean("readable", false);
      result.putString("read_error", error.getClass().getSimpleName());
    }
    return result;
  }

  static void foreground(Context context, boolean active) {
    SharedPreferences state = prefs(context);
    if (!state.getString("nonce", "").isEmpty())
      state.edit().putBoolean("foreground", active).commit();
  }

  private static void guard() {
    if (!(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")))
      throw new SecurityException("Isolated AVD only");
  }

  @Override
  public Cursor query(Uri uri, String[] columns, String where, String[] args, String sort) {
    throw new UnsupportedOperationException();
  }

  @Override
  public String getType(Uri uri) {
    return null;
  }

  @Override
  public Uri insert(Uri uri, ContentValues values) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int delete(Uri uri, String where, String[] args) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int update(Uri uri, ContentValues values, String where, String[] args) {
    throw new UnsupportedOperationException();
  }
}
