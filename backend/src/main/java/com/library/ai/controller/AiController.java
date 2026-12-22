package com.library.ai.controller;

import com.library.common.PageResult;
import com.library.common.Result;
import com.library.common.exception.BusinessException;
import com.library.ai.dto.AiBatchConfirmRequest;
import com.library.ai.dto.AiBatchDeleteRequest;
import com.library.ai.dto.AiCancelRequest;
import com.library.ai.dto.AiCardDecisionRequest;
import com.library.ai.dto.AiChatRequest;
import com.library.ai.dto.AiConfirmRequest;
import com.library.ai.dto.AiMessagePageVo;
import com.library.ai.dto.AiResumeRequest;
import com.library.ai.dto.BatchConfirmResultVo;
import com.library.ai.dto.BranchSiblingsVo;
import com.library.ai.dto.PendingInteractionVo;
import com.library.ai.chat.entity.AiConversation;
import com.library.ai.chat.entity.AiMessage;
import com.library.ai.chat.mapper.AiConversationMapper;
import com.library.ai.chat.mapper.AiMessageMapper;
import com.library.security.CurrentUser;
import com.library.ai.chat.AiService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import com.library.ai.confirm.AiConfirmService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * AI 对话控制器
 */
@Tag(name = "AI 助手", description = "AI 对话：会话/消息管理、SSE 流式对话、写操作授权确认、分支管理")
@RestController
@RequestMapping("/ai")
public class AiController {

    @Autowired
    private AiConversationMapper conversationMapper;

    @Autowired
    private AiMessageMapper messageMapper;

    @Autowired
    private AiService aiService;

    @Autowired
    private ObjectMapper objectMapper;

    /**
     * 会话列表
     */
    @Operation(summary = "会话列表", description = "当前用户的全部会话（含权限档位，不含已删除）")
    @GetMapping("/conversation/list")
    public Result<PageResult<AiConversation>> conversationList() {
        CurrentUser cu = CurrentUser.get();
        List<AiConversation> list = conversationMapper.selectByUserId(cu.getUserId());
        return Result.success(new PageResult<>(list, list.size()));
    }

