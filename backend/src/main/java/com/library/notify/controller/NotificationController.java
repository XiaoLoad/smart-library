package com.library.notify.controller;

import com.library.common.PageResult;
import com.library.common.Result;
import com.library.common.IdRequest;
import com.library.notify.dto.UnreadCountVo;
import com.library.notify.entity.Notification;
import com.library.notify.mapper.NotificationMapper;
import com.library.security.CurrentUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 通知控制器
 */
@RestController
@RequestMapping("/notification")
public class NotificationController {

    @Autowired
    private NotificationMapper notificationMapper;

    @GetMapping("/list")
    public Result<PageResult<Notification>> list() {
        CurrentUser cu = CurrentUser.get();
        List<Notification> list = notificationMapper.selectByUserId(cu.getUserId());
        return Result.success(new PageResult<>(list, list.size()));
    }

    /**
     * 未读通知数（铃铛角标用）。
     */
    @GetMapping("/unread-count")
    public Result<UnreadCountVo> unreadCount() {
        CurrentUser cu = CurrentUser.get();
        int count = cu == null ? 0 : notificationMapper.countUnread(cu.getUserId());
        UnreadCountVo data = new UnreadCountVo();
        data.setCount(count);
        return Result.success(data);
    }

    /**
     * 标记单条已读。
     */
    @PostMapping("/read")
    public Result<Void> read(@RequestBody IdRequest req) {
        CurrentUser cu = CurrentUser.get();
        if (req.getId() != null) {
            notificationMapper.markRead(req.getId(), cu.getUserId());
        }
        return Result.success();
    }

    /**
     * 全部标记为已读。
     */
    @PostMapping("/read-all")
    public Result<Void> readAll() {
        CurrentUser cu = CurrentUser.get();
        notificationMapper.markAllRead(cu.getUserId());
        return Result.success("已全部标记为已读", null);
    }
}
