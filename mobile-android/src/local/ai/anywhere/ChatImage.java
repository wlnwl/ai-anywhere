package local.ai.anywhere;

import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Base64;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.*;
import java.util.UUID;

/** Private draft bytes, scoped to one conversation. */
final class ChatImage {
    // Base64 expands by a third. Leave room for the thumbnail in the 5 MiB secure frame.
    static final int MAX = 3 * 1024 * 1024;
    static final int CHUNK = 48 * 1024; // multiple of three: Base64 chunks concatenate without padding
    static final int FILE_MAX = 100 * 1024 * 1024, FILE_CHUNK = 256 * 1024;
    final File file;
    final String name, mime;
    String path = "", turnRequest = "", documentReceipt = "";
    boolean document;

    ChatImage(File file, String name, String mime) { this.file = file; this.name = name; this.mime = mime; }

    static ChatImage read(File dir, String json) {
        if (json == null) return null;
        try {
            JSONObject value = new JSONObject(json);
            File file = new File(dir, "draft-" + UUID.fromString(value.getString("id")));
            if (!file.isFile()) return null;
            ChatImage image = new ChatImage(file, value.getString("name"), value.getString("mime"));
            image.path = value.optString("path");
            image.document = value.optBoolean("document");
            image.documentReceipt = value.optString("receipt");
            image.turnRequest = value.optString("turn");
            return image;
        } catch (JSONException | IllegalArgumentException invalid) { return null; }
    }

    String json() {
        try { return new JSONObject().put("id", file.getName().substring(6)).put("name", name)
                .put("mime", mime).put("document", document).put("path", path)
                .put("receipt", documentReceipt).put("turn", turnRequest).toString(); }
        catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    static ChatImage importFrom(ContentResolver resolver, File dir, Uri uri) throws IOException {
        if (!"content".equals(uri.getScheme())) throw new IOException("请使用系统文件选择器");
        String name = "attachment.bin";
        try (Cursor info = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (info != null && info.moveToFirst() && !info.isNull(0)) name = info.getString(0);
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = resolver.openInputStream(uri)) { BitmapFactory.decodeStream(in, null, bounds); }
        String mime = bounds.outMimeType;
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || !("image/png".equals(mime)
                || "image/jpeg".equals(mime) || "image/webp".equals(mime))) {
            return importDocument(resolver, dir, uri, name);
        }
        File file = new File(dir, "draft-" + UUID.randomUUID());
        boolean saved = false;
        try {
            boolean large = false;
            try (InputStream in = resolver.openInputStream(uri); OutputStream out = new FileOutputStream(file)) {
                if (in == null) throw new IOException("无法读取这张图片");
                byte[] buffer = new byte[32768];
                int size = 0, count;
                while ((count = in.read(buffer)) != -1) {
                    size += count;
                    if (size > MAX) { large = true; break; }
                    out.write(buffer, 0, count);
                }
            }
            if (large) {
                BitmapFactory.Options scaled = new BitmapFactory.Options();
                scaled.inSampleSize = 1;
                while (Math.max(bounds.outWidth, bounds.outHeight) / scaled.inSampleSize > 2048) scaled.inSampleSize *= 2;
                Bitmap bitmap;
                try (InputStream in = resolver.openInputStream(uri)) { bitmap = BitmapFactory.decodeStream(in, null, scaled); }
                if (bitmap == null) throw new IOException("图片无法打开，请重新选择");
                try (OutputStream out = new FileOutputStream(file)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)) throw new IOException("图片压缩失败");
                } finally { bitmap.recycle(); }
                name = name.replaceFirst("\\.[^./]*$", "") + ".jpg";
                mime = "image/jpeg";
            }
            if (file.length() == 0 || file.length() > MAX) throw new IOException("图片仍超过 3 MB，请裁剪后重试");
            saved = true;
            return new ChatImage(file, name, mime);
        } finally { if (!saved) file.delete(); }
    }

    private static ChatImage importDocument(ContentResolver resolver, File dir, Uri uri, String name) throws IOException {
        File copy = new File(dir, "draft-" + UUID.randomUUID());
        boolean saved = false;
        try {
            try (InputStream in = resolver.openInputStream(uri); OutputStream out = new FileOutputStream(copy)) {
                if (in == null) throw new IOException("无法读取所选文件");
                int count, total = 0;
                byte[] buffer = new byte[32768];
                while ((count = in.read(buffer)) != -1) {
                    total += count;
                    if (total > FILE_MAX) throw new IOException("单个文件不能超过 100 MiB");
                    out.write(buffer, 0, count);
                }
            }
            ChatImage draft = new ChatImage(copy, name, "application/octet-stream");
            draft.document = true;
            saved = true;
            return draft;
        } finally { if (!saved) copy.delete(); }
    }

    Bitmap thumbnail() {
        if (document) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 480) options.inSampleSize *= 2;
        return BitmapFactory.decodeFile(file.getPath(), options);
    }

    static JSONObject previewMetadata(Bitmap thumbnail) throws JSONException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        thumbnail.compress(Bitmap.CompressFormat.JPEG, 70, bytes);
        return new JSONObject().put("size", bytes.size()).put("mimeType", "image/jpeg")
                .put("data", Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP));
    }

    String chunk(int offset) throws IOException {
        long remaining = file.length() - offset;
        int chunkBytes = document ? FILE_CHUNK : CHUNK;
        if (offset < 0 || offset % chunkBytes != 0 || remaining <= 0) throw new IOException("invalid attachment offset");
        byte[] chunk = new byte[(int) Math.min(chunkBytes, remaining)];
        try (RandomAccessFile reader = new RandomAccessFile(file, "r")) {
            reader.seek(offset); reader.readFully(chunk);
        }
        return Base64.encodeToString(chunk, Base64.NO_WRAP);
    }
}