    /**
     * 消息列表（窗口分页：按 id 游标向后翻页，先取最新一页，向上滚动加载更早）
     *
     * @param conversationId 会话 ID
     * @param beforeId      游标：传最老已加载消息的 id 返回更早一页；为空则取最新一页
     * @param pageSize      每页条数，默认 20
     */
    @Operation(summary = "消息列表",
            description = "游标分页：beforeId 传最老已加载消息的 id 返回更早一页，为空取最新一页；"
                    + "隐藏机制消息（系统回执/续跑）不返回；hasMore 表示可能还有更早消息。仅本人会话可查。")
    @GetMapping("/message/list")
    public Result<AiMessagePageVo> messageList(
            @Parameter(description = "会话 ID") @RequestParam Long conversationId,
            @Parameter(description = "游标：传最老已加载消息的 id 返回更早一页；为空取最新一页")
            @RequestParam(required = false) Long beforeId,
            @Parameter(description = "每页条数，默认 20，上限 100") @RequestParam(defaultValue = "20") int pageSize) {
        // 归属校验：会话不存在或非本人会话一律拒绝（管理员亦只读自己的会话，与全站无跨用户读入口保持一致）
        AiConversation conv = conversationMapper.selectById(conversationId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        CurrentUser cu = CurrentUser.get();
        if (conv.getUserId() == null || !conv.getUserId().equals(cu.getUserId())) {
            throw new BusinessException(403, "无权查看该会话消息");
        }
        // 分页钳制：防止一次拉取过大分页拖垮查询
        pageSize = Math.max(1, Math.min(pageSize, 100));
        // M10：过滤 hidden 机制消息（[系统回执]/[系统续跑]），对齐 ZCode 的 internal 不进 UI
        List<AiMessage> list = messageMapper.selectVisibleHistoryPage(conversationId, beforeId, pageSize);
        int total = messageMapper.countVisibleByConversationId(conversationId);
        // hasMore：本页满页即可能还有更早消息；前端亦可用 loadedCount < total 判定
        AiMessagePageVo data = new AiMessagePageVo();
        data.setList(list);
        data.setTotal(total);
        data.setHasMore(list.size() == pageSize);
        return Result.success(data);
    }

    /**
     * 建议追问（done 后由前端单独拉取，不占用对话 SSE）
     */
    @Operation(summary = "生成建议追问", description = "基于会话最近消息生成最多 3 条建议追问，供最新回答下方展示；仅本人会话可查")
    @GetMapping("/conversation/{id}/followups")
    public Result<List<String>> followUps(@Parameter(description = "会话 ID") @PathVariable Long id) {
        AiConversation conv = conversationMapper.selectById(id);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        CurrentUser cu = CurrentUser.get();
        if (conv.getUserId() == null || !conv.getUserId().equals(cu.getUserId())) {
            throw new BusinessException(403, "无权查看该会话");
        }
        return Result.success(aiService.generateFollowUps(id));
    }

    /**
     * 创建新会话
     */
    @Operation(summary = "创建新会话", description = "标题初始为「新对话」，首条消息后自动生成标题")
    @PostMapping("/conversation/create")
    public Result<AiConversation> createConversation() {
        return Result.success(aiService.createConversation());
    }

    /**
     * 删除会话（含消息）
     */
    @Operation(summary = "删除会话", description = "软删除，含全部消息；仅本人会话可删")
    @DeleteMapping("/conversation/{id}")
    public Result<Void> deleteConversation(@Parameter(description = "会话 ID") @PathVariable Long id) {
        aiService.deleteConversation(id);
        return Result.success("已删除", null);
    }

    /**
     * 批量删除会话（多选管理）
     */
    @Operation(summary = "批量删除会话",
            description = "整批删除当前用户选中的会话及其消息；不存在的 ID 忽略，含他人会话时整批拒绝 403；返回实际删除数量")
    @PostMapping("/conversation/batch-delete")
    public Result<Integer> batchDeleteConversations(@Valid @RequestBody AiBatchDeleteRequest req) {
        int deleted = aiService.deleteConversations(req.getIds());
        return Result.success("已删除 " + deleted + " 个对话", deleted);
    }

    /**
     * 流式对话（SSE）
     * <p>
     * 事件流（完整列表）：thought（工具轮决策旁白）/ thinking（思维链增量）/
     * rag（知识库参考资料，含 sourceNo 引用编号）/ tool（工具调用状态，end 阶段带数据快照）/
     * card（去留待定的卡片定去留）/ confirm（写操作授权卡）/ batch_confirm（批量授权卡，batch 档位）/
     * layout（版面定稿，各卡片的最终偏移）/ delta（增量正文）/ final（消毒后最终正文替换）/
     * degrade（工具循环超限降级提示）/ notice（渠道故障转移提示）/
     * tool_result（授权执行结果，经会话通道推送）/
     * done（"[DONE]"，本轮结束；error 与超时收尾时也会补发）/ error（错误消息）/
     * followups（建议追问：done 后后台生成，JSON 字符串数组，最新回答下方的可点击 chips）。
     * <p>
     * 以上事件与前端 SSE 解析逻辑一一对应，新增事件类型需同步前端处理。
     */
    @Operation(summary = "流式对话（SSE）",
            description = "POST 返回 SSE 事件流。事件类型：thought/thinking/rag/tool/card/confirm/batch_confirm/"
                    + "layout/delta/final/degrade/notice/tool_result/done/error/followups，与前端解析一一对应；"
                    + "error 之后会补发 done。写操作不会直接执行，而是推送授权卡等待用户确认。")
    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@Valid @RequestBody AiChatRequest req) {
        return aiService.chat(req.getConversationId(), req.getContent(),
                Boolean.TRUE.equals(req.getContinuation()), req.getBranchGroupKey());
    }

