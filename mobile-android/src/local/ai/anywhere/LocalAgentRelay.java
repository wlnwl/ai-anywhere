package local.ai.anywhere;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Authenticated relay bridge allowing Phone Agent to use AI Anywhere server models without local API keys. */
final class LocalAgentRelay {
    private static volatile LocalAgentRelay activeInstance;

    static final class ModelOption {
        final String channelId;
        final String channelName;
        final String provider;
        final String model;
        final LocalAgentRunner.Provider protocol;
        final boolean online;

        ModelOption(String channelId, String channelName, String provider, String model, LocalAgentRunner.Provider protocol, boolean online) {
            this.channelId = channelId;
            this.channelName = channelName;
            this.provider = provider;
            this.model = model;
            this.protocol = protocol;
            this.online = online;
        }

        boolean computer() { return channelId.startsWith("pc-model:"); }
    }

    interface ModelsListener {
        void onModels(String origin, List<ModelOption> options);
        void onError(String message);
    }

    private static final class PendingComplete {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile JSONObject response;
    }

    private final MainActivity activity;
    private final Map<String, ModelsListener> pendingLists = new ConcurrentHashMap<>();
    private final Map<String, PendingComplete> pendingCompletes = new ConcurrentHashMap<>();
    private volatile String account = "";
    private volatile String origin = "";
    private volatile boolean online;

    LocalAgentRelay(MainActivity activity) {
        this.activity = activity;
        activeInstance = this;
    }

    static LocalAgentRunner.RelayTransport activeTransport() {
        LocalAgentRelay current = activeInstance;
        return current == null ? null : current.transport();
    }

    boolean isConnected() {
        return online && !account.isEmpty() && !origin.isEmpty();
    }

    void authenticated(String accountId, String relayOrigin) {
        account = accountId == null ? "" : accountId.trim();
        origin = relayOrigin == null ? "" : relayOrigin.trim();
        online = !account.isEmpty() && !origin.isEmpty();
    }

    void disconnected() {
        online = false;
        failAll("AI Anywhere 中继连接已断开，请重新连接后重试。");
    }

    void forgetAccount() {
        online = false;
        account = "";
        origin = "";
        failAll("AI Anywhere 账号已退出，请重新登录后使用中继模型。");
    }

    void destroy() {
        if (activeInstance == this) activeInstance = null;
        forgetAccount();
    }

    void listModels(ModelsListener listener) {
        if (!isConnected()) {
            listener.onError("尚未登录 AI Anywhere 线上服务，请先连接并登录账号。");
            return;
        }
        String reqId = "pa-list-" + UUID.randomUUID();
        String boundAccount = account;
        String boundOrigin = origin;
        pendingLists.put(reqId, listener);
        activity.runOnUiThread(() -> {
            if (!isConnected() || !boundAccount.equals(account) || !boundOrigin.equals(origin)) {
                ModelsListener waiting = pendingLists.remove(reqId);
                if (waiting != null) waiting.onError("AI Anywhere 中继尚未就绪，请稍后重试。");
                return;
            }
            // The engine normally answers in at most 12 s. A suspended or missing WebView
            // may never start its timer, so let the native picker leave its busy state too.
            activity.syncHandler.postDelayed(() -> {
                ModelsListener waiting = pendingLists.remove(reqId);
                if (waiting != null) waiting.onError(friendlyError("phone_model_list_timeout"));
            }, 15_000);
            activity.js("phoneAgentRequest('phoneAgent.models',{},"
                    + JSONObject.quote(reqId) + ","
                    + JSONObject.quote(boundAccount) + ","
                    + JSONObject.quote(boundOrigin) + ")");
        });
    }

