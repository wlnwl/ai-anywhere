package local.ai.anywhere;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

final class LocalAgentAttachment {
    static final int MAX_PDF_BYTES = 2 * 1024 * 1024;
    final List<LocalAgentImage.Image> images;
    final String pageNumbers;
    final String fileName;
    private final String documentText;
    private final byte[] pdf;
    final android.net.Uri pickedPdf;

    LocalAgentAttachment(String fileName, byte[] pdf) { this(fileName, pdf, null); }
    LocalAgentAttachment(String fileName, byte[] pdf, android.net.Uri pickedPdf) {
        this.pickedPdf = pickedPdf;
        this.fileName = fileName;
        this.pdf = pdf;
        documentText = null;
        images = Collections.emptyList();
        pageNumbers = "";
    }

    LocalAgentAttachment(String fileName, String documentText) {
        this.fileName = fileName;
        pdf = null;
        pickedPdf = null;
        this.documentText = documentText;
        images = Collections.emptyList();
        pageNumbers = "";
    }

    boolean isOriginalPdf() { return pdf != null; }
    boolean usesVision() { return !images.isEmpty() || pdf != null; }
    String description() {
        if (documentText != null) return fileName + " · " + documentText.length() + " 字符";
        if (pdf != null) return fileName + " · PDF 原件";
        if (!pageNumbers.isEmpty()) return label();
        LocalAgentImage.Image first = images.get(0);
        return (fileName.isEmpty() ? "" : fileName + " · ") + first.width + " × " + first.height;
    }

    LocalAgentAttachment(String fileName, LocalAgentImage.Image image) {
        this.fileName = fileName;
        documentText = null;
        pdf = null;
        pickedPdf = null;
        images = Collections.singletonList(image);
        pageNumbers = "";
    }

    LocalAgentAttachment(Map<Integer, LocalAgentImage.Image> selectedPages) {
        this("", selectedPages);
    }

    LocalAgentAttachment(String fileName, Map<Integer, LocalAgentImage.Image> selectedPages) {
        this(fileName, selectedPages, LocalAgentImage.MAX_ATTACHMENT_PAGES);
    }
    LocalAgentAttachment(String fileName, Map<Integer, LocalAgentImage.Image> selectedPages, int maxPages) {
        this.fileName = fileName;
        documentText = null;
        pdf = null;
        pickedPdf = null;
        if (selectedPages.isEmpty() || selectedPages.size() > maxPages)
            throw new IllegalArgumentException("每条消息可选择 1 至 " + maxPages + " 页。");
        List<LocalAgentImage.Image> ordered = new ArrayList<>();
        List<String> numbers = new ArrayList<>();
        int bytes = 0;
        for (Map.Entry<Integer, LocalAgentImage.Image> entry : new java.util.TreeMap<>(selectedPages).entrySet()) {
            bytes += entry.getValue().jpeg.length;
            if (bytes > LocalAgentImage.MAX_IMAGE_BYTES) throw new IllegalArgumentException("所选页面的图片合计超过 2 MiB，请减少页数。");
            ordered.add(entry.getValue());
            numbers.add(Integer.toString(entry.getKey() + 1));
        }
        images = Collections.unmodifiableList(ordered);
        pageNumbers = String.join("、", numbers);
    }

    String label() {
        if (!pageNumbers.isEmpty()) return (fileName.isEmpty() ? "PDF" : fileName) + " 第 " + pageNumbers + " 页";
        return fileName.isEmpty() ? "一张图片" : fileName;
    }

    void attach(JSONObject message) throws JSONException {
        if (!"user".equals(message.optString("role"))) throw new IllegalArgumentException("附件只能随用户消息发送。");
        if (documentText != null || pdf != null) {
            String prompt = message.optString("content");
            message.put("_localDocumentCaption", prompt + "\n[已附加文件：" + fileName + "]");
            if (pdf != null) {
                message.put("_localPdf", new JSONObject().put("name", fileName)
                        .put("data", Base64.getEncoder().encodeToString(pdf)));
            } else message.put("content", prompt + "\n\n[附件：" + fileName + "]\n" + documentText);
            return;
        }
        if (!pageNumbers.isEmpty()) {
            message.put("content", message.optString("content") + "\n[附件按顺序对应 PDF 第 " + pageNumbers + " 页]");
        }
        if (images.size() == 1) images.get(0).attach(message);
        else {
            JSONArray pages = new JSONArray();
            for (LocalAgentImage.Image page : images) pages.put(page.payload());
            message.put("_localImage", pages);
        }
    }
}
