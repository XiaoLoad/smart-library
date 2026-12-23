package com.library.booklist.controller;

import com.library.booklist.dto.BookListAddItemsRequest;
import com.library.booklist.dto.BookListAddResultVo;
import com.library.booklist.dto.BookListCreateRequest;
import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListDraftSaveRequest;
import com.library.booklist.dto.BookListOrderRequest;
import com.library.booklist.dto.BookListSummaryVo;
import com.library.booklist.dto.BookListUpdateRequest;
import com.library.booklist.service.BookListDraftService;
import com.library.booklist.service.BookListService;
import com.library.common.Result;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 读者书单控制器：书单 CRUD、书目管理与阅读线排序。
 * <p>
 * 仅面向读者（教师/学生）；管理员账号不开放。用户身份一律取自登录态，不接收前端传 userId。
 */
@Tag(name = "读者书单", description = "我的书单：创建/管理、收藏图书、阅读线与进度；仅读者可用")
@RestController
@RequestMapping("/booklist")
public class BookListController {

    @Autowired
    private BookListService bookListService;
    @Autowired
    private BookListDraftService bookListDraftService;

    @Operation(summary = "我的书单列表", description = "返回当前读者的全部书单摘要与阅读进度；传 bookId 时附带 containsBook 标记")
    @GetMapping("/list")
    public Result<List<BookListSummaryVo>> list(
            @Parameter(description = "可选：判断该书是否已在各书单中") @RequestParam(required = false) Long bookId) {
        Long userId = requireReader().getUserId();
        return Result.success(bookListService.listMine(userId, bookId));
    }

    @Operation(summary = "书单详情", description = "返回导读、阅读线阶段与书目、实时阅读进度与下一本推荐；仅本人可查")
    @GetMapping("/{id}")
    public Result<BookListDetailVo> detail(@Parameter(description = "书单 ID") @PathVariable Long id) {
        Long userId = requireReader().getUserId();
        return Result.success(bookListService.detail(userId, id));
    }

    @Operation(summary = "创建书单", description = "手动创建或保存 AI 预览；服务端校验图书存在且在架，并提示已读过的书直接计入完成")
    @PostMapping
    public Result<BookListDetailVo> create(@Valid @RequestBody BookListCreateRequest req) {
        Long userId = requireReader().getUserId();
        BookListDetailVo vo = bookListService.create(userId, req);
        String msg = vo.getCompletedCount() != null && vo.getCompletedCount() > 0
                ? "书单已创建，其中 " + vo.getCompletedCount() + " 本你已读过，将直接计入完成"
                : "书单已创建";
        return Result.success(msg, vo);
    }

    @Operation(summary = "保存 AI 书单草稿", description = "把服务端保存的 AI 书单草稿保存为正式书单；重复保存幂等返回已保存书单，仅本人且仅读者可用")
    @PostMapping("/drafts/{id}/save")
    public Result<BookListDetailVo> saveDraft(@Parameter(description = "书单草稿 ID") @PathVariable Long id,
                                              @Valid @RequestBody(required = false) BookListDraftSaveRequest req) {
        Long userId = requireReader().getUserId();
        BookListDetailVo vo = bookListDraftService.saveDraft(userId, id,
                req == null ? null : req.getTitle(), req == null ? null : req.getDescription());
        String msg = vo.getCompletedCount() != null && vo.getCompletedCount() > 0
                ? "书单已保存，其中 " + vo.getCompletedCount() + " 本你已读过，将直接计入完成"
                : "书单已保存";
        return Result.success(msg, vo);
    }

    @Operation(summary = "修改书单信息", description = "修改标题、简介与导读")
    @PutMapping("/{id}")
    public Result<BookListDetailVo> update(@Parameter(description = "书单 ID") @PathVariable Long id,
                                           @Valid @RequestBody BookListUpdateRequest req) {
        Long userId = requireReader().getUserId();
        return Result.success("书单已更新", bookListService.update(userId, id, req));
    }

    @Operation(summary = "删除书单", description = "删除书单及其阶段、条目；仅本人可删")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@Parameter(description = "书单 ID") @PathVariable Long id) {
        Long userId = requireReader().getUserId();
        bookListService.delete(userId, id);
        return Result.success("书单已删除", null);
    }

    @Operation(summary = "批量添加图书", description = "向指定阶段追加图书；已存在的书幂等跳过，返回实际新增数与历史已读提示")
    @PostMapping("/{id}/items")
    public Result<BookListAddResultVo> addItems(@Parameter(description = "书单 ID") @PathVariable Long id,
                                                @Valid @RequestBody BookListAddItemsRequest req) {
        Long userId = requireReader().getUserId();
        BookListAddResultVo vo = bookListService.addItems(userId, id, req);
        String msg = vo.getAddedCount() == 0 ? "所选图书均已在书单中" : "已加入书单";
        if (vo.getAlreadyReadBookIds() != null && !vo.getAlreadyReadBookIds().isEmpty()) {
            msg += "，其中 " + vo.getAlreadyReadBookIds().size() + " 本你已读过，将直接计入完成";
        }
        return Result.success(msg, vo);
    }

    @Operation(summary = "移除书目", description = "从书单移除一本书；仅本人可操作")
    @DeleteMapping("/{id}/items/{itemId}")
    public Result<Void> removeItem(@Parameter(description = "书单 ID") @PathVariable Long id,
                                   @Parameter(description = "条目 ID") @PathVariable Long itemId) {
        Long userId = requireReader().getUserId();
        bookListService.removeItem(userId, id, itemId);
        return Result.success("已从书单移除", null);
    }

    @Operation(summary = "保存阅读线与顺序", description = "更新阶段名称/目标及全部条目的阶段归属与顺序；请求必须覆盖书单当前全部阶段与条目")
    @PutMapping("/{id}/order")
    public Result<BookListDetailVo> reorder(@Parameter(description = "书单 ID") @PathVariable Long id,
                                            @Valid @RequestBody BookListOrderRequest req) {
        Long userId = requireReader().getUserId();
        bookListService.reorder(userId, id, req);
        return Result.success("阅读线顺序已保存", bookListService.detail(userId, id));
    }

    /** 仅读者（教师/学生）可用；管理员返回 403 */
    private CurrentUser requireReader() {
        CurrentUser cu = CurrentUser.get();
        if (cu == null) {
            throw new BusinessException(401, "未登录或登录已失效");
        }
        if (cu.getUserType() == null || UserType.isAdminLevel(cu.getUserType())) {
            throw new BusinessException(403, "书单功能仅面向读者开放");
        }
        return cu;
    }
}
