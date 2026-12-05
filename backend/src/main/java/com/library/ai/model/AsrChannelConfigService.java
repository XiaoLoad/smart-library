package com.library.ai.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.common.exception.BusinessException;
import com.library.security.OutboundUrlGuard;
import com.library.ai.dto.AsrChannelRequest;
import com.library.ops.entity.SystemSetting;
import com.library.ops.mapper.SystemSettingMapper;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import com.library.ops.service.LibraryConfigService;

/**
 * ASR（语音识别）渠道配置服务：多渠道增删改、启停、排序。
 * <p>
 * 从 {@link LibraryConfigService} 按职责拆出（原 ASR 渠道段，L358-576）。
 * 数据类型 {@link LibraryConfigService.AsrChannel} 保留在门面（嵌套类型限定名被
 * 多处引用），本服务直接引用门面类型。
 */
@Service
public class AsrChannelConfigService {

    private static final Logger log = LoggerFactory.getLogger(AsrChannelConfigService.class);

    public static final String KEY_ASR_CHANNELS = "asr_channels";

    @Autowired
    private SystemSettingMapper systemSettingMapper;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private OutboundUrlGuard outboundUrlGuard;

    private volatile List<LibraryConfigService.AsrChannel> cachedAsrChannels;

    /** ASR 渠道列表存储结构 */
    @Data
    private static class AsrChannelStore {
        private List<LibraryConfigService.AsrChannel> channels = new ArrayList<>();
    }

