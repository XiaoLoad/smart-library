package com.library.ai.confirm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.chat.AiSessionService;
import com.library.ai.chat.AiSseSessionRegistry;
import com.library.ai.chat.AiTurnStateService;
import com.library.ai.tools.AiToolGateway;
import com.library.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * AI 授权执行服务（从 AiService 迁出）。
 * <p>
 * 职责域：授权卡「确认办理」回调的执行入口——消费令牌、按服务端保存的原始参数
 * 执行写操作、结果推送（tool_result 事件）与系统回执落库（确认续跑）。
 * <p>
 * 关键安全点：客户端只回传令牌，不回传参数。参数始终取自服务端保存的副本，
 * 不存在「用户改一下参数就借了别的书」的可能。
 * <p>
 * M9 的 recordCardDecision（授权卡决策回执落库）同样属于授权域，一并迁入。
 */
@Slf4j
@Service
public class AiConfirmationExecutor {

    @Autowired private AiConfirmService aiConfirmService;
    @Autowired private AiBatchConfirmService aiBatchConfirmService;
    @Autowired private AiToolGateway aiToolGateway;
    @Autowired private AiSessionService aiSessionService;
    @Autowired private ObjectMapper objectMapper;

    /**
     * 执行用户已确认的写操作（授权卡「确认办理」按钮的回调入口）。
     * <p>
     * 流程：消费令牌（一次性、校验过期/用户/摘要）→ 按令牌中保存的原始参数执行工具
     * → 把工具真实结果回填给模型，由模型基于真实返回生成最终回答。
     *
     * @param token    授权令牌
     * @param userId   当前登录用户
     * @param toolName 待执行的工具名
     * @param conversationId 当前会话 ID（令牌签发时绑定；null 跳过会话校验，兼容旧客户端）
     * @return 工具执行结果；令牌无效时抛出业务异常（前端提示原因）
     */
    public Map<String, Object> confirmWrite(String token, Long userId, String toolName, Long conversationId) {
        return confirmWrite(token, userId, toolName, conversationId, false);
    }

