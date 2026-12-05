package com.library.ops.controller;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.library.common.PageClamp;
import com.library.common.Result;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.borrow.entity.BorrowLimit;
import com.library.notify.entity.MailConfig;
import com.library.notify.entity.NotificationLog;
import com.library.notify.entity.NotificationRule;
import com.library.user.entity.User;
import com.library.borrow.mapper.BorrowLimitMapper;
import com.library.notify.mapper.MailConfigMapper;
import com.library.notify.mapper.NotificationLogMapper;
import com.library.user.mapper.UserMapper;
import com.library.security.CurrentUser;
import com.library.security.OutboundUrlGuard;
import com.library.ai.model.AiModelFactory;
import com.library.ai.chat.AiService;
import com.library.ai.model.AsrService;
import com.library.ops.service.LibraryConfigService;
import com.library.notify.service.NotificationRuleService;
import com.library.notify.service.NotificationScheduler;
import com.library.notify.service.NotificationService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.library.user.dto.ChangePasswordRequest;
import com.library.borrow.dto.BorrowLimitRequest;
import com.library.borrow.dto.LibraryRulesRequest;
import com.library.ai.dto.AiChannelMoveRequest;
import com.library.ai.dto.AiChannelRequest;
import com.library.ai.dto.AiChannelTestRequest;
import com.library.ai.dto.AiChannelToggleRequest;
import com.library.ai.dto.AiPromptRequest;
import com.library.ai.dto.AsrChannelMoveRequest;
import com.library.ai.dto.AsrChannelRequest;
import com.library.ai.dto.AsrChannelTestRequest;
import com.library.ai.dto.AsrChannelToggleRequest;
import com.library.common.IdRequest;
import com.library.ops.dto.AiChannelItemVo;
import com.library.ops.dto.AiChannelListVo;
import com.library.ops.dto.AiChannelTestVo;
import com.library.ops.dto.AiModelItemVo;
import com.library.ops.dto.AiPromptVo;
import com.library.ops.dto.AsrChannelItemVo;
import com.library.ops.dto.AsrChannelListVo;
import com.library.ops.dto.AsrTestVo;
import com.library.ops.dto.LibraryRulesVo;
import com.library.ops.dto.NotificationLogPageVo;
import com.library.ops.dto.ResendResultVo;
import com.library.ops.dto.TriggerResultVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 系统设置控制器。
 * <p>
 * 分组：
 * <ul>
 *   <li>账户安全：修改密码</li>
 *   <li>AI 渠道：多渠道增删改/启停/排序/连通性测试（仅管理员）</li>
 *   <li>借阅规则：逾期罚款费率（登录用户可读）、各身份借阅额度（仅管理员）</li>
 *   <li>AI 人设：可调整 Prompt 段在线编辑（仅管理员）</li>
 * </ul>
 */
@Tag(name = "系统设置", description = "账户安全、AI 渠道管理、借阅规则、通知规则与邮件配置；除改密码与规则读取外均需管理员")
@RestController
@RequestMapping("/system")
public class SystemSettingController {

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @Autowired
    private AiService aiService;

    @Autowired
    private AiModelFactory aiModelFactory;

    @Autowired
    private AsrService asrService;

    @Autowired
    private LibraryConfigService configService;

    @Autowired
    private BorrowLimitMapper borrowLimitMapper;

    @Autowired
    private NotificationRuleService ruleService;

    @Autowired
    private MailConfigMapper mailConfigMapper;

    @Autowired
    private NotificationLogMapper logMapper;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private NotificationScheduler notificationScheduler;

    @Autowired
    private OutboundUrlGuard outboundUrlGuard;

    /** 仅管理员可访问的设置项校验 */
    private void requireAdmin() {
        CurrentUser cu = CurrentUser.get();
        if (cu == null || cu.getUserType() == null || cu.getUserType() != UserType.ADMIN) {
            throw new BusinessException(403, "仅管理员可操作");
        }
    }

    // 账户安全

