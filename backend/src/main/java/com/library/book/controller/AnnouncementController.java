package com.library.book.controller;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.library.common.EnabledStatus;
import com.library.common.PageClamp;
import com.library.common.PageResult;
import com.library.common.Result;
import com.library.common.UserType;
import com.library.book.dto.AnnouncementAddRequest;
import com.library.common.IdRequest;
import com.library.book.entity.Announcement;
import com.library.book.mapper.AnnouncementMapper;
import com.library.user.mapper.UserMapper;
import com.library.security.CurrentUser;
import com.library.user.entity.User;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 公告控制器
 */
@Tag(name = "馆内公告", description = "公告的查询与发布管理；发布/删除/置顶仅管理员")
@RestController
@RequestMapping("/announcement")
public class AnnouncementController {

    @Autowired
    private AnnouncementMapper announcementMapper;

    @Autowired
    private UserMapper userMapper;

    @Operation(summary = "公告列表（分页）")
    @GetMapping("/list")
    public Result<PageResult<Announcement>> list(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") int page,
            @Parameter(description = "每页条数") @RequestParam(defaultValue = "10") int size) {
        PageHelper.startPage(PageClamp.page(page), PageClamp.size(size));
        List<Announcement> list = announcementMapper.selectList();
        PageInfo<Announcement> info = new PageInfo<>(list);
        return Result.success(new PageResult<>(info.getList(), info.getTotal()));
    }

    @Operation(summary = "公告详情")
    @GetMapping("/detail")
    public Result<Announcement> detail(@Parameter(description = "公告 ID") @RequestParam Long id) {
        Announcement a = announcementMapper.selectById(id);
        if (a == null) {
            return Result.error(400, "公告不存在");
        }
        return Result.success(a);
    }

    @Operation(summary = "发布公告（管理员）", description = "发布后立即对所有用户可见；置顶由 top 字段控制")
    @PostMapping("/add")
    public Result<Announcement> add(@Valid @RequestBody AnnouncementAddRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可发布公告");
        }
        User user = userMapper.selectById(cu.getUserId());
        Announcement a = new Announcement();
        a.setTitle(req.getTitle());
        a.setContent(req.getContent());
        a.setPublisherId(cu.getUserId());
        a.setPublisherName(user.getRealName());
        a.setTop(Boolean.TRUE.equals(req.getTop()) ? 1 : 0);
        a.setStatus(EnabledStatus.ENABLED);
        announcementMapper.insert(a);
        return Result.success("发布成功", a);
    }

    @Operation(summary = "删除公告（管理员）")
    @PostMapping("/delete")
    public Result<Void> delete(@RequestBody IdRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可删除公告");
        }
        announcementMapper.deleteById(req.getId());
        return Result.success("删除成功", null);
    }

    @Operation(summary = "切换公告置顶（管理员）")
    @PostMapping("/toggle-top")
    public Result<Announcement> toggleTop(@RequestBody IdRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            return Result.error(403, "仅管理员可设置置顶");
        }
        Announcement a = announcementMapper.selectById(req.getId());
        if (a == null) {
            return Result.error(400, "公告不存在");
        }
        int newTop = a.getTop() != null && a.getTop() == 1 ? 0 : 1;
        announcementMapper.updateTop(a.getId(), newTop);
        a.setTop(newTop);
        return Result.success(newTop == 1 ? "已置顶" : "已取消置顶", a);
    }
}