    /**
     * 授权续跑（SSE）：用户处理完一轮的全部授权卡后调用，事件流与普通对话相同。
     * <p>
     * 服务端恢复被挂起那一轮的记忆（含工具调用与结果）、补上之后的系统回执，
     * 再以按回执生成的引导语让模型继续任务链；不落库用户消息。
     * done 载荷同普通对话：{userMessageId（被挂起那一轮的用户消息 id）, turnId, suspended}。
     */
    @Operation(summary = "授权续跑（SSE）",
            description = "恢复被授权卡挂起的那一轮并继续生成，事件流与 /ai/chat 相同。"
                    + "该轮已被恢复过返回 409；这条任务链的续跑次数达到上限返回 429；"
                    + "被挂起的那一轮已切到其他分支返回 409。仅本人会话可续跑。")
    @PostMapping(value = "/chat/resume", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter resumeChat(@Valid @RequestBody AiResumeRequest req) {
        return aiService.resumeChat(req.getConversationId(), req.getTurnId());
    }

    /**
     * 停止生成：取消会话当前正在进行的一轮。
     * <p>
     * 前端点「停止生成」时除断开 SSE 外还要调它——只断开连接的话，服务端的模型流会照常跑完。
     * 取消后：尚未执行的工具调用不再执行，本轮已弹出的授权卡作废，
     * 已生成的部分正文落库并带「（已停止生成）」标记，轨迹记为 cancelled。
     */
    @Operation(summary = "停止生成",
            description = "取消会话当前正在进行的一轮对话：未执行的工具调用不再执行、已弹出的授权卡作废、"
                    + "已生成的部分正文落库并标记为已停止。没有进行中的轮次时 cancelled=false。仅本人会话可取消。")
    @PostMapping("/chat/cancel")
    public Result<Map<String, Object>> cancelChat(@Valid @RequestBody AiCancelRequest req) {
        boolean cancelled = aiService.cancelChat(req.getConversationId());
        return Result.success(Map.of("cancelled", cancelled));
    }

    /**
     * A2：查询一轮对话的兄弟分支列表（编辑重发/重新生成的历史版本）。
     * 消息无分组时现场补建（懒初始化），前端据此渲染分支导航 « 2/3 »。
     */
    @Operation(summary = "分支列表", description = "查询一轮对话的兄弟分支（编辑重发/重新生成历史），消息无分组时懒初始化")
    @GetMapping("/message/{id}/branches")
    public Result<BranchSiblingsVo> branchSiblings(@Parameter(description = "用户消息 ID") @PathVariable Long id,
                                                   @Parameter(description = "会话 ID") @RequestParam Long conversationId) {
        CurrentUser cu = CurrentUser.get();
        Map<String, Object> data = aiService.branchSiblings(conversationId, cu.getUserId(), id);
        return Result.success(objectMapper.convertValue(data, BranchSiblingsVo.class));
    }

    /**
     * A2：切换一轮对话的激活分支。目标分支的 user 消息与其 assistant 回复置为激活，
     * 同组其余分支置为非激活；模型上下文与历史接口都按激活态过滤，切换即全局生效。
     */
    @Operation(summary = "切换激活分支", description = "同组其余分支置为非激活，模型上下文与历史查询均按激活态过滤")
    @PostMapping("/message/{id}/switch-branch")
    public Result<Void> switchBranch(@Parameter(description = "目标用户消息 ID") @PathVariable Long id,
                                     @Parameter(description = "会话 ID") @RequestParam Long conversationId,
                                     @Parameter(description = "分支分组标识") @RequestParam String groupKey) {
        CurrentUser cu = CurrentUser.get();
        aiService.switchBranch(conversationId, cu.getUserId(), groupKey, id);
        return Result.success("已切换", null);
    }

    /**
     * 确认执行写操作（授权卡「确认办理」按钮的回调）。
     * <p>
     * <b>只传令牌不传参数</b>：服务端按令牌中保存的原始参数执行，
     * 因此客户端无法篡改要执行的写操作内容。令牌一次性、60 秒过期。
     * <p>
     * applyToTurn 为 true 时，主操作执行后把<b>同一轮</b>里同工具、仍待确认的授权一并执行，
     * 逐项结果在返回值的 alsoConfirmed 里。范围由服务端按签发时记下的轮次判定，只限本轮已弹出的卡。
     *
     * @param req 令牌与目标工具名
     * @return 工具执行结果
     */
    @Operation(summary = "确认执行写操作",
            description = "授权卡「确认办理」的回调。只传令牌不传参数（服务端按令牌保存的原始参数执行，客户端无法篡改）；令牌一次性、60 秒过期。"
                    + "applyToTurn=true 时同一轮里同工具、仍待确认的授权一并执行，逐项结果在 alsoConfirmed 里。")
    @PostMapping("/confirm")
    public Result<Map<String, Object>> confirm(@Valid @RequestBody AiConfirmRequest req) {
        CurrentUser cu = CurrentUser.get();
        Map<String, Object> result = aiService.confirmWrite(req.getToken(), cu.getUserId(), req.getTool(),
                req.getConversationId(), Boolean.TRUE.equals(req.getApplyToTurn()));
        return Result.success(result);
    }

    /**
     * 批量授权确认（batch 档位授权卡的回调）。
     * <p>
     * 与单笔 confirm 同一安全模型：只回传批次令牌，服务端按保存的批次顺序逐项执行，
     * 逐项回报结果（部分失败不影响已成功项）。
     */
    @Operation(summary = "批量授权确认", description = "batch 档位授权卡的回调；按保存的批次顺序逐项执行，部分失败不影响已成功项")
    @PostMapping("/confirm/batch")
    public Result<BatchConfirmResultVo> confirmBatch(@Valid @RequestBody AiBatchConfirmRequest req) {
        CurrentUser cu = CurrentUser.get();
        Map<String, Object> data = aiService.confirmBatchWrite(
                req.getToken(), cu.getUserId(), req.getConversationId());
        return Result.success(objectMapper.convertValue(data, BatchConfirmResultVo.class));
    }

    /**
     * 授权卡决策回执（M9）：前端在用户对授权卡做出决策（确认/取消/过期/失败）后回传，
     * 服务端把决策态存入消息快照通道，历史消息据此重建只读授权卡。
     * 展示层记录：不执行任何写操作，写操作只能由 /ai/confirm 按令牌执行。
     */
    @Operation(summary = "授权卡决策回执",
            description = "用户对授权卡做出决策（确认/取消/过期/失败）后回传，仅做展示层记录，不执行任何写操作。")
    @PostMapping("/card-decision")
    public Result<Void> recordCardDecision(@Valid @RequestBody AiCardDecisionRequest req) {
        CurrentUser cu = CurrentUser.get();
        aiService.recordCardDecision(req.getConversationId(), cu.getUserId(), req.getDecision(),
                req.getTool(), req.getTitle(), req.getRows(), Boolean.TRUE.equals(req.getBatch()),
                req.getToken(), req.getAnchor());
        return Result.success("已记录", null);
    }

    /**
     * 会话待确认的授权请求（M10，对齐 ZCode pendingInteractions）。
     * 前端刷新/切页回来时据此恢复「等待确认」的授权卡。
     */
    @Autowired
    private com.library.ai.confirm.AiConfirmService aiConfirmService;

    @Operation(summary = "会话待确认的授权请求", description = "前端刷新/切页回来时据此恢复「等待确认」的授权卡；仅本人会话可查")
    @GetMapping("/conversation/{id}/pending")
    public Result<List<PendingInteractionVo>> pendingInteractions(@Parameter(description = "会话 ID") @PathVariable Long id) {
        AiConversation conv = conversationMapper.selectById(id);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        CurrentUser cu = CurrentUser.get();
        if (conv.getUserId() == null || !conv.getUserId().equals(cu.getUserId())) {
            throw new BusinessException(403, "无权查看该会话");
        }
        List<PendingInteractionVo> list = new java.util.ArrayList<>();
        for (com.library.ai.confirm.AiConfirmService.PendingConfirm pc
                : aiConfirmService.listPending(id, cu.getUserId())) {
            PendingInteractionVo item = new PendingInteractionVo();
            item.setToken(pc.token());
            item.setTool(pc.toolName());
            item.setTitle(pc.title());
            item.setRows(pc.rows() == null ? List.of() : pc.rows());
            // 剩余有效期按签发时刻实算：恢复出的卡片直接按真实剩余时间倒计时，而不是重新给满 60 秒
            item.setTtlSeconds((int) aiConfirmService.remainingSeconds(pc.createdAt()));
            item.setCreatedAt(pc.createdAt());
            item.setTurnId(pc.turnId());
            list.add(item);
        }
        return Result.success(list);
    }

    /**
     * 设置会话的写操作权限档位。
     * <p>
     * 仅会话本人可设置；auto（自动执行）档仅管理员可切换到——读者端动的是
     * 用户本人资产，保持逐笔确认不做放开。降档（任何档位切回 confirm）不受限。
     */
    @Operation(summary = "设置权限档位",
            description = "confirm 逐笔确认 / batch 批量授权 / auto 自动执行（所有写操作直接执行，不弹授权卡）；"
                    + "auto 仅管理员可切换到，降档不受限。仅会话本人可设置。")
    @PostMapping("/conversation/{id}/permission-mode")
    public Result<Void> setPermissionMode(@Parameter(description = "会话 ID") @PathVariable Long id,
                                          @Parameter(description = "权限档位：confirm/batch/auto") @RequestParam String mode) {
        CurrentUser cu = CurrentUser.get();
        aiService.setPermissionMode(id, cu.getUserId(), cu.getUserType(), mode);
        return Result.success("权限档位已更新", null);
    }
}
