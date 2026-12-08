package local.ai.anywhere.qa;

import android.content.Context;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import org.json.JSONArray;
import org.json.JSONObject;

/** Serves one Chat Completions request at a time on a test-owned, pinned TLS socket. */
final class ChatModelFixture {
    interface Responder { JSONObject reply(JSONObject request) throws Exception; }

    static SSLContext tls(Context qaContext) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        char[] password = "fixture-only".toCharArray();
        try (InputStream in = qaContext.getAssets().open("loopback-test.p12")) { store.load(in, password); }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, password);
        X509Certificate fixture = (X509Certificate) store.getCertificate("fixture");
        X509TrustManager pinned = new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException { throw new CertificateException(); }
            public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                if (chain.length != 1 || !fixture.equals(chain[0])) throw new CertificateException("Unexpected test server certificate");
            }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[]{fixture}; }
        };
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), new TrustManager[]{pinned}, null);
        return context;
    }

    static void exchange(ServerSocket server, String testKey, Responder responder) throws Exception {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(10000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            if (!"POST /v1/chat/completions HTTP/1.1".equals(line(in))) throw new IOException("Wrong request path");
            int length = -1;
            boolean authorized = false;
            for (String header; !(header = line(in)).isEmpty();) {
                String[] pair = header.split(":", 2);
                if (pair.length != 2) throw new IOException("Malformed test request header");
                if ("Content-Length".equalsIgnoreCase(pair[0])) length = Integer.parseInt(pair[1].trim());
                if ("Authorization".equalsIgnoreCase(pair[0])) authorized = ("Bearer " + testKey).equals(pair[1].trim());
            }
            if (!authorized || length <= 0 || length > 240000) throw new IOException("Unexpected request credentials or size");
            byte[] body = new byte[length];
            new DataInputStream(in).readFully(body);
            JSONObject message = responder.reply(new JSONObject(new String(body, StandardCharsets.UTF_8)));
            JSONObject choice = new JSONObject().put("message", message).put("finish_reason", message.has("tool_calls") ? "tool_calls" : "stop");
            byte[] response = new JSONObject().put("choices", new JSONArray().put(choice)).toString().getBytes(StandardCharsets.UTF_8);
            OutputStream out = socket.getOutputStream();
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + response.length
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(response);
            out.flush();
        }
    }

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (;;) {
            int next = input.read();
            if (next < 0) throw new EOFException();
            if (next == '\n') return out.toString("US-ASCII");
            if (next != '\r') out.write(next);
            if (out.size() > 8192) throw new IOException("Oversized test header");
        }
    }
}
