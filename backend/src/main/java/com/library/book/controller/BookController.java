package com.library.book.controller;

import com.library.common.EnabledStatus;
import com.library.common.PageResult;
import com.library.common.Result;
import com.library.common.UserType;
import com.library.book.dto.BookAddRequest;
import com.library.book.dto.BookStatusRequest;
import com.library.book.dto.BookUpdateRequest;
import com.library.book.entity.Book;
import com.library.book.mapper.BookMapper;
import com.library.security.CurrentUser;
import com.library.book.service.BookService;
import com.library.book.service.CategoryService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import com.library.book.entity.Category;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 图书控制器
 */
@Tag(name = "图书管理", description = "图书检索、详情、新增/编辑、上下架与分类树")
@RestController
public class BookController {

    @Autowired
    private BookService bookService;

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private BookMapper bookMapper;

    @Operation(summary = "图书列表",
            description = "读者恒只返回在架图书；管理员可按 status 过滤（1 在架 / 0 下架，不传=全部，含已下架）。"
                    + "categoryId 会递归包含其全部子分类。")
    @GetMapping("/book/list")
    public Result<PageResult<Book>> list(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") int page,
            @Parameter(description = "每页条数") @RequestParam(defaultValue = "10") int size,
            @Parameter(description = "关键词（书名/作者/ISBN 等模糊搜索）") @RequestParam(required = false) String keyword,
            @Parameter(description = "分类 ID（递归包含全部子分类）") @RequestParam(required = false) Long categoryId,
            @Parameter(description = "状态：1-在架，0-下架；不传=全部（仅管理员可用）") @RequestParam(required = false) Integer status) {
        // 管理员：status 传 1/0 精确过滤，不传则看全部（含已下架，否则下架后无法重新上架）；
        // 读者：无论传什么都只能在架图书（恒 1），避免越权看到下架馆藏。
        // 注意：两分支必须同为 Integer——若写成 `... ? status : 1`，三元表达式会做数值提升
        // 把 Integer 分支拆箱成 int，管理端不传 status 时对 null 拆箱即 NPE。
        Integer effectiveStatus = UserType.isAdminLevel(CurrentUser.get().getUserType())
                ? status : Integer.valueOf(EnabledStatus.ENABLED);
        return Result.success(bookService.list(page, size, keyword, categoryId, effectiveStatus));
    }

    /**
     * 图书详情（所有登录用户可见）
     */
    @Operation(summary = "图书详情")
    @GetMapping("/book/{id}")
    public Result<Book> detail(@Parameter(description = "图书 ID") @PathVariable Long id) {
        Book book = bookService.getById(id);
        if (book == null) {
            return Result.error(404, "图书不存在");
        }
        return Result.success(book);
    }

    @Operation(summary = "分类树", description = "返回完整分类树，每个分类含「自身+全部子孙」的图书数量")
    @GetMapping("/book/category/tree")
    public Result<List<com.library.book.entity.Category>> categoryTree() {
        return Result.success(categoryService.categoryTree());
    }

    @Operation(summary = "新增图书（管理员）", description = "ISBN 查重；分类及其祖先链须全部启用；初始状态在架、可借数=馆藏数")
    @PostMapping("/book/add")
    public Result<Book> add(@Valid @RequestBody BookAddRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可新增图书");
        }
        Book book = new Book();
        book.setTitle(req.getTitle());
        book.setAuthor(req.getAuthor());
        book.setIsbn(req.getIsbn());
        book.setPublisher(req.getPublisher());
        book.setCategoryId(req.getCategoryId());
        book.setLocation(req.getLocation());
        book.setPrice(req.getPrice());
        book.setCoverUrl(req.getCoverUrl());
        book.setDescription(req.getDescription());
        book.setTotalCount(req.getTotalCount());
        return Result.success("新增成功", bookService.add(book));
    }

    @Operation(summary = "编辑图书（管理员）", description = "ISBN 查重；馆藏数量增减会同步调整可借数（夹取到 [0, totalCount]）")
    @PostMapping("/book/update")
    public Result<Book> update(@Valid @RequestBody BookUpdateRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可编辑图书");
        }
        Book book = new Book();
        book.setId(req.getId());
        book.setTitle(req.getTitle());
        book.setAuthor(req.getAuthor());
        book.setIsbn(req.getIsbn());
        book.setPublisher(req.getPublisher());
        book.setCategoryId(req.getCategoryId());
        book.setLocation(req.getLocation());
        book.setPrice(req.getPrice());
        book.setCoverUrl(req.getCoverUrl());
        book.setDescription(req.getDescription());
        book.setTotalCount(req.getTotalCount());
        return Result.success("修改成功", bookService.update(book));
    }

    /**
     * 图书上下架（1上架 / 0下架）。
     * <p>
     * 下架而非删除：历史借阅记录对图书有外键引用，物理删除不可行；
     * 下架后图书从读者列表与 AI 检索中消失，且可随时重新上架。
     * 仍有图书在读者手上时下架会被拒绝（需先全部收回）。
     */
    @Operation(summary = "图书上下架（管理员）",
            description = "下架不删数据，可随时重新上架；仍有图书在读者手上（未归还）时下架被拒绝，需先全部收回。")
    @PostMapping("/book/status")
    public Result<Book> changeStatus(@Valid @RequestBody BookStatusRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可上下架图书");
        }
        Book book = bookService.changeStatus(req.getId(), req.getStatus());
        return Result.success(req.getStatus() == EnabledStatus.ENABLED ? "已上架" : "已下架", book);
    }
}
