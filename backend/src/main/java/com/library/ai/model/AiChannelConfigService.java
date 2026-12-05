package com.library.ai.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.common.exception.BusinessException;
import com.library.security.OutboundUrlGuard;
import com.library.ai.dto.AiChannelRequest;
import com.library.ops.entity.SystemSetting;
import com.library.ops.mapper.SystemSettingMapper;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.library.ops.service.LibraryConfigService;

/**
 * AI 渠道配置服务：多渠道增删改、启停、排序与迁移。
 * <p>
 * 从 {@link LibraryConfigService} 按职责拆出（原 AI 渠道段，L46-356）。
 * 数据类型 {@link LibraryConfigService.Channel} 保留在门面（嵌套类型限定名被
 * 多处引用），本服务直接引用门面类型。
 * <p>
 * 存储：system_settings 键值表（key={@value #KEY_AI_CHANNELS}），支持多渠道配置、
 * 启停、排序；系统按 sort 顺序使用第一个启用中的渠道；旧版单条 ai_config
 * 首次访问时自动迁移。解析结果在内存缓存，写操作后整体失效重读，避免每次业务请求查库。
 */
@Service
public class AiChannelConfigService {

    private static final Logger log = LoggerFactory.getLogger(AiChannelConfigService.class);

    public static final String KEY_AI_CHANNELS = "ai_channels";
    /** 旧版单条 AI 配置（仅用于首次迁移，之后不再读写） */
    public static final String KEY_AI_CONFIG_LEGACY = "ai_config";

    @Autowired
    private SystemSettingMapper systemSettingMapper;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private OutboundUrlGuard outboundUrlGuard;

    // 内存缓存
    private volatile List<LibraryConfigService.Channel> cachedChannels;

    /** 渠道列表存储结构 */
    @Data
    private static class ChannelStore {
        private List<LibraryConfigService.Channel> channels = new ArrayList<>();
    }