    LocalAgentRunner.RelayTransport transport() {
        return (expectedOrigin, channelId, model, payload, cancellation) -> {
            cancellation.throwIfCancelled();
            if (!isConnected()) {
                return LocalAgentRunner.RelayResponse.error(0,
                        "当前尚未登录 AI Anywhere 中继，请先回到首页连接服务器并登录账号。");
            }
            String boundOrigin = origin;
            String boundAccount = account;
            if (expectedOrigin != null && !expectedOrigin.isEmpty() && !expectedOrigin.equalsIgnoreCase(boundOrigin)) {
                return LocalAgentRunner.RelayResponse.error(401,
                        "所选模型绑定在 " + expectedOrigin + "，与当前登录的 AI Anywhere 服务器不一致；请重新选择模型。");
            }
            String reqId = "pa-call-" + UUID.randomUUID();
            PendingComplete pending = new PendingComplete();
            pendingCompletes.put(reqId, pending);
            cancellation.onCancel(() -> {
                pendingCompletes.remove(reqId);
                pending.latch.countDown();
            });
            try {
                JSONObject wirePayload = new JSONObject();
                wirePayload.put("channelId", channelId);
                wirePayload.put("model", model);
                wirePayload.put("payload", payload);
                String script = "phoneAgentRequest('phoneAgent.complete'," + wirePayload.toString() + ","
                        + JSONObject.quote(reqId) + ","
                        + JSONObject.quote(boundAccount) + ","
                        + JSONObject.quote(boundOrigin) + ")";
                activity.runOnUiThread(() -> {
                    if (!isConnected() || !boundAccount.equals(account) || !boundOrigin.equals(origin)) {
                        PendingComplete waiter = pendingCompletes.remove(reqId);
                        if (waiter != null) {
                            waiter.response = errorFrame("relay_disconnected");
                            waiter.latch.countDown();
                        }
                        return;
                    }
                    activity.js(script);
                });
                while (!pending.latch.await(250, TimeUnit.MILLISECONDS)) {
                    cancellation.throwIfCancelled();
                }
                cancellation.throwIfCancelled();
                JSONObject event = pending.response;
                if (event == null) {
                    return LocalAgentRunner.RelayResponse.error(0, "AI Anywhere 中继请求被中断，请稍后重试。");
                }
                if (!event.optBoolean("ok")) {
                    String code = event.optString("error", "relay_request_interrupted");
                    return LocalAgentRunner.RelayResponse.error(
                            "account_login_required".equals(code) ? 401 : 0,
                            friendlyError(code));
                }
                JSONObject data = event.optJSONObject("data");
                if (data == null) {
                    return LocalAgentRunner.RelayResponse.error(0, "AI Anywhere 中继返回了空响应。");
                }
                int status = data.optInt("status", 200);
                JSONObject body = data.optJSONObject("body");
                String errorText = data.optString("errorText", "");
                return new LocalAgentRunner.RelayResponse(status, body, errorText, "");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("AI Anywhere relay call interrupted");
            } catch (JSONException jsonError) {
                throw new IOException("Invalid relay request payload", jsonError);
            } finally {
                pendingCompletes.remove(reqId);
                cancellation.onCancel(null);
            }
        };
    }

    void event(JSONObject e) {
        String reqId = e.optString("requestId", "");
        if (reqId.isEmpty()) return;
        PendingComplete complete = pendingCompletes.remove(reqId);
        if (complete != null) {
            complete.response = e;
            complete.latch.countDown();
            return;
        }
        ModelsListener listListener = pendingLists.remove(reqId);
        if (listListener == null) return;
        if (!e.optBoolean("ok")) {
            listListener.onError(friendlyError(e.optString("error", "relay_request_interrupted")));
            return;
        }
        JSONObject data = e.optJSONObject("data");
        JSONArray rawChannels = data == null ? null : data.optJSONArray("channels");
        if (rawChannels == null) {
            listListener.onError("模型列表响应缺少渠道信息，请更新 AI Anywhere 中继后重试。");
            return;
        }
        listListener.onModels(origin, modelOptions(rawChannels));
    }

    static List<ModelOption> modelOptions(JSONArray rawChannels) {
        List<ModelOption> options = new ArrayList<>();
        for (int i = 0; i < rawChannels.length(); i++) {
            JSONObject channel = rawChannels.optJSONObject(i);
            if (channel == null) continue;
            String id = channel.optString("id", "").trim();
            String name = channel.optString("name", id).trim();
            String provider = channel.optString("provider", "").trim();
            String defaultModel = channel.optString("model", "").trim();
            LocalAgentRunner.Provider protocol = parseProtocol(channel.optString("protocol", ""));
            if (id.isEmpty() || protocol == null) continue;
            boolean online = channel.optBoolean("online", true);
            JSONArray models = channel.optJSONArray("models");
            if (models == null || models.length() == 0) models = new JSONArray().put(defaultModel);
            for (int m = 0; m < models.length(); m++) {
                String modelId = models.optString(m, "").trim();
                if (!modelId.isEmpty()) {
                    options.add(new ModelOption(id, name, provider, modelId, protocol, online));
                }
            }
        }
        options.sort((left, right) -> Boolean.compare(right.computer(), left.computer()));
        return options;
    }

    private void failAll(String message) {
        List<ModelsListener> lists = new ArrayList<>(pendingLists.values());
        pendingLists.clear();
        for (ModelsListener listener : lists) activity.runOnUiThread(() -> listener.onError(message));
        List<PendingComplete> completes = new ArrayList<>(pendingCompletes.values());
        pendingCompletes.clear();
        JSONObject failed = errorFrame("relay_disconnected");
        for (PendingComplete pending : completes) {
            pending.response = failed;
            pending.latch.countDown();
        }
    }

