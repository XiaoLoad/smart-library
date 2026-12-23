package com.library.book.controller;

import com.library.common.EnabledStatus;
import com.library.common.Result;
import com.library.common.UserType;
import com.library.book.dto.CategoryAddRequest;
import com.library.book.dto.CategoryDeleteRequest;
import com.library.book.dto.CategoryStatusRequest;
import com.library.book.dto.CategoryUpdateRequest;
import com.library.book.entity.Category;
import com.library.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.library.book.service.CategoryService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 分类控制器
 */
@Tag(name = "分类管理", description = "图书分类的新增/编辑/删除与启用状态切换（管理员）")
@RestController
public class CategoryController {

    @Autowired
    private CategoryService categoryService;

    @Operation(summary = "新增分类（管理员）", description = "分类编码查重；不允许挂在已禁用的父分类下")
    @PostMapping("/category/add")
    public Result<Category> add(@Valid @RequestBody CategoryAddRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可新增分类");
        }
        Category category = categoryService.add(
                req.getCategoryName(),
                req.getCategoryCode(),
                req.getParentId(),
                req.getSortOrder()
        );
        return Result.success("新增成功", category);
    }

    @Operation(summary = "编辑分类（管理员）", description = "可改名称、排序与启用状态")
    @PostMapping("/category/update")
    public Result<Category> update(@Valid @RequestBody CategoryUpdateRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可编辑分类");
        }
        Category category = categoryService.update(req);
        return Result.success("更新成功", category);
    }

    @Operation(summary = "切换分类启用状态（管理员）",
            description = "禁用会级联禁用全部子分类；启用要求父链全部启用。返回受影响的分类数量。")
    @PostMapping("/category/status")
    public Result<Void> changeStatus(@Valid @RequestBody CategoryStatusRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可修改分类状态");
        }
        int affected = categoryService.changeStatus(req.getId(), req.getStatus());
        String message = req.getStatus() == EnabledStatus.ENABLED
                ? "已启用"
                : (affected > 1 ? "已禁用（含 " + (affected - 1) + " 个子分类）" : "已禁用");
        return Result.success(message, null);
    }

    @Operation(summary = "删除分类（管理员）", description = "删除含全部子孙分类；其下仍有图书时拒绝删除，需先迁移或删除图书")
    @PostMapping("/category/delete")
    public Result<Void> delete(@Valid @RequestBody CategoryDeleteRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可删除分类");
        }
        int affected = categoryService.delete(req.getId());
        String message = affected > 1
                ? "已删除（含 " + (affected - 1) + " 个子分类）"
                : "已删除";
        return Result.success(message, null);
    }
}
