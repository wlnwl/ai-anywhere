package local.ai.anywhere;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.json.JSONException;
import org.json.JSONObject;

/** Fixed app-private JSON files, atomically replaced. Caller serializes read/modify/write. */
final class WorkspaceFiles {
  static JSONObject read(File file, int limit) throws IOException {
    if (!file.exists()) return new JSONObject();
    if (file.length() > limit) throw new IOException("本地资料超过大小限制，原文件已保留。");
    try {
      return new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    } catch (JSONException e) {
      throw new IOException("本地资料无法读取，原文件已保留。", e);
    }
  }

  static void write(File file, JSONObject value, int limit) throws IOException {
    byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
    if (bytes.length > limit) throw new IOException("本地资料已满，请先删除不再需要的记录。");
    File parent = file.getParentFile();
    if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法建立本地资料目录。");
    File temp = new File(parent, file.getName() + ".tmp");
    try {
      try (FileOutputStream out = new FileOutputStream(temp)) {
        out.write(bytes);
        out.getFD().sync();
      }
      Files.move(
          temp.toPath(),
          file.toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temp.toPath());
    }
  }

  static String text(String value, int max, String label) {
    if (value == null || value.trim().isEmpty() || value.length() > max || value.indexOf('\0') >= 0)
      throw new IllegalArgumentException(label + "不能为空且最多 " + max + " 字符。");
    return value.trim();
  }

  private WorkspaceFiles() {}
}