    private static LocalAgentRunner.Provider parseProtocol(String raw) {
        if ("ANTHROPIC".equals(raw)) return LocalAgentRunner.Provider.ANTHROPIC;
        if ("OPENAI_RESPONSES".equals(raw)) return LocalAgentRunner.Provider.OPENAI_RESPONSES;
        if ("OPENAI_COMPATIBLE".equals(raw)) return LocalAgentRunner.Provider.OPENAI_COMPATIBLE;
        return null;
    }

    private static JSONObject errorFrame(String code) {
        try { return new JSONObject().put("ok", false).put("error", code); }
        catch (JSONException impossible) { return new JSONObject(); }
    }

    static String friendlyError(String code) {
        if ("account_login_required".equals(code) || "account_mismatch".equals(code))
            return "请先登录 AI Anywhere 团队账号后再使用线上模型。";
        if ("phone_model_list_timeout".equals(code))
            return "模型列表读取超时，请刷新列表重试。";
        if ("relay_disconnected".equals(code) || "relay_request_interrupted".equals(code))
            return "AI Anywhere 中继连接已中断，请稍后重试。";
        if ("unsupported_relay_action".equals(code))
            return "当前线上 AI Anywhere 服务端版本暂不支持手机 Agent 中继代理，请先更新服务端。";
        if ("agent_channel_not_found".equals(code) || "agent_channel_disabled".equals(code))
            return "该 AI Anywhere 模型渠道已被禁用或移除，请重新选择模型。";
        if ("agent_model_not_in_list".equals(code))
            return "该渠道的模型列表已更新，请重新选择模型。";
        if ("phone_model_offline".equals(code))
            return "电脑连接器已离线，请在电脑上启动连接器，恢复在线后再试。";
        if ("phone_model_connection_pending".equals(code))
            return "正在建立到所选电脑的连接，请等电脑连接完成后重试。";
        if ("phone_model_not_available".equals(code) || "phone_model_unavailable".equals(code))
            return "该模型已不可用，请刷新模型列表，重新选择这台电脑上的模型。";
        if ("phone_model_auth_required".equals(code))
            return "电脑模型需要登录或授权，请在该电脑的 Codex 或 agy 中完成登录后重试。";
        if ("account_forbidden".equals(code))
            return "当前团队账号无权使用这个模型通道，请确认设备授权。";
        if ("phone_model_timeout".equals(code))
            return "电脑模型未在时限内返回，请检查电脑连接和模型服务状态。";
        if ("phone_model_busy".equals(code))
            return "电脑模型正在处理另一条请求，请等它完成后重试。";
        if ("phone_model_media_unsupported".equals(code))
            return "电脑连接器未接收这份图像。请更新该电脑的 AI Anywhere 连接器并确认所选模型支持看图。";
        if ("phone_model_attachment_limit".equals(code))
            return "所选页面超过电脑模型的附件上限，请减少页数或缩小图片后重试。";
        if ("phone_model_invalid_request".equals(code))
            return "电脑连接器无法处理本次输入，请缩短对话或精简附件后重试。";
        if ("phone_model_invalid_tools".equals(code))
            return "电脑连接器无法识别手机发来的工具定义，请更新 App 和电脑连接器。";
        if ("phone_model_invalid_output".equals(code))
            return "电脑模型的回复格式有误，请重试或选择其他模型。";
        if ("phone_model_no_final_text".equals(code))
            return "电脑模型结束了任务，但没有返回文字，请重试或更换模型。";
        if ("phone_model_runtime_unsupported".equals(code))
            return "电脑上的智能体版本不支持模型调用，请更新电脑上的 Codex 或 agy。";
        if ("phone_model_seed_failed".equals(code))
            return "电脑上的 Codex 未能启动测试会话，请检查该电脑的 Codex 登录和服务状态。";
        if ("phone_model_runtime_failed".equals(code))
            return "电脑上的智能体运行失败，请检查电脑端的登录状态和模型服务。";
        if ("phone_model_unsupported_input".equals(code))
            return "该电脑模型不支持本次输入或工具格式，请改用支持它的模型。";
        if ("phone_agent_payload_too_large".equals(code))
            return "本次输入超过中继请求的大小上限，请缩小图片或减少附带资料后重试。";
        if ("agent_api_timeout".equals(code))
            return "AI Anywhere 中继调用上游模型超时，请稍后重试。";
        if ("agent_api_response_too_large".equals(code))
            return "上游模型响应超过大小上限，已停止读取。";
        if ("agent_api_invalid_response".equals(code))
            return "上游模型返回了无效的 JSON 响应。";
        if ("agent_api_unavailable".equals(code))
            return "AI Anywhere 服务端暂时无法连接上游模型服务，请稍后重试。";
        return "AI Anywhere 中继请求失败：" + code;
    }
}
