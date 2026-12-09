package local.ai.anywhere;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;

/** Reads only the URI returned by an explicit user picker; never scans media or captures the screen. */
final class LocalAgentImage {
    static final int MAX_SOURCE_BYTES = 20 * 1024 * 1024;
    static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;
    static final int MAX_EDGE = 1600;
    static final int MAX_ATTACHMENT_PAGES = 4;
    private static final String OMITTED = "[用户选取的图片未保存在会话文件中]";

    static final class Image {
        final byte[] jpeg;
        final int width, height;
        Image(byte[] jpeg, int width, int height) { this.jpeg = jpeg; this.width = width; this.height = height; }
        void attach(JSONObject userMessage) throws JSONException {
            if (!"user".equals(userMessage.optString("role"))) throw new IllegalArgumentException("图片只能随用户消息发送。");
            userMessage.put("_localImage", payload());
        }
        JSONObject payload() throws JSONException {
            return new JSONObject().put("mimeType", "image/jpeg").put("width", width).put("height", height)
                    .put("data", Base64.getEncoder().encodeToString(jpeg));
        }
    }

    static final class Attachment {
        final List<Image> images;
        final String pageNumbers;

        Attachment(Image image) {
            images = Collections.singletonList(image);
            pageNumbers = "";
        }

        Attachment(Map<Integer, Image> selectedPages) {
            if (selectedPages.isEmpty() || selectedPages.size() > MAX_ATTACHMENT_PAGES)
                throw new IllegalArgumentException("每条消息可选择 1 至 4 页。");
            List<Image> ordered = new ArrayList<>();
            List<String> numbers = new ArrayList<>();
            int bytes = 0;
            for (Map.Entry<Integer, Image> entry : new java.util.TreeMap<>(selectedPages).entrySet()) {
                bytes += entry.getValue().jpeg.length;
                if (bytes > MAX_IMAGE_BYTES) throw new IllegalArgumentException("所选页面的图片合计超过 2 MiB，请减少页数。");
                ordered.add(entry.getValue());
                numbers.add(Integer.toString(entry.getKey() + 1));
            }
            images = Collections.unmodifiableList(ordered);
            pageNumbers = String.join("、", numbers);
        }

        String label() { return pageNumbers.isEmpty() ? "一张图片" : "PDF 第 " + pageNumbers + " 页"; }

        void attach(JSONObject message) throws JSONException {
            if (!pageNumbers.isEmpty()) {
                message.put("content", message.optString("content") + "\n[附件按顺序对应 PDF 第 " + pageNumbers + " 页]");
            }
            if (images.size() == 1) images.get(0).attach(message);
            else {
                if (!"user".equals(message.optString("role"))) throw new IllegalArgumentException("PDF 仅可随用户消息发送。");
                JSONArray pages = new JSONArray();
                for (Image page : images) pages.put(page.payload());
                message.put("_localImage", pages);
            }
        }
    }

    static JSONArray payloads(JSONObject message) throws JSONException {
        if (!message.has("_localImage")) return new JSONArray();
        Object value = message.get("_localImage");
        return value instanceof JSONArray ? (JSONArray) value : new JSONArray().put(message.getJSONObject("_localImage"));
    }

