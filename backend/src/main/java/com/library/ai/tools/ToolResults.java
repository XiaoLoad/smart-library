package com.library.ai.tools;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工具入口的几种固定结果：写操作被门禁拒绝、本轮被用户停止。
 * 都与工具的正常返回（Map）同形，模型读到后知道操作没有执行、该结束回复。
 */
final class ToolResults {

    private ToolResults() {
    }

    /** 写操作被拒绝执行：没有登记为写工具，或授权门禁没有装配好 */
    static Map<String, Object> rejected(String message) {
        Map<String, Object> rejected = new LinkedHashMap<>();
        rejected.put("success", false);
        rejected.put("rejected", true);
        rejected.put("awaitingConfirm", false);
        rejected.put("message", message);
        return rejected;
    }

    /**
     * 本轮对话已被用户停止：工具没有执行，也没有发起授权。
     * 抛异常反而会被框架包装成错误文字回给模型，模型可能接着循环调用工具，所以照样返回结果。
     */
    static Map<String, Object> stopped() {
        Map<String, Object> stopped = new LinkedHashMap<>();
        stopped.put("success", false);
        stopped.put("cancelled", true);
        stopped.put("awaitingConfirm", false);
        stopped.put("message", "本轮对话已被用户停止，本操作未执行、也没有发起授权。请立即结束回复，不要再调用任何工具");
        return stopped;
    }
}
