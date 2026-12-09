package local.ai.anywhere;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

/** Real TLS loopback transport. read(url)'s production public-address gate is never disabled. */
public final class PricePageTlsTest {
  private static int checks;

  public static void main(String[] args) throws Exception {
    KeyStore keys = KeyStore.getInstance("PKCS12");
    try (InputStream in = new FileInputStream(args[0])) {
      keys.load(in, "fixture-only".toCharArray());
    }
    KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    km.init(keys, "fixture-only".toCharArray());
    TrustManagerFactory tm =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    tm.init(keys);
    SSLContext tls = SSLContext.getInstance("TLS");
    tls.init(km.getKeyManagers(), tm.getTrustManagers(), null);
    run(tls, false, false);
    run(tls, true, false);
    run(tls, false, true);
    System.out.println("PricePageTlsTest: " + checks + " real loopback TLS checks passed");
  }

  private static void run(SSLContext tls, boolean wrongHost, boolean redirect) throws Exception {
    AtomicReference<String> request = new AtomicReference<>();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    try (SSLServerSocket server =
        (SSLServerSocket)
            tls.getServerSocketFactory()
                .createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      server.setSoTimeout(10000);
      Thread responder =
          new Thread(
              () -> {
                try (SSLSocket socket = (SSLSocket) server.accept()) {
                  socket.setSoTimeout(10000);
                  ByteArrayOutputStream wire = new ByteArrayOutputStream();
                  int n;
                  while ((n = socket.getInputStream().read()) != -1) {
                    wire.write(n);
                    if (wire.size() > 8192) throw new AssertionError("request limit");
                    byte[] b = wire.toByteArray();
                    int s = b.length;
                    if (s >= 4
                        && b[s - 4] == '\r'
                        && b[s - 3] == '\n'
                        && b[s - 2] == '\r'
                        && b[s - 1] == '\n') break;
                  }
                  request.set(new String(wire.toByteArray(), StandardCharsets.US_ASCII));
                  String json =
                      "{\"@type\":\"Product\",\"name\":\"TLS"
                          + " 合成商品\",\"offers\":{\"price\":\"12.50\",\"priceCurrency\":\"CNY\"}}";
                  String headers =
                      redirect
                          ? "HTTP/1.1 302 Found\r\n"
                              + "Location: https://other.invalid/\r\n"
                              + "Content-Length: 0\r\n\r\n"
                          : "HTTP/1.1 200 OK\r\n"
                              + "Content-Type: application/ld+json\r\n"
                              + "Content-Length: "
                              + json.getBytes(StandardCharsets.UTF_8).length
                              + "\r\n\r\n";
                  socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
                  if (!redirect)
                    socket.getOutputStream().write(json.getBytes(StandardCharsets.UTF_8));
                  socket.getOutputStream().flush();
                } catch (Throwable error) {
                  failure.set(error);
                }
              },
              "price-tls-fixture");
      responder.start();
      URI uri =
          URI.create(
              "https://"
                  + (wrongHost ? "wrong.example.test" : "product.example.test")
                  + ":"
                  + server.getLocalPort()
                  + "/item?sku=1&q=%E4%B8%AD");
      try {
        String body =
            PricePageReader.fetch(uri, InetAddress.getLoopbackAddress(), tls.getSocketFactory());
        check(!wrongHost && !redirect, "only authenticated200 accepted");
        check(PricePageReader.parse(body).display().equals("CNY 12.5"), "realTLS body parsed");
      } catch (java.io.IOException expected) {
        check(wrongHost || redirect, "only expected TLS/HTTP refusal");
      }
      responder.join(12000);
      check(!responder.isAlive(), "fixture worker terminates");
      if (wrongHost) {
        check(
            request.get() == null || request.get().isEmpty(),
            "wrong TLS identity receives no HTTP credentials or payload");
      } else {
        if (failure.get() != null) throw new AssertionError(failure.get());
        String wire = request.get();
        check(
            wire.startsWith("GET /item?sku=1&q=%E4%B8%AD HTTP/1.1\r\n"),
            "exact original path/query");
        check(wire.contains("Host: product.example.test\r\n"), "original host used with fixed IP");
        check(
            !wire.toLowerCase().contains("cookie:")
                && !wire.toLowerCase().contains("authorization:"),
            "no browser or account authentication sent");
        check(wire.contains("Connection: close\r\n"), "one bounded connection");
      }
    }
  }

  private static void check(boolean value, String why) {
    if (!value) throw new AssertionError(why);
    checks++;
  }
}
