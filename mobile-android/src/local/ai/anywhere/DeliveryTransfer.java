package local.ai.anywhere;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.io.FileOutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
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

    // Never use the server's filename on disk, or reuse one account's partial file for another.
    static File partial(File cache, String origin, String account, String projectId, JSONObject file) throws Exception {
        String key = origin + "\n" + account + "\n" + projectId + "\n" + file.getString("id") + "\n" + file.getString("sha256");
        String digest = hex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        return new File(cache, "delivery-" + digest + ".part");
    }

    static void download(String origin, String projectId, JSONObject file, JSONObject grant, File output) throws Exception {
        String sha = file.getString("sha256");
        long size = file.getLong("size");
        if (size <= 0 || size > LIMIT || !sha.matches("[a-fA-F0-9]{64}")) throw new IOException("invalid metadata");
        long offset = output.length();
        if (offset >= size) { output.delete(); offset = 0; }
        URL url = location(origin, projectId, file, grant.optString("url"));
        HttpsURLConnection request = (HttpsURLConnection) url.openConnection();
        try {
            request.setConnectTimeout(15000);
            request.setReadTimeout(30000);
            request.setInstanceFollowRedirects(false);
            request.setUseCaches(false);
            request.setRequestProperty("Accept-Encoding", "identity");
            request.setRequestProperty("Authorization", "Bearer " + grant.getString("token"));
            if (offset > 0) request.setRequestProperty("Range", "bytes=" + offset + "-");
            int status = request.getResponseCode();
            if (status == 416) output.delete();
            if (status != 200 && status != 206) throw new IOException("file unavailable");
            try (InputStream in = request.getInputStream()) {
                receive(in, output, status, request.getHeaderField("Content-Range"), offset, size, sha);
            }
        } finally { request.disconnect(); }
    }

    static void receive(InputStream in, File output, int status, String range, long offset, long size, String sha) throws Exception {
        // An older relay may ignore Range and send the full body. Never append a 200 response.
        boolean resume = status == 206;
        if (resume && (offset <= 0 || offset >= size || output.length() != offset ||
                !("bytes " + offset + "-" + (size - 1) + "/" + size).equals(range))) {
            output.delete();
            throw new IOException("invalid range");
        }
        if (!resume && status != 200) throw new IOException("file unavailable");
        if (Thread.currentThread().isInterrupted()) throw new IOException("interrupted");
        try (OutputStream out = new FileOutputStream(output, resume)) {
            copy(in, out, size - (resume ? offset : 0), null);
        }
        // Verify the entire file including bytes saved before the network interruption.
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream saved = new FileInputStream(output)) {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = saved.read(buffer)) != -1) md.update(buffer, 0, n);
        }
        if (output.length() != size || !hex(md.digest()).equalsIgnoreCase(sha)) {
            output.delete();
            throw new IOException("verification failed");
        }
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
