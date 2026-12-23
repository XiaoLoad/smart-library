package com.library.ai.controller;

import com.library.ai.booklist.BookListAiService;
import com.library.ai.dto.BookListDraftVo;
import com.library.ai.dto.BookListGenerateRequest;
import com.library.common.Result;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 书单生成控制器：生成书单预览（服务端保存为对话草稿，返回 draftId），
 * 保存由读者确认后调用 POST /booklist/drafts/{id}/save 或 POST /booklist。
 * <p>
 * 仅读者可用；AI 生成属于 ai 模块，书单业务模块不感知 AI 存在。
 */
@Tag(name = "AI 书单生成", description = "根据借阅历史与馆藏候选生成书单预览（导读 + 阅读线），仅读者可用")
@RestController
@RequestMapping("/ai/booklist")
public class AiBookListController {

    @Autowired
    private BookListAiService bookListAiService;

    @Operation(summary = "生成 AI 书单预览",
            description = "根据当前读者的借阅历史、协同过滤候选与主题语义生成导读和阅读线；"
                    + "预览以草稿形式落库并返回 draftId/revision，支持对话内调整与保存；"
                    + "保存请调用 POST /booklist/drafts/{id}/save。仅读者可用，按用户限流。")
    @PostMapping("/generate")
    public Result<BookListDraftVo> generate(@Valid @RequestBody BookListGenerateRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (cu == null) {
            throw new BusinessException(401, "未登录或登录已失效");
        }
        if (cu.getUserType() == null || UserType.isAdminLevel(cu.getUserType())) {
            throw new BusinessException(403, "AI 书单生成仅面向读者开放");
        }
        return Result.success(bookListAiService.generateDraft(cu.getUserId(), req));
    }
}