    /**
     * 修改密码
     */
    @Operation(summary = "修改密码", description = "校验原密码；新密码长度 ≥ 6 位")
    @PostMapping("/change-password")
    public Result<Void> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        CurrentUser cu = CurrentUser.get();
        User user = userMapper.selectById(cu.getUserId());
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        if (!passwordEncoder.matches(req.getOldPassword(), user.getPassword())) {
            throw new BusinessException("原密码不正确");
        }
        if (req.getNewPassword().length() < 6) {
            throw new BusinessException("新密码长度不能少于 6 位");
        }
        userMapper.updatePassword(user.getId(), passwordEncoder.encode(req.getNewPassword()));
        // 改密后自增 token 版本：包括当前请求使用的 token 在内的旧 token 全部立即失效，
        // 前端收到成功提示后应清除登录态并跳转登录页。
        userMapper.incrementTokenVersion(user.getId());
        return Result.success("密码修改成功", null);
    }

    // AI 渠道

    /**
     * 渠道列表（apiKey 脱敏，仅返回是否已配置）。
     * activeId 为当前生效渠道（排序最前的启用渠道）。
     */
    @Operation(summary = "AI 渠道列表（管理员）", description = "apiKey 脱敏（仅返回是否已配置）；activeId 为当前生效渠道（排序最前的启用渠道）")
    @GetMapping("/ai-channels")
    public Result<AiChannelListVo> listChannels() {
        requireAdmin();
        List<LibraryConfigService.Channel> channels = configService.listChannels();
        LibraryConfigService.Channel active = configService.getActiveChannel();

        List<AiChannelItemVo> list = new ArrayList<>();
        for (LibraryConfigService.Channel c : channels) {
            AiChannelItemVo item = new AiChannelItemVo();
            item.setId(c.getId());
            item.setName(c.getName());
            item.setProvider(c.getProvider());
            item.setModel(c.getModel());
            item.setEndpoint(c.getEndpoint());
            item.setEnabled(Boolean.TRUE.equals(c.getEnabled()));
            item.setThinkingEnabled(Boolean.TRUE.equals(c.getThinkingEnabled()));
            item.setSort(c.getSort());
            item.setApiKeySet(c.getApiKey() != null && !c.getApiKey().isBlank());
            item.setActive(active != null && active.getId().equals(c.getId()));
            list.add(item);
        }
        AiChannelListVo data = new AiChannelListVo();
        data.setList(list);
        data.setActiveId(active == null ? null : active.getId());
        return Result.success(data);
    }

    /**
     * 新增渠道
     */
    @Operation(summary = "新增 AI 渠道（管理员）")
    @PostMapping("/ai-channels")
    public Result<Void> addChannel(@Valid @RequestBody AiChannelRequest req) {
        requireAdmin();
        configService.addChannel(req);
        return Result.success("渠道添加成功", null);
    }

    /**
     * 编辑渠道（apiKey 留空表示不变）
     */
    @Operation(summary = "编辑 AI 渠道（管理员）", description = "apiKey 留空表示保持原值不变")
    @PutMapping("/ai-channels")
    public Result<Void> updateChannel(@Valid @RequestBody AiChannelRequest req) {
        requireAdmin();
        if (req.getId() == null) {
            throw new BusinessException(400, "渠道 ID 不能为空");
        }
        configService.updateChannel(req);
        return Result.success("渠道更新成功", null);
    }

    /**
     * 启用/停用渠道
     */
    @Operation(summary = "启停 AI 渠道（管理员）")
    @PostMapping("/ai-channels/toggle")
    public Result<Void> toggleChannel(@Valid @RequestBody AiChannelToggleRequest req) {
        requireAdmin();
        configService.toggleChannel(req.getId(), req.getEnabled());
        return Result.success(req.getEnabled() ? "渠道已启用" : "渠道已停用", null);
    }

    /**
     * 渠道排序（direction：-1 上移，1 下移）
     */
    @Operation(summary = "AI 渠道排序（管理员）", description = "direction：-1 上移 / 1 下移；排序最前的启用渠道为当前生效渠道")
    @PostMapping("/ai-channels/move")
    public Result<Void> moveChannel(@Valid @RequestBody AiChannelMoveRequest req) {
        requireAdmin();
        int dir = req.getDirection() == null ? 0 : req.getDirection();
        if (dir != -1 && dir != 1) {
            throw new BusinessException(400, "非法的移动方向");
        }
        configService.moveChannel(req.getId(), dir);
        return Result.success();
    }

    /**
     * 删除渠道
     */
    @Operation(summary = "删除 AI 渠道（管理员）")
    @PostMapping("/ai-channels/delete")
    public Result<Void> deleteChannel(@Valid @RequestBody IdRequest req) {
        requireAdmin();
        configService.deleteChannel(req.getId());
        return Result.success("渠道已删除", null);
    }

    /**
     * 测试渠道连通性：实时拉取服务商模型列表。
     * 传 id 测试已保存渠道（Key 用库中存储值）；否则用表单中的 provider/apiKey/endpoint。
     */
    @Operation(summary = "测试 AI 渠道连通性（管理员）",
            description = "传 id 测试已保存渠道（Key 用库中存储值）；否则用表单中的 provider/apiKey/endpoint。返回服务商可用模型列表。")
    @PostMapping("/ai-channels/test")
    public Result<AiChannelTestVo> testChannel(@RequestBody(required = false) AiChannelTestRequest req) {
        requireAdmin();
        String provider;
        String apiKey;
        String endpoint;
        if (req != null && req.getId() != null) {
            LibraryConfigService.Channel c = configService.getChannelById(req.getId());
            provider = c.getProvider();
            apiKey = c.getApiKey();
            endpoint = c.getEndpoint();
        } else if (req != null) {
            provider = req.getProvider();
            apiKey = req.getApiKey();
            endpoint = req.getEndpoint();
        } else {
            throw new BusinessException(400, "请提供渠道信息");
        }
        outboundUrlGuard.validate(endpoint, "AI 渠道接口");
        List<Map<String, String>> models = aiModelFactory.fetchAvailableModels(provider, apiKey, endpoint);
        List<AiModelItemVo> list = new ArrayList<>();
        for (Map<String, String> m : models) {
            list.add(new AiModelItemVo(m.get("id"), m.get("name")));
        }
        AiChannelTestVo data = new AiChannelTestVo();
        data.setList(list);
        data.setTotal(list.size());
        return Result.success("连接正常，共拉取 " + list.size() + " 个可用模型", data);
    }

    // ASR 语音识别渠道

    /**
     * ASR 渠道列表（apiKey 脱敏，仅返回是否已配置）。
     * activeId 为当前生效渠道（排序最前的启用渠道），语音输入走该渠道。
     */
    @Operation(summary = "ASR 渠道列表（管理员）", description = "apiKey 脱敏；语音输入走排序最前的启用渠道")
    @GetMapping("/asr-channels")
    public Result<AsrChannelListVo> listAsrChannels() {
        requireAdmin();
        List<LibraryConfigService.AsrChannel> channels = configService.listAsrChannels();
        LibraryConfigService.AsrChannel active = configService.getActiveAsrChannel();

        List<AsrChannelItemVo> list = new ArrayList<>();
        for (LibraryConfigService.AsrChannel c : channels) {
            AsrChannelItemVo item = new AsrChannelItemVo();
            item.setId(c.getId());
            item.setName(c.getName());
            item.setEndpoint(c.getEndpoint());
            item.setModel(c.getModel());
            item.setEnabled(Boolean.TRUE.equals(c.getEnabled()));
            item.setSort(c.getSort());
            item.setApiKeySet(c.getApiKey() != null && !c.getApiKey().isBlank());
            item.setActive(active != null && active.getId().equals(c.getId()));
            list.add(item);
        }
        AsrChannelListVo data = new AsrChannelListVo();
        data.setList(list);
        data.setActiveId(active == null ? null : active.getId());
        return Result.success(data);
    }

    /**
     * 新增 ASR 渠道
     */
    @Operation(summary = "新增 ASR 渠道（管理员）")
    @PostMapping("/asr-channels")
    public Result<Void> addAsrChannel(@Valid @RequestBody AsrChannelRequest req) {
        requireAdmin();
        configService.addAsrChannel(req);
        return Result.success("渠道添加成功", null);
    }

    /**
     * 编辑 ASR 渠道（apiKey 留空表示不变）
     */
    @Operation(summary = "编辑 ASR 渠道（管理员）", description = "apiKey 留空表示不变")
    @PutMapping("/asr-channels")
    public Result<Void> updateAsrChannel(@Valid @RequestBody AsrChannelRequest req) {
        requireAdmin();
        if (req.getId() == null) {
            throw new BusinessException(400, "渠道 ID 不能为空");
        }
        configService.updateAsrChannel(req);
        return Result.success("渠道更新成功", null);
    }

    /**
     * 启用/停用 ASR 渠道
     */
    @Operation(summary = "启停 ASR 渠道（管理员）")
    @PostMapping("/asr-channels/toggle")
    public Result<Void> toggleAsrChannel(@Valid @RequestBody AsrChannelToggleRequest req) {
        requireAdmin();
        configService.toggleAsrChannel(req.getId(), req.getEnabled());
        return Result.success(req.getEnabled() ? "渠道已启用" : "渠道已停用", null);
    }

    /**
     * ASR 渠道排序（direction：-1 上移，1 下移）
     */
    @Operation(summary = "ASR 渠道排序（管理员）", description = "direction：-1 上移 / 1 下移")
    @PostMapping("/asr-channels/move")
    public Result<Void> moveAsrChannel(@Valid @RequestBody AsrChannelMoveRequest req) {
        requireAdmin();
        int dir = req.getDirection() == null ? 0 : req.getDirection();
        if (dir != -1 && dir != 1) {
            throw new BusinessException(400, "非法的移动方向");
        }
        configService.moveAsrChannel(req.getId(), dir);
        return Result.success();
    }

    /**
     * 删除 ASR 渠道
     */
    @Operation(summary = "删除 ASR 渠道（管理员）")
    @PostMapping("/asr-channels/delete")
    public Result<Void> deleteAsrChannel(@Valid @RequestBody IdRequest req) {
        requireAdmin();
        configService.deleteAsrChannel(req.getId());
        return Result.success("渠道已删除", null);
    }

    /**
     * 测试 ASR 渠道连通性：向上游发送 1 秒静音 WAV 实测完整转写链路。
     * 传 id 测试已保存渠道（Key 用库中存储值）；否则用表单中的 endpoint/apiKey/model。
     */
    @Operation(summary = "测试 ASR 渠道连通性（管理员）",
            description = "向上游发送 1 秒静音 WAV 实测完整转写链路；传 id 测已保存渠道，否则用表单参数。")
    @PostMapping("/asr-channels/test")
    public Result<AsrTestVo> testAsrChannel(@RequestBody(required = false) AsrChannelTestRequest req) {
        requireAdmin();
        LibraryConfigService.AsrChannel channel = new LibraryConfigService.AsrChannel();
        if (req != null && req.getId() != null) {
            channel = configService.getAsrChannelById(req.getId());
        } else if (req != null && req.getEndpoint() != null && !req.getEndpoint().isBlank()) {
            channel.setEndpoint(req.getEndpoint());
            channel.setApiKey(req.getApiKey() == null ? "" : req.getApiKey());
            channel.setModel(req.getModel() == null ? "" : req.getModel());
        } else {
            throw new BusinessException(400, "请提供渠道信息");
        }
        outboundUrlGuard.validate(channel.getEndpoint(), "转写接口");
        Map<String, Object> data = asrService.testChannel(channel);
        boolean ok = Boolean.TRUE.equals(data.get("ok"));
        AsrTestVo vo = new AsrTestVo();
        vo.setOk(ok);
        vo.setLatencyMs(data.get("latencyMs") instanceof Number n ? n.longValue() : null);
        vo.setMessage(data.get("message") == null ? null : String.valueOf(data.get("message")));
        // Result 泛型仅用于载荷，成功/失败由 ok 字段表达，HTTP 层始终 200 以便前端展示明细
        return Result.success(ok ? "转写链路连通" : null, vo);
    }

    // 借阅规则

    /**
     * 各身份借阅额度规则（教师/学生）。仅管理员可查看详情。
     */
    @Operation(summary = "借阅额度规则（管理员）", description = "教师/学生各身份的额度上限、借期、续借次数与天数、取书期限")
    @GetMapping("/borrow-limits")
    public Result<List<BorrowLimit>> borrowLimits() {
        requireAdmin();
        return Result.success(borrowLimitMapper.selectAll());
    }

    /**
     * 保存某身份的借阅额度规则（按 user_type upsert）。
     */
    @Operation(summary = "保存借阅额度规则（管理员）", description = "按 user_type upsert")
    @PostMapping("/borrow-limits")
    public Result<Void> saveBorrowLimit(@Valid @RequestBody BorrowLimitRequest req) {
        requireAdmin();
        BorrowLimit limit = new BorrowLimit();
        limit.setUserType(req.getUserType());
        limit.setMaxBooks(req.getMaxBooks());
        limit.setLoanDays(req.getLoanDays());
        limit.setRenewMaxCount(req.getRenewMaxCount());
        limit.setRenewDays(req.getRenewDays());
        limit.setPickupDays(req.getPickupDays());
        borrowLimitMapper.upsert(limit);
        return Result.success("借阅额度规则已保存", null);
    }

    /**
     * 馆内规则（逾期罚款费率等）。所有登录用户可读——罚款页需向读者公示费率。
     */
    @Operation(summary = "馆内规则", description = "逾期罚款费率等；所有登录用户可读（罚款页需向读者公示费率）")
    @GetMapping("/library-rules")
    public Result<LibraryRulesVo> libraryRules() {
        BigDecimal rate = configService.getFineRatePerDay();
        LibraryRulesVo data = new LibraryRulesVo();
        data.setFineRatePerDay(rate);
        return Result.success(data);
    }

    /**
     * 保存馆内规则（仅管理员）。
     */
    @Operation(summary = "保存馆内规则（管理员）")
    @PostMapping("/library-rules")
    public Result<Void> saveLibraryRules(@Valid @RequestBody LibraryRulesRequest req) {
        requireAdmin();
        configService.saveFineRate(req.getFineRatePerDay());
        return Result.success("馆内规则已保存", null);
    }

    // AI 人设（可调整 Prompt 段）

    /**
     * 读取可调整 Prompt 段（人设/语气/称呼）。
     */
    @Operation(summary = "读取 AI 人设（管理员）", description = "可调整的 Prompt 段（人设/语气/称呼）")
    @GetMapping("/ai-prompt")
    public Result<AiPromptVo> getAiPrompt() {
        requireAdmin();
        String content = configService.loadCustomizablePromptSegment();
        AiPromptVo data = new AiPromptVo();
        data.setContent(content);
        return Result.success(data);
    }

    /**
     * 保存可调整 Prompt 段到外部文件，即时生效。
     * 核心业务规则（工具调用、数据完整性等）硬编码在服务端，不受此内容影响。
     */
    @Operation(summary = "保存 AI 人设（管理员）",
            description = "写入外部文件并即时生效；核心业务规则（工具调用、数据完整性等）硬编码在服务端，不受此内容影响。")
    @PutMapping("/ai-prompt")
    public Result<Void> saveAiPrompt(@Valid @RequestBody AiPromptRequest req) {
        requireAdmin();
        configService.saveCustomizablePromptSegment(req.getContent());
        return Result.success("AI 人设已保存并即时生效", null);
    }

    // 催还通知

    /**
     * 通知规则列表（即将逾期与各类逾期事件，管理员可整表读写）。
     */
    @Operation(summary = "通知规则列表（管理员）", description = "即将逾期与各类逾期事件的站内信/邮件开关及提前天数")
    @GetMapping("/notification-rules")
    public Result<List<NotificationRule>> notificationRules() {
        requireAdmin();
        return Result.success(ruleService.listAll());
    }

    /**
     * 保存通知规则（按 event_type upsert；前端整表编辑后一次性提交）。
     */
    @Operation(summary = "保存通知规则（管理员）", description = "前端整表编辑后一次性提交，按 event_type upsert")
    @PostMapping("/notification-rules")
    public Result<Void> saveNotificationRules(@RequestBody List<NotificationRule> rules) {
        requireAdmin();
        if (rules == null || rules.isEmpty()) {
            throw new BusinessException(400, "规则不能为空");
        }
        for (NotificationRule r : rules) {
            if (r.getEventType() == null || r.getEventType().isBlank()) {
                throw new BusinessException(400, "存在缺少事件类型的规则");
            }
        }
        ruleService.saveAll(rules);
        return Result.success("通知规则已保存", null);
    }

    /**
     * 邮件渠道配置（SMTP）。
     */
    @Operation(summary = "邮件渠道配置（管理员）", description = "SMTP 服务器配置（单例）；密码字段不回显，仅表示是否已配置")
    @GetMapping("/mail-config")
    public Result<MailConfig> mailConfig() {
        requireAdmin();
        MailConfig cfg = mailConfigMapper.selectOne();
        if (cfg != null) {
            // 密码/授权码不下发前端：查询只返回其他配置项，保存时留空表示保持不变
            cfg.setPassword(null);
        }
        return Result.success(cfg);
    }

    /**
     * 保存邮件渠道配置。
     */
    @Operation(summary = "保存邮件渠道配置（管理员）", description = "password 留空表示保持原值不变")
    @PostMapping("/mail-config")
    public Result<Void> saveMailConfig(@RequestBody MailConfig cfg) {
        requireAdmin();
        MailConfig existing = mailConfigMapper.selectOne();
        if (cfg.getPassword() == null || cfg.getPassword().isBlank()) {
            // 查询接口不回显密码，前端提交空值时必须沿用库中已保存的密码，避免误清空
            cfg.setPassword(existing == null ? null : existing.getPassword());
        }
        cfg.setId(1L);
        mailConfigMapper.update(cfg);
        return Result.success("邮件配置已保存", null);
    }

    /**
     * 通知发送日志（管理员分页查询，支持状态/渠道/事件/日期筛选）。
     */
    @Operation(summary = "通知发送日志（管理员）", description = "分页查询，支持状态/渠道/事件类型/日期区间筛选")
    @GetMapping("/notifications")
    public Result<NotificationLogPageVo> notificationLogs(
            @Parameter(description = "发送状态：PENDING/SENT/SKIPPED/FAILED") @RequestParam(required = false) String status,
            @Parameter(description = "发送渠道：MAIL/INAPP") @RequestParam(required = false) String channel,
            @Parameter(description = "事件类型编码") @RequestParam(required = false) String eventType,
            @Parameter(description = "起始日期（yyyy-MM-dd）") @RequestParam(required = false) String startDate,
            @Parameter(description = "结束日期（yyyy-MM-dd）") @RequestParam(required = false) String endDate,
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") int page,
            @Parameter(description = "每页条数") @RequestParam(defaultValue = "20") int size) {
        requireAdmin();
        PageHelper.startPage(PageClamp.page(page), PageClamp.size(size));
        List<NotificationLog> list = logMapper.selectAdminPage(status, channel, eventType, startDate, endDate);
        PageInfo<NotificationLog> info = new PageInfo<>(list);
        NotificationLogPageVo data = new NotificationLogPageVo();
        data.setList(info.getList());
        data.setTotal(info.getTotal());
        data.setPage(info.getPageNum());
        data.setSize(info.getPageSize());
        return Result.success(data);
    }

    /**
     * 重发某条通知（邮件失败或站内未送达时人工补救）。
     */
    @Operation(summary = "重发通知（管理员）", description = "邮件失败或站内未送达时的人工补救入口")
    @PostMapping("/notifications/resend")
    public Result<ResendResultVo> resendNotification(@RequestBody IdRequest req) {
        requireAdmin();
        if (req.getId() == null) {
            throw new BusinessException(400, "通知 ID 不能为空");
        }
        String msg = notificationService.resend(req.getId());
        ResendResultVo data = new ResendResultVo();
        data.setMessage(msg);
        return Result.success(msg, data);
    }

    /**
     * 手动触发一次催还扫描（立即按当前规则对到期/逾期借阅发通知）。
     */
    @Operation(summary = "手动触发催还扫描（管理员）", description = "立即按当前规则对到期/逾期借阅发通知，返回本次分发条数")
    @PostMapping("/notifications/trigger")
    public Result<TriggerResultVo> triggerNotification() {
        requireAdmin();
        int n = notificationScheduler.manualTrigger();
        TriggerResultVo data = new TriggerResultVo();
        data.setDispatched(n);
        return Result.success("已触发扫描，本次分发 " + n + " 条通知", data);
    }
}