    /**
     * 全部渠道（按 sort 升序）。首次访问时若新键不存在，自动从旧版 ai_config 迁移。
     */
    public List<LibraryConfigService.Channel> listChannels() {
        List<LibraryConfigService.Channel> cached = cachedChannels;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (cachedChannels != null) {
                return cachedChannels;
            }
            ChannelStore store = loadStore();
            cachedChannels = store.getChannels();
            return cachedChannels;
        }
    }

    /**
     * 当前生效渠道：sort 最前且启用中的渠道；无则 null。
     */
    public LibraryConfigService.Channel getActiveChannel() {
        return listChannels().stream()
                .filter(c -> Boolean.TRUE.equals(c.getEnabled()))
                .findFirst()
                .orElse(null);
    }

    /**
     * 全部启用渠道（按 sort 升序）。渠道故障转移的候选来源：主渠道被上游拒绝时按此顺序降级重试。
     */
    public List<LibraryConfigService.Channel> getEnabledChannels() {
        return listChannels().stream()
                .filter(c -> Boolean.TRUE.equals(c.getEnabled()))
                .toList();
    }

    /**
     * 新增渠道。apiKey 必填；默认追加到末尾（sort 最大）。
     */
    public synchronized LibraryConfigService.Channel addChannel(AiChannelRequest req) {
        if (req.getApiKey() == null || req.getApiKey().isBlank()) {
            throw new BusinessException(400, "请填写 API Key");
        }
        outboundUrlGuard.validate(req.getEndpoint(), "AI 渠道接口");
        ChannelStore store = loadStore();
        List<LibraryConfigService.Channel> channels = store.getChannels();
        LibraryConfigService.Channel c = new LibraryConfigService.Channel();
        c.setId(channels.stream().mapToLong(LibraryConfigService.Channel::getId).max().orElse(0L) + 1);
        c.setName(req.getName().trim());
        c.setProvider(blankToEmpty(req.getProvider()));
        c.setApiKey(req.getApiKey().trim());
        c.setModel(req.getModel().trim());
        c.setEndpoint(req.getEndpoint().trim());
        c.setEnabled(req.getEnabled() == null || req.getEnabled());
        c.setSort(channels.size());
        channels.add(c);
        persistStore(store);
        log.info("[配置] 新增 AI 渠道：id={} name={}", c.getId(), c.getName());
        return c;
    }

    /**
     * 编辑渠道。apiKey 留空表示保留原 Key 不变。
     */
    public synchronized LibraryConfigService.Channel updateChannel(AiChannelRequest req) {
        if (req.getId() == null) {
            throw new BusinessException(400, "渠道 ID 不能为空");
        }
        outboundUrlGuard.validate(req.getEndpoint(), "AI 渠道接口");
        ChannelStore store = loadStore();
        LibraryConfigService.Channel target = store.getChannels().stream()
                .filter(c -> c.getId().equals(req.getId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "渠道不存在"));
        target.setName(req.getName().trim());
        target.setProvider(blankToEmpty(req.getProvider()));
        target.setModel(req.getModel().trim());
        target.setEndpoint(req.getEndpoint().trim());
        if (req.getApiKey() != null && !req.getApiKey().isBlank()) {
            target.setApiKey(req.getApiKey().trim());
        }
        if (req.getEnabled() != null) {
            target.setEnabled(req.getEnabled());
        }
        target.setThinkingEnabled(Boolean.TRUE.equals(req.getThinkingEnabled()));
        persistStore(store);
        log.info("[配置] 更新 AI 渠道：id={} name={}", target.getId(), target.getName());
        return target;
    }

    /**
     * 启用/停用渠道。
     */
    public synchronized void toggleChannel(Long id, boolean enabled) {
        ChannelStore store = loadStore();
        LibraryConfigService.Channel target = requireChannel(store, id);
        target.setEnabled(enabled);
        persistStore(store);
        log.info("[配置] AI 渠道 {} 已{}", id, enabled ? "启用" : "停用");
    }

    /**
     * 上移/下移渠道（交换相邻 sort）。direction=-1 上移，1 下移。
     */
    public synchronized void moveChannel(Long id, int direction) {
        ChannelStore store = loadStore();
        List<LibraryConfigService.Channel> channels = store.getChannels();
        int idx = -1;
        for (int i = 0; i < channels.size(); i++) {
            if (channels.get(i).getId().equals(id)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            throw new BusinessException(404, "渠道不存在");
        }
        int swapIdx = idx + direction;
        if (swapIdx < 0 || swapIdx >= channels.size()) {
            return; // 已在端点，无操作
        }
        LibraryConfigService.Channel a = channels.get(idx);
        LibraryConfigService.Channel b = channels.get(swapIdx);
        Integer tmp = a.getSort();
        a.setSort(b.getSort());
        b.setSort(tmp);
        channels.sort((x, y) -> Integer.compare(x.getSort(), y.getSort()));
        persistStore(store);
    }

    /**
     * 删除渠道。
     */
    public synchronized void deleteChannel(Long id) {
        ChannelStore store = loadStore();
        LibraryConfigService.Channel target = requireChannel(store, id);
        store.getChannels().remove(target);
        // 重排 sort，保证连续
        List<LibraryConfigService.Channel> channels = store.getChannels();
        for (int i = 0; i < channels.size(); i++) {
            channels.get(i).setSort(i);
        }
        persistStore(store);
        log.info("[配置] 删除 AI 渠道：id={}", id);
    }

    /**
     * 按 ID 获取渠道（含 apiKey，仅供服务端测试连接使用，禁止直接回传前端）。
     */
    public LibraryConfigService.Channel getChannelById(Long id) {
        return listChannels().stream()
                .filter(c -> c.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "渠道不存在"));
    }

    private LibraryConfigService.Channel requireChannel(ChannelStore store, Long id) {
        return store.getChannels().stream()
                .filter(c -> c.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "渠道不存在"));
    }

    /**
     * 读取渠道存储。
     * <p>
     * 以下三种情况都会尝试从旧版 ai_config 迁移并落库：
     * 新键不存在、JSON 解析失败、或渠道列表为空（settings.sql 种子会插入
     * {@code {"channels":[]}} 空行，若直接返回会阻断旧配置迁移，导致已配 Key 的渠道"消失"）。
     * 已有渠道数据时不迁移，避免重复追加旧渠道。
     */
    private ChannelStore loadStore() {
        ChannelStore store = null;
        SystemSetting s = systemSettingMapper.selectByKey(KEY_AI_CHANNELS);
        if (s != null && s.getSettingValue() != null && !s.getSettingValue().isBlank()) {
            try {
                store = objectMapper.readValue(s.getSettingValue(), ChannelStore.class);
                if (store.getChannels() == null) {
                    store.setChannels(new ArrayList<>());
                }
                store.getChannels().sort((a, b) -> Integer.compare(
                        a.getSort() == null ? 0 : a.getSort(),
                        b.getSort() == null ? 0 : b.getSort()));
            } catch (Exception e) {
                log.warn("[配置] ai_channels 解析失败，尝试迁移旧配置: {}", e.getMessage());
                store = null;
            }
        }

        // 已有渠道数据：直接使用，不迁移
        if (store != null && !store.getChannels().isEmpty()) {
            return store;
        }

        // 键缺失 / 解析失败 / 空列表（种子行）：迁移旧版单条配置
        ChannelStore migrated = migrateLegacyConfig();
        if (!migrated.getChannels().isEmpty()) {
            persistStore(migrated);
            // 迁移完成后清理旧行，避免用户删光渠道重启后旧渠道被重复迁移回来
            systemSettingMapper.deleteByKey(KEY_AI_CONFIG_LEGACY);
            log.info("[配置] 旧版 ai_config 已迁移完成并清理");
            return migrated;
        }

        // 无旧配置可迁移：键不存在时落库空存储，避免后续重复查询；已有空行则原样返回
        if (store == null) {
            persistStore(migrated);
        }
        return store != null ? store : migrated;
    }

    /**
     * 旧版 ai_config（单渠道 JSON）迁移为渠道列表的第一个启用渠道。
     */
    private ChannelStore migrateLegacyConfig() {
        ChannelStore store = new ChannelStore();
        SystemSetting legacy = systemSettingMapper.selectByKey(KEY_AI_CONFIG_LEGACY);
        if (legacy != null && legacy.getSettingValue() != null && !legacy.getSettingValue().isBlank()) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = objectMapper.readValue(legacy.getSettingValue(), Map.class);
                String apiKey = m.get("apiKey") == null ? "" : m.get("apiKey").toString();
                LibraryConfigService.Channel c = new LibraryConfigService.Channel();
                c.setId(1L);
                c.setName("默认渠道");
                c.setProvider(m.get("provider") == null ? "deepseek" : m.get("provider").toString());
                c.setApiKey(apiKey);
                c.setModel(m.get("model") == null ? "deepseek-chat" : m.get("model").toString());
                c.setEndpoint(m.get("endpoint") == null ? "" : m.get("endpoint").toString());
                // 旧配置未配 Key 时默认停用，避免启用一个不可用渠道
                c.setEnabled(!apiKey.isBlank());
                c.setSort(0);
                store.getChannels().add(c);
                log.info("[配置] 已从旧版 ai_config 迁移 AI 渠道：{}（apiKey {})",
                        c.getProvider(), apiKey.isBlank() ? "未配置，渠道停用" : "已配置");
            } catch (Exception e) {
                log.warn("[配置] 旧版 ai_config 迁移失败: {}", e.getMessage());
            }
        }
        return store;
    }

    private void persistStore(ChannelStore store) {
        try {
            store.getChannels().sort((a, b) -> Integer.compare(
                    a.getSort() == null ? 0 : a.getSort(),
                    b.getSort() == null ? 0 : b.getSort()));
            String json = objectMapper.writeValueAsString(store);
            systemSettingMapper.upsert(KEY_AI_CHANNELS, json);
            cachedChannels = store.getChannels();
        } catch (Exception e) {
            throw new BusinessException(500, "保存渠道配置失败：" + e.getMessage());
        }
    }

    private String blankToEmpty(String s) {
        return s == null ? "" : s.trim();
    }
}
