package local.ai.anywhere;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/** One public HTTPS GET, no browser cookies, credentials, redirects, scripts or login. */
final class PricePageReader {
  static final int MAX_BODY = 1_048_576;

  static final class Price {
    final String name, currency;
    final BigDecimal amount;

    Price(String name, String currency, String amount) {
      this.name = WorkspaceFiles.text(name, 160, "商品名称");
      if (currency == null || !currency.matches("[A-Z]{3}"))
        throw new IllegalArgumentException("页面没有明确的三位币种。");
      this.currency = currency;
      if (amount == null || !amount.matches("[0-9]{1,12}(?:\\.[0-9]{1,4})?"))
        throw new IllegalArgumentException("页面没有明确的单个商品价格。");
      this.amount = new BigDecimal(amount).stripTrailingZeros();
      if (this.amount.signum() <= 0) throw new IllegalArgumentException("零价不能用作商品价格基准。");
    }

    String display() {
      return currency + " " + amount.toPlainString();
    }
  }

  static URI address(String input) {
    String text = WorkspaceFiles.text(input, 2048, "公开商品 HTTPS 网址");
    try {
      URI uri = new URI(text);
      if (!"https".equalsIgnoreCase(uri.getScheme())
          || uri.getHost() == null
          || uri.getUserInfo() != null
          || uri.getFragment() != null
          || (uri.getPort() != -1 && uri.getPort() != 443)
          || !uri.getHost().matches("(?i)[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?")
          || !uri.getHost().contains("."))
        throw new IllegalArgumentException("请使用无账号信息、无片段、标准端口的公开 HTTPS 商品网址。");
      String query = uri.getRawQuery();
      if (query != null
          && Pattern.compile(
                  "(?i)(?:^|&)(?:access_token|token|auth|authorization|password|session|api_key)=")
              .matcher(query)
              .find()) throw new IllegalArgumentException("请使用不带登录令牌的公开商品网址。");
      return uri;
    } catch (java.net.URISyntaxException e) {
      throw new IllegalArgumentException("商品网址格式无效。", e);
    }
  }

  static boolean publicAddress(InetAddress address) {
    if (address.isAnyLocalAddress()
        || address.isLoopbackAddress()
        || address.isLinkLocalAddress()
        || address.isSiteLocalAddress()
        || address.isMulticastAddress()) return false;
    byte[] b = address.getAddress();
    int first = b[0] & 255;
    if (b.length == 16)
      return (first & 0xfe) != 0xfc; // Unique-local IPv6 is not a public product site.
    return first != 0
        && first < 224
        && !(first == 100 && (b[1] & 255) >= 64 && (b[1] & 255) <= 127)
        && !(first == 192 && (b[1] & 255) == 0)
        && !(first == 198 && ((b[1] & 255) == 18 || (b[1] & 255) == 19));
  }

  static Price read(String url) throws IOException {
    return parse(publicPage(url));
  }

  static String publicPage(String url) throws IOException {
    URI uri = address(url);
    InetAddress[] resolved = InetAddress.getAllByName(uri.getHost());
    if (resolved.length == 0) throw new IOException("商品网站没有可用地址。");
    for (InetAddress addr : resolved)
      if (!publicAddress(addr)) throw new IOException("此网址不是公开互联网商品页面。");
    // Connect to the address we just checked; TLS still authenticates the original hostname.
    return fetch(uri, resolved[0], (SSLSocketFactory) SSLSocketFactory.getDefault());
  }