    /**
     * 全部 ASR 渠道（按 sort 升序）。
     */
    public List<LibraryConfigService.AsrChannel> listAsrChannels() {
        List<LibraryConfigService.AsrChannel> cached = cachedAsrChannels;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (cachedAsrChannels != null) {
                return cachedAsrChannels;
            }
            AsrChannelStore store = loadAsrStore();
            cachedAsrChannels = store.getChannels();
            return cachedAsrChannels;
        }
    }

    /**
     * 当前生效 ASR 渠道：sort 最前且启用中的渠道；无则 null（语音功能视为未开启）。
     */
    public LibraryConfigService.AsrChannel getActiveAsrChannel() {
        return listAsrChannels().stream()
                .filter(c -> Boolean.TRUE.equals(c.getEnabled()))
                .findFirst()
                .orElse(null);
    }

    /**
     * 新增 ASR 渠道。apiKey 必填；默认追加到末尾（sort 最大）。
     */
    public synchronized LibraryConfigService.AsrChannel addAsrChannel(AsrChannelRequest req) {
        if (req.getApiKey() == null || req.getApiKey().isBlank()) {
            throw new BusinessException(400, "请填写 API Key");
        }
        outboundUrlGuard.validate(req.getEndpoint(), "转写接口");
        AsrChannelStore store = loadAsrStore();
        List<LibraryConfigService.AsrChannel> channels = store.getChannels();
        LibraryConfigService.AsrChannel c = new LibraryConfigService.AsrChannel();
        c.setId(channels.stream().mapToLong(LibraryConfigService.AsrChannel::getId).max().orElse(0L) + 1);
        c.setName(req.getName().trim());
        c.setEndpoint(req.getEndpoint().trim());
        c.setApiKey(req.getApiKey().trim());
        c.setModel(blankToEmpty(req.getModel()));
        c.setEnabled(req.getEnabled() == null || req.getEnabled());
        c.setSort(channels.size());
        channels.add(c);
        persistAsrStore(store);
        log.info("[配置] 新增 ASR 渠道：id={} name={}", c.getId(), c.getName());
        return c;
    }

    /**
     * 编辑 ASR 渠道。apiKey 留空表示保留原 Key 不变。
     */
    public synchronized LibraryConfigService.AsrChannel updateAsrChannel(AsrChannelRequest req) {
        if (req.getId() == null) {
            throw new BusinessException(400, "渠道 ID 不能为空");
        }
        outboundUrlGuard.validate(req.getEndpoint(), "转写接口");
        AsrChannelStore store = loadAsrStore();
        LibraryConfigService.AsrChannel target = store.getChannels().stream()
                .filter(c -> c.getId().equals(req.getId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "渠道不存在"));
        target.setName(req.getName().trim());
        target.setEndpoint(req.getEndpoint().trim());
        target.setModel(blankToEmpty(req.getModel()));
        if (req.getApiKey() != null && !req.getApiKey().isBlank()) {
            target.setApiKey(req.getApiKey().trim());
        }
        if (req.getEnabled() != null) {
            target.setEnabled(req.getEnabled());
        }
        persistAsrStore(store);
        log.info("[配置] 更新 ASR 渠道：id={} name={}", target.getId(), target.getName());
        return target;
    }

    /**
     * 启用/停用 ASR 渠道。
     */
    public synchronized void toggleAsrChannel(Long id, boolean enabled) {
        AsrChannelStore store = loadAsrStore();
        LibraryConfigService.AsrChannel target = requireAsrChannel(store, id);
        target.setEnabled(enabled);
        persistAsrStore(store);
        log.info("[配置] ASR 渠道 {} 已{}", id, enabled ? "启用" : "停用");
    }

    /**
     * 上移/下移 ASR 渠道（交换相邻 sort）。direction=-1 上移，1 下移。
     */
    public synchronized void moveAsrChannel(Long id, int direction) {
        AsrChannelStore store = loadAsrStore();
        List<LibraryConfigService.AsrChannel> channels = store.getChannels();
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
        LibraryConfigService.AsrChannel a = channels.get(idx);
        LibraryConfigService.AsrChannel b = channels.get(swapIdx);
        Integer tmp = a.getSort();
        a.setSort(b.getSort());
        b.setSort(tmp);
        channels.sort((x, y) -> Integer.compare(x.getSort(), y.getSort()));
        persistAsrStore(store);
    }

    /**
     * 删除 ASR 渠道。
     */
    public synchronized void deleteAsrChannel(Long id) {
        AsrChannelStore store = loadAsrStore();
        LibraryConfigService.AsrChannel target = requireAsrChannel(store, id);
        store.getChannels().remove(target);
        // 重排 sort，保证连续
        List<LibraryConfigService.AsrChannel> channels = store.getChannels();
        for (int i = 0; i < channels.size(); i++) {
            channels.get(i).setSort(i);
        }
        persistAsrStore(store);
        log.info("[配置] 删除 ASR 渠道：id={}", id);
    }

    /**
     * 按 ID 获取 ASR 渠道（含 apiKey，仅供服务端测试连接使用，禁止直接回传前端）。
     */
    public LibraryConfigService.AsrChannel getAsrChannelById(Long id) {
        return listAsrChannels().stream()
                .filter(c -> c.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "渠道不存在"));
    }

    private LibraryConfigService.AsrChannel requireAsrChannel(AsrChannelStore store, Long id) {
        return store.getChannels().stream()
                .filter(c -> c.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "渠道不存在"));
    }

    private AsrChannelStore loadAsrStore() {
        AsrChannelStore store = null;
        SystemSetting s = systemSettingMapper.selectByKey(KEY_ASR_CHANNELS);
        if (s != null && s.getSettingValue() != null && !s.getSettingValue().isBlank()) {
            try {
                store = objectMapper.readValue(s.getSettingValue(), AsrChannelStore.class);
                if (store.getChannels() == null) {
                    store.setChannels(new ArrayList<>());
                }
                store.getChannels().sort((a, b) -> Integer.compare(
                        a.getSort() == null ? 0 : a.getSort(),
                        b.getSort() == null ? 0 : b.getSort()));
            } catch (Exception e) {
                log.warn("[配置] asr_channels 解析失败，按空配置处理: {}", e.getMessage());
                store = null;
            }
        }
        if (store == null) {
            // 首次访问落库空存储，避免后续重复查询；空渠道列表 = 语音功能未开启
            store = new AsrChannelStore();
            persistAsrStore(store);
        }
        return store;
    }

    private void persistAsrStore(AsrChannelStore store) {
        try {
            store.getChannels().sort((a, b) -> Integer.compare(
                    a.getSort() == null ? 0 : a.getSort(),
                    b.getSort() == null ? 0 : b.getSort()));
            String json = objectMapper.writeValueAsString(store);
            systemSettingMapper.upsert(KEY_ASR_CHANNELS, json);
            cachedAsrChannels = store.getChannels();
        } catch (Exception e) {
            throw new BusinessException(500, "保存 ASR 渠道配置失败：" + e.getMessage());
        }
    }

    private String blankToEmpty(String s) {
        return s == null ? "" : s.trim();
    }
}