    static Image read(Context context, Uri uri, LocalAgentRunner.Cancellation cancellation) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) throw new IOException("请选择系统图片选择器中的一张图片。");
        cancellation.throwIfCancelled();
        File temporary = File.createTempFile("local-agent-photo-", ".source", context.getCacheDir());
        Bitmap decoded = null, oriented = null, flattened = null;
        try {
            try (InputStream source = context.getContentResolver().openInputStream(uri);
                    OutputStream target = new FileOutputStream(temporary)) {
                if (source == null) throw new IOException("无法读取所选图片。");
                cancellation.onCancel(() -> {
                    Thread closer = new Thread(() -> { try { source.close(); } catch (IOException ignored) {} }, "local-agent-image-close");
                    closer.setDaemon(true); closer.start();
                });
                copy(source, target, cancellation);
            } finally { cancellation.onCancel(null); }
            cancellation.throwIfCancelled();
            BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(temporary.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || (long) bounds.outWidth * bounds.outHeight > 40000000L) {
                throw new IOException("图片无法解码或超过 4000 万像素，请换一张较小的图片。");
            }
            int sample = 1;
            while (bounds.outWidth / sample > 3200 || bounds.outHeight / sample > 3200
                    || (long) (bounds.outWidth / sample) * (bounds.outHeight / sample) > 8000000L) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options(); options.inSampleSize = sample;
            decoded = BitmapFactory.decodeFile(temporary.getAbsolutePath(), options);
            if (decoded == null) throw new IOException("此图片格式暂不支持，请选择 JPEG、PNG 或普通静态图片。");
            cancellation.throwIfCancelled();
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try { orientation = new ExifInterface(temporary.getAbsolutePath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL); }
            catch (IOException absentExif) { /* A decodable image can have no EXIF metadata. */ }
            Matrix transform = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: transform.setScale(-1, 1); break;
                case ExifInterface.ORIENTATION_ROTATE_180: transform.setRotate(180); break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL: transform.setScale(1, -1); break;
                case ExifInterface.ORIENTATION_TRANSPOSE: transform.setRotate(90); transform.postScale(-1, 1); break;
                case ExifInterface.ORIENTATION_ROTATE_90: transform.setRotate(90); break;
                case ExifInterface.ORIENTATION_TRANSVERSE: transform.setRotate(-90); transform.postScale(-1, 1); break;
                case ExifInterface.ORIENTATION_ROTATE_270: transform.setRotate(-90); break;
                default: break;
            }
            float scale = Math.min(1f, (float) MAX_EDGE / Math.max(decoded.getWidth(), decoded.getHeight()));
            transform.postScale(scale, scale);
            oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), transform, true);
            flattened = Bitmap.createBitmap(oriented.getWidth(), oriented.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(flattened); canvas.drawColor(Color.WHITE); canvas.drawBitmap(oriented, 0, 0, null);
            byte[] bytes = null;
            for (int quality : new int[]{85, 72, 58, 42}) {
                cancellation.throwIfCancelled();
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                if (!flattened.compress(Bitmap.CompressFormat.JPEG, quality, output)) throw new IOException("图片转换失败。");
                bytes = output.toByteArray();
                if (bytes.length <= MAX_IMAGE_BYTES) break;
            }
            if (bytes == null || bytes.length > MAX_IMAGE_BYTES) throw new IOException("压缩后的图片仍超过 2 MiB，请选择较简单的图片。");
            cancellation.throwIfCancelled();
            return new Image(bytes, flattened.getWidth(), flattened.getHeight());
        } catch (SecurityException denied) {
            throw new IOException("所选图片的读取权限已失效，请重新选择。");
        } catch (OutOfMemoryError tooLarge) {
            throw new IOException("当前内存不足以处理图片，请换一张较小的图片。");
        } finally {
            if (flattened != null) flattened.recycle();
            if (oriented != null && oriented != decoded) oriented.recycle();
            if (decoded != null) decoded.recycle();
            temporary.delete();
        }
    }

    static void copy(InputStream source, OutputStream target, LocalAgentRunner.Cancellation cancellation) throws IOException {
        byte[] buffer = new byte[8192]; int total = 0;
        for (int count; (count = source.read(buffer)) != -1;) {
            cancellation.throwIfCancelled();
            total += count;
            if (total > MAX_SOURCE_BYTES) throw new IOException("原图片超过 20 MiB，请选择较小的图片。");
            target.write(buffer, 0, count);
        }
    }

    /** Drop image bytes before retaining a completed turn or persisting chat history. */
    static JSONArray forStorage(JSONArray messages) {
        try { return storageCopy(messages); }
        catch (JSONException invalid) { throw new IllegalArgumentException("本地会话格式无效，无法安全保存图片占位。", invalid); }
    }

    private static JSONArray storageCopy(JSONArray messages) throws JSONException {
        JSONArray copy = new JSONArray(messages.toString());
        boolean imageTurn = false;
        for (int i = 0; i < copy.length(); i++) {
            JSONObject message = copy.getJSONObject(i);
            if ("user".equals(message.optString("role"))) {
                imageTurn = message.has("_localImage") || message.optString("content").contains(OMITTED);
            }
            if (message.has("_localImage")) {
                message.remove("_localImage");
                String text = message.optString("content", "");
                message.put("content", text + (text.isEmpty() ? "" : "\n") + OMITTED);
            }
            if (imageTurn) {
                message.remove("_localAnthropic");
                message.remove("_localGemini");
                message.remove("_localResponses");
            }
        }
        removeImagePayloads(copy);
        return copy;
    }

    private static void removeImagePayloads(Object value) throws JSONException {
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) removeImagePayloads(array.get(i));
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            String type = object.optString("type", "");
            if ("image".equals(type) || "image_url".equals(type)) {
                List<String> keys = new ArrayList<>(); Iterator<?> iterator = object.keys();
                while (iterator.hasNext()) keys.add((String) iterator.next());
                for (String key : keys) object.remove(key);
                object.put("type", "text").put("text", OMITTED);
                return;
            }
            object.remove("_localImage"); object.remove("image_url");
            object.remove("inlineData"); object.remove("inline_data");
            if (object.optString("mimeType", object.optString("media_type", "")).startsWith("image/")) object.remove("data");
            Iterator<?> keys = object.keys();
            while (keys.hasNext()) removeImagePayloads(object.get((String) keys.next()));
        }
    }
}