  /**
   * Package-private transport seam permits a real controlled TLS fixture without relaxing read().
   */
  static String fetch(URI uri, InetAddress address, SSLSocketFactory factory) throws IOException {
    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("检查已取消。");
    try (Socket raw = new Socket()) {
      raw.connect(new InetSocketAddress(address, uri.getPort() < 0 ? 443 : uri.getPort()), 8000);
      raw.setSoTimeout(10000);
      try (SSLSocket socket =
          (SSLSocket)
              factory.createSocket(
                  raw, uri.getHost(), uri.getPort() < 0 ? 443 : uri.getPort(), true)) {
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        parameters.setServerNames(Collections.singletonList(new SNIHostName(uri.getHost())));
        socket.setSSLParameters(parameters);
        socket.startHandshake();
        URI ascii = URI.create(uri.toASCIIString());
        String path = ascii.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        if (ascii.getRawQuery() != null) path += "?" + ascii.getRawQuery();
        String request =
            "GET "
                + path
                + " HTTP/1.1\r\nHost: "
                + uri.getHost()
                + "\r\n"
                + "Accept: text/html,application/ld+json,application/json\r\n"
                + "Accept-Encoding: identity\r\n"
                + "User-Agent: AIAnywhere-PriceCheck/1\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        long deadline = System.nanoTime() + 25_000_000_000L;
        InputStream incoming = socket.getInputStream();
        return response(
            new java.io.FilterInputStream(incoming) {
              private void check() throws IOException {
                if (Thread.currentThread().isInterrupted())
                  throw new java.io.InterruptedIOException("检查已取消。");
                if (System.nanoTime() > deadline)
                  throw new java.net.SocketTimeoutException("本次页面读取超时。");
              }

              @Override
              public int read() throws IOException {
                check();
                int value = super.read();
                check();
                return value;
              }

              @Override
              public int read(byte[] b, int offset, int length) throws IOException {
                check();
                int n = in.read(b, offset, length);
                check();
                return n;
              }
            });
      }
    }
  }

