package local.ai.anywhere;

import org.json.JSONObject;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.io.FileOutputStream;
import java.net.URL;
import java.security.MessageDigest;
import javax.net.ssl.HttpsURLConnection;

/** Only a verified, privately staged download reaches the Android document picker. */
final class DeliveryTransfer {
    static final long LIMIT = 128L * 1024 * 1024;

    static URL location(String origin, String projectId, JSONObject file, String grantUrl) throws IOException {
        String expected = "/api/room-attachments/" + projectId;
        String id = file.optString("id");
        if (!projectId.matches("[\\w-]{1,128}") || !projectId.equals(file.optString("projectId")) ||
                !id.matches("[\\w-]{1,128}") || !expected.equals(grantUrl)) throw new IOException("invalid project");
        URL relay = new URL(origin);
        if (!"https".equals(relay.getProtocol()) || relay.getHost().isEmpty() || relay.getUserInfo() != null ||
                !relay.getPath().isEmpty() || relay.getQuery() != null || relay.getRef() != null) throw new IOException("invalid relay");
        return new URL(relay, expected + "/" + id);
    }

    static void download(String origin, String projectId, JSONObject file, JSONObject grant, File output) throws Exception {
        HttpsURLConnection request = (HttpsURLConnection) location(origin, projectId, file, grant.optString("url")).openConnection();
        try {
            request.setConnectTimeout(15000);
            request.setReadTimeout(30000);
            request.setInstanceFollowRedirects(false);
            request.setUseCaches(false);
            request.setRequestProperty("Accept-Encoding", "identity");
            request.setRequestProperty("Authorization", "Bearer " + grant.getString("token"));
            if (request.getResponseCode() != 200) throw new IOException("file unavailable");
            try (InputStream in = request.getInputStream(); OutputStream out = new FileOutputStream(output)) {
                copy(in, out, file.optLong("size", -1), file.getString("sha256"));
            }
        } finally { request.disconnect(); }
    }

    static void copy(InputStream in, OutputStream out, long size, String sha256) throws Exception {
        if (size < 0 || size > LIMIT) throw new IOException("invalid size");
        MessageDigest md = sha256 == null ? null : MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[65536];
        long count = 0;
        int length;
        while ((length = in.read(buffer)) != -1) {
            count += length;
            if (count > size || Thread.currentThread().isInterrupted()) throw new IOException("interrupted");
            if (md != null) md.update(buffer, 0, length);
            out.write(buffer, 0, length);
        }
        if (count != size || md != null && !hex(md.digest()).equalsIgnoreCase(sha256)) throw new IOException("verification failed");
    }

    static String hex(byte[] digest) {
        StringBuilder text = new StringBuilder(digest.length * 2);
        for (byte value : digest) text.append(Integer.toHexString(256 + (value & 255)).substring(1));
        return text.toString();
    }
}
