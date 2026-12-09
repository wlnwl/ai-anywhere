package local.ai.anywhere.wechatfixture;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;

/** A synthetic receipt channel; no messaging implementation or network permission exists. */
public final class FixtureProvider extends ContentProvider {
  static SharedPreferences state(Context context) {
    return context.getSharedPreferences("synthetic", 0);
  }

  static void guard() {
    if (!(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")))
      throw new SecurityException("Dedicated emulator fixture only");
  }

  @Override
  public boolean onCreate() {
    guard();
    return true;
  }

  @Override
  public synchronized Bundle call(String method, String nonce, Bundle extras) {
    guard();
    if (getContext()
            .getPackageManager()
            .checkSignatures(Binder.getCallingUid(), getContext().getApplicationInfo().uid)
        != PackageManager.SIGNATURE_MATCH)
      throw new SecurityException("Same signed QA caller only");
    if (nonce == null || !nonce.matches("[a-f0-9]{32}"))
      throw new IllegalArgumentException("Fixture nonce required");
    SharedPreferences state = state(getContext());
    if ("begin".equals(method)) {
      if (extras == null) throw new IllegalArgumentException("Scenario required");
      String scenario = extras.getString("scenario", "");
      if (!java.util.Arrays.asList(
              "positive",
              "ambiguous",
              "disabled_duplicate",
              "unrecognized",
              "missing",
              "group",
              "draft",
              "wrong_title",
              "unconfirmed",
              "truncated")
          .contains(scenario)) throw new IllegalArgumentException("Unknown synthetic scenario");
      commit(
          state
              .edit()
              .clear()
              .putString("nonce", nonce)
              .putString("scenario", scenario)
              .putString("recipient", extras.getString("recipient", "隔离联系人甲")));
    } else {
      if (!nonce.equals(state.getString("nonce", "")))
        throw new SecurityException("Inactive fixture nonce");
      if ("clear".equals(method)) commit(state.edit().clear());
      else if (!"status".equals(method))
        throw new IllegalArgumentException("Unknown fixture method");
    }
    Bundle result = new Bundle();
    for (String key : new String[] {"scenario", "recipient", "query", "typed", "sent_text", "page"})
      result.putString(key, state.getString(key, ""));
    for (String key :
        new String[] {"launches", "search_clicks", "contact_clicks", "send_clicks", "decoy_clicks"})
      result.putInt(key, state.getInt(key, 0));
    result.putBoolean("synthetic", true);
    result.putString("package", getContext().getPackageName());
    return result;
  }

  static void increment(Context context, String key) {
    SharedPreferences s = state(context);
    commit(s.edit().putInt(key, s.getInt(key, 0) + 1));
  }

  static void commit(SharedPreferences.Editor edit) {
    if (!edit.commit()) throw new IllegalStateException("Synthetic observation write failed");
  }

  @Override
  public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
    throw new UnsupportedOperationException();
  }

  @Override
  public String getType(Uri u) {
    return null;
  }

  @Override
  public Uri insert(Uri u, ContentValues v) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int delete(Uri u, String s, String[] a) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int update(Uri u, ContentValues v, String s, String[] a) {
    throw new UnsupportedOperationException();
  }
}
