package local.ai.anywhere;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.UUID;
import org.json.JSONObject;

/** Fixed, signature-pinned same-profile Binder reader. No token, URL or task mutation interface. */
final class MikaLocalRead implements MikaTaskApi.ReadOnly {
    static final String PACKAGE = "com.wangzan101.mika.dev";
    static final String AUTHORITY = PACKAGE + ".localread";
    static final String ACTIVITY = "com.wangzan101.mika.localread.LocalReadAuthorizationActivity";
    static final String ACTION = "com.wangzan101.mika.action.AUTHORIZE_LOCAL_READ";
    static final String CERT = "E7AB4060F0201A4ACCC5A6AD51E07A1635600A609E3F1C5D011FA0EEBC296935";
    private final Context context;

    MikaLocalRead(Context context) { this.context = context.getApplicationContext(); }

    Intent authorization(String nonce) throws IOException {
        if (!validNonce(nonce)) throw new IllegalArgumentException("无效授权请求");
        verify();
        ComponentName component = new ComponentName(PACKAGE, ACTIVITY);
        try {
            ActivityInfo info = context.getPackageManager().getActivityInfo(component, 0);
            if (!info.enabled || !info.exported || !PACKAGE.equals(info.packageName) || !ACTIVITY.equals(info.name))
                throw new ReadException("unavailable");
        } catch (PackageManager.NameNotFoundException missing) { throw new ReadException("upgrade_required"); }
        return new Intent(ACTION).setComponent(component).putExtra("nonce", nonce);
    }

    void verify() throws IOException {
        PackageManager packages = context.getPackageManager();
        try {
            PackageInfo info = packages.getPackageInfo(PACKAGE,
                    Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
            Signature[] signatures = Build.VERSION.SDK_INT >= 28
                    ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners()) : info.signatures;
            if (signatures == null || signatures.length != 1 || !trusted(info.packageName, digest(signatures[0].toByteArray()))
                    || info.applicationInfo == null || !info.applicationInfo.enabled
                    || info.applicationInfo.uid / 100000 != android.os.Process.myUid() / 100000)
                throw new ReadException("identity");
            ProviderInfo provider = packages.resolveContentProvider(AUTHORITY, 0);
            if (provider == null) throw new ReadException("upgrade_required");
            if (!provider.enabled || !provider.exported || !PACKAGE.equals(provider.packageName)
                    || !AUTHORITY.equals(provider.authority) || provider.applicationInfo == null
                    || provider.applicationInfo.uid != info.applicationInfo.uid) throw new ReadException("identity");
        } catch (PackageManager.NameNotFoundException missing) { throw new ReadException("not_installed"); }
        catch (SecurityException denied) { throw new ReadException("identity"); }
    }

    public String metadata() throws IOException { return localMetadata(call("metadata", null)); }
    public String history(int limit) throws IOException {
        if (limit < 1 || limit > 50) throw new IllegalArgumentException("任务条数应为 1–50");
        return call("list", Integer.toString(limit));
    }
    public String historyStatus(String id) throws IOException { return call("get", MikaTaskApi.historyId(id)); }

    private String call(String method, String argument) throws IOException {
        verify();
        final Bundle result;
        try { result = context.getContentResolver().call(Uri.parse("content://" + AUTHORITY), method, argument, null); }
        catch (SecurityException denied) { throw new ReadException("access_denied"); }
        catch (RuntimeException unavailable) { throw new ReadException("unavailable"); }
        if (result == null || !(result.get("ok") instanceof Boolean) || !(result.get("status") instanceof Integer)
                || !(result.get("json") instanceof String)) throw new ReadException("invalid_response");
        return decode(result.getBoolean("ok"), result.getInt("status"), result.getString("json"));
    }

    static String decode(boolean ok, int status, String json) throws IOException {
        if (json == null || json.length() > 262144) throw new ReadException("invalid_response");
        try {
            JSONObject parsed = new JSONObject(json);
            if (ok && status >= 200 && status < 300) return json;
            JSONObject error = parsed.optJSONObject("error");
            throw new ReadException(error == null ? "invalid_response" : error.optString("code"));
        } catch (org.json.JSONException invalid) { throw new ReadException("invalid_response"); }
    }

    static String localMetadata(String json) throws IOException {
        try {
            JSONObject value = new JSONObject(json);
            org.json.JSONArray capabilities = value.optJSONArray("capabilities");
            if (value.optInt("api_version", -1) != 1 || !"local_read_only".equals(value.optString("access"))
                    || capabilities == null || capabilities.length() != 1 || !"tasks_read".equals(capabilities.optString(0)))
                throw new ReadException("invalid_response");
            return json;
        } catch (org.json.JSONException invalid) { throw new ReadException("invalid_response"); }
    }

    static boolean trusted(String packageName, String cert) { return PACKAGE.equals(packageName) && CERT.equalsIgnoreCase(cert); }
    static boolean validGrant(String expected, String received, int version, String authority, boolean granted) {
        return validNonce(expected) && expected.equals(received) && version == 1 && AUTHORITY.equals(authority) && granted;
    }
    private static boolean validNonce(String value) {
        if (value == null) return false;
        try { return UUID.fromString(value).toString().equals(value); } catch (IllegalArgumentException invalid) { return false; }
    }
    private static String digest(byte[] value) throws IOException {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value); StringBuilder result = new StringBuilder();
            for (byte b : bytes) result.append(String.format(java.util.Locale.ROOT, "%02X", b & 255));
            return result.toString();
        } catch (java.security.GeneralSecurityException unavailable) { throw new ReadException("identity"); }
    }

    static final class ReadException extends IOException {
        ReadException(String code) { super(message(code) + " 没有切换到令牌连接，也没有提交或修改任务。"); }
        private static String message(String code) {
            switch (code) {
                case "locked": return "请先解锁手机，再读取 Mika 本机任务。";
                case "not_authorized": case "access_denied": return "Mika 本机读取未获授权或已被撤销，请重新授权。";
                case "not_installed": return "未安装受支持的 Mika Dev。";
                case "upgrade_required": return "当前 Mika Dev 未提供本机读取接口，请更新 Mika Dev。";
                case "identity": return "Mika Dev 的包名、签名或资料不匹配，已拒绝连接。";
                case "not_found": return "Mika 未找到所选任务。";
                case "invalid_argument": return "Mika 拒绝了本机读取参数。";
                case "too_large": return "Mika 返回内容过大，未读取结果。";
                case "invalid_response": return "Mika 本机读取响应无效。";
                default: return "Mika 本机读取暂不可用，请稍后重试。";
            }
        }
    }
}