  static String response(InputStream in) throws IOException {
    String status = line(in, 4096);
    if (!status.matches("HTTP/1\\.[01] 200(?: .*)?"))
      throw new IOException("网站未返回可读取的公开页面（没有跟随跳转或登录）。");
    String type = "", encoding = "", transfer = "";
    long length = -1;
    int headers = 0;
    while (true) {
      String header = line(in, 8192);
      headers += header.length();
      if (headers > 32768) throw new IOException("网页响应头过大。");
      if (header.isEmpty()) break;
      int colon = header.indexOf(':');
      if (colon < 1) throw new IOException("网页响应头无效。");
      String key = header.substring(0, colon).toLowerCase(Locale.ROOT),
          value = header.substring(colon + 1).trim();
      if ("content-type".equals(key)) type = value.toLowerCase(Locale.ROOT);
      if ("content-encoding".equals(key)) encoding = value;
      if ("transfer-encoding".equals(key)) transfer = value;
      if ("content-length".equals(key)) {
        try {
          long found = Long.parseLong(value);
          if (length != -1 && length != found) throw new NumberFormatException();
          length = found;
        } catch (NumberFormatException e) {
          throw new IOException("网页长度无效。");
        }
      }
    }
    if (!(type.startsWith("text/html")
        || type.startsWith("application/ld+json")
        || type.startsWith("application/json"))) throw new IOException("此响应不是商品网页或结构化商品数据。");
    if (!encoding.isEmpty() && !"identity".equalsIgnoreCase(encoding))
      throw new IOException("网站没有返回可直接读取的页面格式。");
    if (length > MAX_BODY || length < -1) throw new IOException("商品页面超过 1 MiB 限制。");
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    if ("chunked".equalsIgnoreCase(transfer)) {
      while (true) {
        String size = line(in, 128).split(";", 2)[0];
        int count;
        try {
          count = Integer.parseInt(size, 16);
        } catch (NumberFormatException e) {
          throw new IOException("网页分块格式无效。");
        }
        if (count < 0 || count > MAX_BODY - body.size()) throw new IOException("商品页面过大。");
        if (count == 0) break;
        copy(in, body, count);
        if (!line(in, 2).isEmpty()) throw new IOException("网页分块结尾无效。");
      }
    } else if (!transfer.isEmpty()) throw new IOException("不支持此网页传输格式。");
    else if (length >= 0) copy(in, body, (int) length);
    else {
      byte[] b = new byte[4096];
      int n;
      while ((n = in.read(b)) != -1) {
        if (body.size() + n > MAX_BODY) throw new IOException("商品页面过大。");
        body.write(b, 0, n);
      }
    }
    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("检查已取消。");
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
          .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
          .decode(java.nio.ByteBuffer.wrap(body.toByteArray()))
          .toString();
    } catch (java.nio.charset.CharacterCodingException e) {
      throw new IOException("网页不是可可靠读取的 UTF-8 格式。", e);
    }
  }

  private static void copy(InputStream in, ByteArrayOutputStream out, int count)
      throws IOException {
    byte[] buffer = new byte[4096];
    while (count > 0) {
      int n = in.read(buffer, 0, Math.min(buffer.length, count));
      if (n < 0) throw new IOException("商品页面未完整返回。");
      out.write(buffer, 0, n);
      count -= n;
    }
  }

  private static String line(InputStream in, int max) throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    int c;
    while ((c = in.read()) != -1) {
      if (c == '\n') {
        byte[] bytes = b.toByteArray();
        if (bytes.length == 0 || bytes[bytes.length - 1] != '\r') throw new IOException("网页行结束无效。");
        return new String(bytes, 0, bytes.length - 1, StandardCharsets.US_ASCII);
      }
      if (b.size() >= max) throw new IOException("网页行过长。");
      b.write(c);
    }
    throw new IOException("商品页面未完整返回。");
  }

  static Price parse(String document) throws IOException {
    if (document == null || document.getBytes(StandardCharsets.UTF_8).length > MAX_BODY)
      throw new IOException("商品页面过大。");
    List<JSONObject> products = new ArrayList<>();
    int[] visited = {0};
    try {
      String trimmed = document.trim();
      if (trimmed.startsWith("{") || trimmed.startsWith("["))
        collect(new JSONTokener(trimmed).nextValue(), products, 0, visited);
      else {
        Matcher scripts =
            Pattern.compile("(?is)<script\\b([^>]*)>(.*?)</script\\s*>").matcher(document);
        while (scripts.find())
          if (Pattern.compile("(?i)\\btype\\s*=\\s*['\"]application/ld\\+json['\"]")
              .matcher(scripts.group(1))
              .find()) collect(new JSONTokener(scripts.group(2)).nextValue(), products, 0, visited);
      }
      if (products.size() != 1) throw new IOException("页面未提供唯一商品的结构化价格；未把其他数字当作价格。");
      JSONObject product = products.get(0);
      Object offers = product.opt("offers");
      JSONObject offer;
      if (offers instanceof JSONArray) {
        JSONArray array = (JSONArray) offers;
        if (array.length() != 1) throw new IOException("商品有多个报价，请使用单个规格的公开页面。");
        offer = array.getJSONObject(0);
      } else if (offers instanceof JSONObject) offer = (JSONObject) offers;
      else throw new IOException("页面没有明确商品报价。");
      if (hasType(offer.opt("@type"), "AggregateOffer")) throw new IOException("价格区间不能作为单个商品报价。");
      return new Price(
          product.getString("name"),
          offer.getString("priceCurrency"),
          String.valueOf(offer.get("price")));
    } catch (JSONException | IllegalArgumentException e) {
      throw new IOException("商品结构化价格无法可靠读取。", e);
    }
  }

  private static void collect(Object node, List<JSONObject> products, int depth, int[] visited)
      throws IOException, JSONException {
    if (depth > 24 || ++visited[0] > 10000) throw new IOException("商品结构化数据过于复杂。");
    if (node instanceof JSONObject) {
      JSONObject object = (JSONObject) node;
      if (hasType(object.opt("@type"), "Product")) products.add(object);
      java.util.Iterator<String> keys = object.keys();
      while (keys.hasNext()) collect(object.opt(keys.next()), products, depth + 1, visited);
    } else if (node instanceof JSONArray) {
      JSONArray array = (JSONArray) node;
      for (int i = 0; i < array.length(); i++) collect(array.get(i), products, depth + 1, visited);
    }
  }

  private static boolean hasType(Object value, String type) {
    if (type.equals(value)
        || ("https://schema.org/" + type).equals(value)
        || ("http://schema.org/" + type).equals(value)) return true;
    if (value instanceof JSONArray) {
      JSONArray array = (JSONArray) value;
      for (int i = 0; i < array.length(); i++) if (type.equals(array.optString(i))) return true;
    }
    return false;
  }
}