    /**
     * 执行用户已确认的写操作（支持「本轮其余同类授权一并确认」）。
     *
     * @param applyToTurn true 时主操作执行后，把同一轮、同一工具、仍待确认的其余授权一并执行，
     *                    逐项结果放进返回值的 alsoConfirmed。范围只限本轮已弹出的卡，不跨轮放行
     */
    public Map<String, Object> confirmWrite(String token, Long userId, String toolName,
                                            Long conversationId, boolean applyToTurn) {
        AiConfirmService.PendingConfirm pc = aiConfirmService.consume(token, userId, toolName, conversationId);
        if (pc == null) {
            throw new BusinessException(400, "授权已失效或已被处理，请重新发起该操作");
        }
        // 按令牌中保存的原始参数执行，忽略任何外部传入的参数
        Map<String, Object> args = pc.args();
        Object result = aiToolGateway.executeConfirmed(userId, pc.toolName(), args);
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) result;
        // M8 确认续跑：把执行结果落库为系统回执。用户处理完本轮全部授权后，
        // 前端调续跑接口，服务端把回执补进被挂起那一轮的记忆，模型据此继续任务链
        if (conversationId != null) {
            persistConfirmOutcome(conversationId, pc.toolName(), map, pc.token());
        }
        Map<String, Object> out = new java.util.LinkedHashMap<>(map);
        // 本轮同类一并确认放在主操作之后：主操作抛错就不会走到这里，兄弟卡保持待确认
        if (applyToTurn) {
            out.put("alsoConfirmed", confirmSiblings(pc, userId, conversationId));
        }
        return out;
    }

    /**
     * 兄弟授权逐项执行：单项失败不影响其余（与批量授权同一口径），结果按令牌逐项回报，
     * 前端据此把对应的卡原地更新为结果态。
     */
    private List<Map<String, Object>> confirmSiblings(AiConfirmService.PendingConfirm primary,
                                                      Long userId, Long conversationId) {
        List<Map<String, Object>> items = new ArrayList<>();
        List<AiConfirmService.PendingConfirm> siblings = aiConfirmService.consumeSiblings(
                primary.turnId(), userId, primary.toolName(), conversationId);
        for (AiConfirmService.PendingConfirm sibling : siblings) {
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("token", sibling.token());
            item.put("title", sibling.title());
            try {
                Object result = aiToolGateway.executeConfirmed(userId, sibling.toolName(), sibling.args());
                @SuppressWarnings("unchecked")
                Map<String, Object> r = (Map<String, Object>) result;
                item.put("success", Boolean.TRUE.equals(r.get("success")));
                item.put("message", r.get("message"));
                if ("saveBookListDraft".equals(sibling.toolName())) {
                    // 同轮多张保存卡一并确认时，前端靠这些字段同步每份草稿的已保存态
                    item.put("draftId", r.get("draftId"));
                    item.put("listId", r.get("listId"));
                    item.put("bookListTitle", r.get("title"));
                    item.put("completedCount", r.get("completedCount"));
                }
                if (conversationId != null) {
                    persistConfirmOutcome(conversationId, sibling.toolName(), r, sibling.token());
                }
            } catch (Exception e) {
                item.put("success", false);
                item.put("message", e.getMessage() == null ? "执行失败" : e.getMessage());
            }
            items.add(item);
        }
        return items;
    }

    /**
     * 执行已确认的批量授权：按批次内顺序逐项执行，逐项回报结果。
     * <p>
     * 各项独立 try-catch：某项业务失败（如该书已借出）不影响其余项，
     * 汇总结构对齐 BorrowService.batchProcess 的 PickResultVo 风格，前端可统一渲染。
     */
    public Map<String, Object> confirmBatchWrite(String token, Long userId, Long conversationId) {
        AiBatchConfirmService.PendingBatch pb = aiBatchConfirmService.consume(token, userId, conversationId);
        if (pb == null) {
            throw new BusinessException(400, "批量授权已失效或已被处理，请重新发起该操作");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        int success = 0;
        for (AiBatchConfirmService.BatchItem item : pb.items()) {
            Map<String, Object> r = new java.util.LinkedHashMap<>();
            r.put("tool", item.toolName());
            r.put("title", item.title());
            try {
                Object result = aiToolGateway.executeConfirmed(userId, item.toolName(), item.args());
                @SuppressWarnings("unchecked")
                Map<String, Object> map = (Map<String, Object>) result;
                r.putAll(map);
                if (Boolean.TRUE.equals(map.get("success"))) {
                    success++;
                }
            } catch (Exception e) {
                r.put("success", false);
                r.put("message", e.getMessage() == null ? "执行失败" : e.getMessage());
            }
            results.add(r);
        }
        Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("success", success == results.size());
        summary.put("total", results.size());
        summary.put("successCount", success);
        summary.put("failCount", results.size() - success);
        summary.put("results", results);
        summary.put("message", "批量办理完成：成功 " + success + " 项，失败 " + (results.size() - success) + " 项");
        // M8 确认续跑：批量结果同样落库为系统回执，前端续跑后模型可核对剩余任务
        if (conversationId != null) {
            persistConfirmOutcome(conversationId, "adminCounterProcessBatch", summary, token);
        }
        return summary;
    }

    /**
     * M10：工具执行结果 SSE 推送。
     * <p>
     * 确认执行完成后把结果摘要以 tool_result 事件推给前端，前端据此把对应授权卡
     * 原地更新为终态（success/error），结果内联在卡片上，替代旧的回执文字气泡。
     * <p>
     * 推送方式：确认接口不在 SSE 流内（独立 POST），SSE 通道此时可能已关闭，
     * 因此走 AiSseSessionRegistry 的会话级通道；找不到活跃通道时静默放弃——
     * 确认接口本身的返回值已携带结果，前端兜底用它更新卡片。
     */
    public void pushToolResult(Long conversationId, String toolName, boolean success,
                               Map<String, Object> result, String token) {
        try {
            SseEmitter emitter = AiSseSessionRegistry.get(conversationId);
            if (emitter == null) {
                return;
            }
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            // token 用于前端精确匹配是哪一张授权卡（同轮可能有多张同名工具的卡）
            payload.put("token", token);
            payload.put("tool", toolName);
            payload.put("success", success);
            Object msg = result.get("message");
            if (msg != null) {
                payload.put("message", str(msg, ""));
            }
            if (result.get("results") instanceof List<?> results) {
                payload.put("results", results);
            }
            if (result.get("successCount") instanceof Integer sc) {
                payload.put("successCount", sc);
            }
            if (result.get("failCount") instanceof Integer fc) {
                payload.put("failCount", fc);
            }
            // 保存书单（saveBookListDraft）等结果的前端同步字段：前端据此把对应草稿预览卡切到已保存态
            if (result.get("draftId") != null) {
                payload.put("draftId", result.get("draftId"));
            }
            if (result.get("listId") != null) {
                payload.put("listId", result.get("listId"));
            }
            if (result.get("title") != null) {
                payload.put("title", result.get("title"));
            }
            if (result.get("totalCount") != null) {
                payload.put("totalCount", result.get("totalCount"));
            }
            if (result.get("completedCount") != null) {
                payload.put("completedCount", result.get("completedCount"));
            }
            sendQuietly(emitter, SseEmitter.event().name("tool_result")
                    .data(objectMapper.writeValueAsString(payload)));
        } catch (Exception e) {
            // 推送失败不影响确认返回；前端用 confirm 接口返回值兜底
            log.debug("[AI] tool_result 推送跳过/失败 conversationId={}: {}",
                    conversationId, e.getMessage());
        }
    }

    /**
     * M8 确认续跑：把授权执行结果落库为一条助手消息（模型下一轮可见的历史）。
     * <p>
     * 落库为 assistant 角色而非伪造 user 消息：避免历史里出现用户没说过的话；
     * 内容是「系统回执」式的中性陈述（做了什么 + 结果如何），模型据此判断
     * 任务链剩余步骤，且不会把回执当成用户的新指令。
     * <p>
     * 续跑时这些回执会被补进恢复的记忆，服务端也按它们统计成功、取消的数量来生成引导语
     * （见 AiTurnStateService#buildGuide），所以措辞里的「结果：成功/失败」「用户已取消」不要随意改。
     */
    private void persistConfirmOutcome(Long conversationId, String toolName, Map<String, Object> result,
                                       String token) {
        try {
            boolean success = Boolean.TRUE.equals(result.get("success"));
            StringBuilder sb = new StringBuilder(AiTurnStateService.RECEIPT_PREFIX + " 写操作已完成执行。");
            sb.append("工具：").append(toolName).append("；结果：").append(success ? "成功" : "失败").append("。");
            Object msg = result.get("message");
            if (msg != null && !str(msg, "").isBlank()) {
                sb.append("详情：").append(str(msg, ""));
            }
            // 逐项结果（批量办理时每条的成功/失败），供模型核对剩余任务
            if (result.get("results") instanceof List<?> results && !results.isEmpty()) {
                sb.append("；逐项：");
                for (Object r : results) {
                    if (r instanceof Map<?, ?> item) {
                        sb.append(item.get("borrowNo") != null ? item.get("borrowNo") : item.get("title"))
                          .append("=")
                          .append(Boolean.TRUE.equals(item.get("success")) ? "成功" : "失败")
                          .append(" ");
                    }
                }
            }
            sb.append("。请基于此结果继续处理用户任务链中的剩余步骤；若全部完成，请向用户汇总办理结果。");
            com.library.ai.chat.entity.AiMessage m = new com.library.ai.chat.entity.AiMessage();
            m.setConversationId(conversationId);
            m.setRole("assistant");
            m.setContent(sb.toString());
            // M10：机制消息对 UI 隐藏（模型历史仍可见，续跑上下文不丢）
            m.setVisibility("hidden");
            m.setCreateTime(LocalDateTime.now());
            messageMapper.insert(m);
            aiSessionService.evictMemory(conversationId);
            // M10：同步推 tool_result SSE 事件，前端把授权卡原地更新为结果态，
            // 不再显示回执文字气泡
            pushToolResult(conversationId, toolName, success, result, token);
        } catch (Exception e) {
            // 回执落库失败不影响本次确认返回；续跑时模型少一条上下文，用户可手动追问
            log.warn("[AI] 确认回执落库失败 conversationId={}: {}", conversationId, e.getMessage());
        }
    }

    private com.library.ai.chat.mapper.AiMessageMapper messageMapper;

    @Autowired
    public void setMessageMapper(com.library.ai.chat.mapper.AiMessageMapper messageMapper) {
        this.messageMapper = messageMapper;
    }

    /**
     * 用户取消授权时落一条回执。没有它，续跑的模型只看到「尚无成功回执的剩余项」，
     * 会把用户刚拒绝的操作再发一次授权卡。
     */
    private void persistCancelReceipt(Long conversationId, String toolName, String title) {
        try {
            com.library.ai.chat.entity.AiMessage m = new com.library.ai.chat.entity.AiMessage();
            m.setConversationId(conversationId);
            m.setRole("assistant");
            m.setContent(AiTurnStateService.RECEIPT_PREFIX + "用户已取消，未执行。工具：" + toolName
                    + (title == null || title.isBlank() ? "" : "；标题：" + title)
                    + "。本次授权请求未执行：本轮剩余步骤不要再为它重发授权；"
                    + "若用户在后续消息中再次明确要求办理，按新的请求重新调用写工具发起授权即可。");
            m.setVisibility("hidden");
            m.setCreateTime(LocalDateTime.now());
            messageMapper.insert(m);
            aiSessionService.evictMemory(conversationId);
        } catch (Exception e) {
            log.warn("[AI] 取消回执落库失败 conversationId={}: {}", conversationId, e.getMessage());
        }
    }

    /**
     * M9：把授权卡的决策态存入会话最新一条助手消息的快照通道，
     * 历史消息据此重建只读授权卡。pending 态不落库（刷新即失效是安全语义），
     * 仅记录已成事实的决策：confirmed / cancelled / expired / failed。
     * <p>
     * 追加到最后一条助手消息而非新建消息：卡片属于产生它的那轮回复的上下文。
     * 找不到助手消息（如首条消息授权且流未落库）时静默放弃——决策结果仍有
     * 系统回执文字记录，不丢事实。
     * <p>
     * anchor 是这张卡在回答正文里的位置（最终正文的字符偏移，由前端按定稿的版面回传）：
     * 历史消息据此把只读授权卡排回原处，没有则排在回答末尾。
     */
    public void recordCardDecision(Long conversationId, Long userId, String decision,
                                   String tool, String title, List<Map<String, String>> rows,
                                   boolean batch, String token, Integer anchor) {
        // 取消决策时同步作废服务端令牌：否则令牌存活期内刷新页面，
        // pendingInteractions 会把已取消的卡恢复成可点击的待确认卡
        boolean revoked = false;
        if ("cancelled".equalsIgnoreCase(decision) && token != null && !token.isBlank()) {
            revoked = batch ? aiBatchConfirmService.revoke(token) : aiConfirmService.revoke(token);
        }
        // 会话归属校验：只能给自己的会话记录（需查询会话归属）
        Long ownerId = aiSessionService.ownerUserId(conversationId);
        if (ownerId == null || !ownerId.equals(userId)) {
            return;
        }
        // 作废成功才落回执：续跑的模型要看到「这一项用户拒绝了」，否则会把它当成剩余项重新发卡
        if (revoked) {
            persistCancelReceipt(conversationId, batch ? "batch" : tool, title);
        }
        List<com.library.ai.chat.entity.AiMessage> history = aiSessionService.loadHistory(conversationId);
        com.library.ai.chat.entity.AiMessage target = null;
        for (int i = history.size() - 1; i >= 0; i--) {
            com.library.ai.chat.entity.AiMessage m = history.get(i);
            if ("assistant".equalsIgnoreCase(m.getRole())
                    // M10：跳过 hidden 的回执消息——它被历史接口过滤，快照挂在它上面
                    // 会跟着消失；决策卡属于用户可见的上一条正式回复
                    && !"hidden".equalsIgnoreCase(m.getVisibility())) {
                target = m;
                break;
            }
        }
        if (target == null) {
            return;
        }
        try {
            List<Map<String, Object>> snapshots = new ArrayList<>();
            if (target.getToolSnapshots() != null && !target.getToolSnapshots().isBlank()) {
                List<?> existing = objectMapper.readValue(target.getToolSnapshots(), List.class);
                for (Object o : existing) {
                    if (o instanceof Map<?, ?> m) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> copy = new java.util.LinkedHashMap<>((Map<String, Object>) m);
                        snapshots.add(copy);
                    }
                }
            }
            Map<String, Object> rec = new java.util.LinkedHashMap<>();
            rec.put("kind", "card_decision");
            rec.put("state", decision);
            rec.put("tool", tool);
            rec.put("title", title == null ? "" : title);
            rec.put("rows", rows == null ? List.of() : rows);
            rec.put("batch", batch);
            if (anchor != null) {
                rec.put("anchor", anchor);
            }
            rec.put("createTime", LocalDateTime.now().toString());
            snapshots.add(rec);
            messageMapper.updateToolSnapshots(target.getId(),
                    objectMapper.writeValueAsString(snapshots));
            aiSessionService.evictMemory(conversationId);
        } catch (Exception e) {
            // 展示层记录失败不影响主流程
            log.warn("[AI] 授权卡决策记录失败 conversationId={}: {}", conversationId, e.getMessage());
        }
    }

    private static void sendQuietly(SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (Exception ignored) {
            // 连接已断开，静默
        }
    }

    private String str(Object o, String def) {
        return o == null || o.toString().isBlank() ? def : o.toString();
    }
}
