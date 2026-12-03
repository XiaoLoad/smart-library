package com.library.ai.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.model.AiConfig;
import com.library.ai.model.AiModelFactory;
import com.library.ai.chat.entity.AiMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 建议追问服务（从 AiService 迁出）。
 * <p>
 * 职责域：基于会话最近历史生成 3 条建议追问（done 事件后后台异步调用）。
 * 生成失败静默返回空数组——追问是锦上添花功能，绝不影响主对话。
 */
@Service
public class AiFollowUpService {

    private static final Logger log = LoggerFactory.getLogger(AiFollowUpService.class);

    /** 建议追问：参考的历史消息条数（对齐 Open WebUI 的 MESSAGES:END:6） */
    private static final int FOLLOW_UP_HISTORY_MESSAGES = 6;
    /** 建议追问：最多返回条数 */
    private static final int FOLLOW_UP_MAX_COUNT = 3;
    /** 建议追问：单条最大字符数（过长说明模型没按「短句」要求输出，宁可丢弃） */
    private static final int FOLLOW_UP_MAX_LEN = 60;

    @Autowired private AiModelFactory aiModelFactory;
    @Autowired private AiSessionService aiSessionService;
    @Autowired private ObjectMapper objectMapper;

    /**
     * 建议追问生成：基于会话最近的历史消息，站在用户视角推测 3 条最可能的下一步提问。
     *
     * @return 最多 3 条追问文本；无可生成条件（会话为空/最后一条不是 AI 回答/全部渠道失败）时返回空数组
     */
    public List<String> generateFollowUps(Long conversationId) {

        // 取最近 N 条纯文本消息：过滤机制消息（[系统续跑]/[系统回执] 等带方括号前缀的非用户话语），
        // 且最后一条必须是 AI 回答——用户刚提问还没回答时没有「下一步追问」可言
        List<AiMessage> visible = new ArrayList<>();
        for (AiMessage m : aiSessionService.loadHistory(conversationId)) {
            String content = m.getContent();
            if (content == null || content.isBlank()) continue;
            if (!"user".equalsIgnoreCase(m.getRole()) && !"assistant".equalsIgnoreCase(m.getRole())) continue;
            if (content.startsWith(AiSessionService.CONTINUATION_PREFIX) || content.startsWith("[系统回执]")) continue;
            visible.add(m);
        }
        if (visible.isEmpty() || !"assistant".equalsIgnoreCase(visible.get(visible.size() - 1).getRole())) {
            return List.of();
        }
        List<AiMessage> recent = visible.size() > FOLLOW_UP_HISTORY_MESSAGES
                ? visible.subList(visible.size() - FOLLOW_UP_HISTORY_MESSAGES, visible.size())
                : visible;
        StringBuilder historyText = new StringBuilder();
        for (AiMessage m : recent) {
            String content = m.getContent();
            // 单条超长截断：建议追问只需要主题语境，不必喂全文
            if (content.length() > 500) {
                content = content.substring(0, 500) + "…";
            }
            historyText.append("user".equalsIgnoreCase(m.getRole()) ? "用户：" : "助手：")
                    .append(content).append('\n');
        }

        // 逐渠道尝试（与主对话同一候选顺序），全部失败静默返回空数组
        List<AiConfig> candidates = aiModelFactory.orderedCandidates();
        boolean anyChannel = false;
        for (AiConfig cfg : candidates) {
            if (cfg.apiKey() == null || cfg.apiKey().isBlank()) continue;
            anyChannel = true;
            try {
                String answer = aiModelFactory.getOrBuildSyncModel(cfg).chat(FOLLOW_UP_PROMPT.formatted(historyText.toString()));
                List<String> result = parseFollowUps(answer);
                if (!result.isEmpty()) {
                    log.info("[AI] 建议追问生成成功：{} 条，渠道={}", result.size(), aiModelFactory.channelLabel(cfg));
                    return result;
                }
                // 输出解析为空：换下一个渠道再试，全部失败才静默返回空数组
                log.info("[AI] 建议追问输出解析为空，换渠道重试，当前渠道={}", aiModelFactory.channelLabel(cfg));
            } catch (Exception e) {
                log.warn("[AI] 建议追问生成失败，渠道={}：{}", aiModelFactory.channelLabel(cfg), aiModelFactory.truncateAttempt(e));
            }
        }
        if (!anyChannel) {
            log.warn("[AI] 建议跳过追问生成：无可用 AI 渠道");
        }
        return List.of();
    }

    /**
     * 建议追问 prompt（对齐 Open WebUI Follow-Up Generation Prompt 的中文版）：
     * 以用户视角生成可直接发送的下一条消息，输出 JSON 字符串数组。
     * 条数与 FOLLOW_UP_MAX_COUNT 保持一致（3），直接写死——避免双重 formatted
     * 时残留占位符在类初始化阶段抛 MissingFormatArgumentException。
     */
    private static final String FOLLOW_UP_PROMPT = """
            ### 任务：
            基于以下对话历史，站在「用户」的视角，推测用户接下来最可能自然提出的 3 个追问或指令。

            ### 要求：
            - 以用户对助手说话的口吻撰写，可直接作为下一条用户消息发送；
            - 简洁具体（不超过 20 字），与刚讨论的主题直接相关，不重复已覆盖的内容；
            - 这是图书馆借阅系统的 AI 助手：优先给出能直接执行的动作类建议（如借阅某本书、续借、查询记录、查罚款），
              其次才是开放性问题；
            - 使用与对话一致的语言（默认中文）；
            - 只输出 JSON 字符串数组本身，不要任何解释、markdown 代码块标记或其他文字。

            ### 输出格式：
            ["问题1", "问题2", "问题3"]

            ### 对话历史：
            %s
            """;

    /** 解析模型返回的 JSON 数组：容忍 ```json 围栏包裹，逐条修剪、去重、限量限长 */
    private List<String> parseFollowUps(String answer) {
        if (answer == null || answer.isBlank()) {
            return List.of();
        }
        String text = answer.trim();
        // 剥掉模型偶尔无视指令加上的 markdown 代码围栏
        if (text.startsWith("```")) {
            text = text.replaceFirst("^```(json)?\\s*", "").replaceFirst("```\\s*$", "").trim();
        }
        try {
            JsonNode node = objectMapper.readTree(text);
            if (!node.isArray()) {
                return List.of();
            }
            List<String> result = new ArrayList<>();
            for (JsonNode item : node) {
                String s = item.asText("").trim();
                if (s.isEmpty() || s.length() > FOLLOW_UP_MAX_LEN) continue;
                if (result.contains(s)) continue;
                result.add(s);
                if (result.size() >= FOLLOW_UP_MAX_COUNT) break;
            }
            return result;
        } catch (Exception e) {
            log.info("[AI] 建议追问输出解析失败：{}", aiModelFactory.truncateAttempt(e));
            return List.of();
        }
    }
}
