package com.library.borrow.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.common.exception.BusinessException;
import com.library.ops.entity.SystemSetting;
import com.library.ops.mapper.SystemSettingMapper;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Map;
import com.library.ops.service.LibraryConfigService;

/**
 * 馆内规则配置服务：逾期罚款费率等运营参数。
 * <p>
 * 从 {@link LibraryConfigService} 按职责拆出（原馆内规则段，L578-623）。
 * 存储：system_settings 键值表（key={@value #KEY_LIBRARY_RULES}），
 * 解析结果在内存缓存，写操作后失效重读。
 */
@Service
public class FineRateConfigService {

    private static final Logger log = LoggerFactory.getLogger(FineRateConfigService.class);

    public static final String KEY_LIBRARY_RULES = "library_rules";

    /** 默认逾期罚款费率（元/天），与历史硬编码值保持一致 */
    public static final BigDecimal DEFAULT_FINE_RATE = new BigDecimal("0.50");

    @Autowired
    private SystemSettingMapper systemSettingMapper;
    @Autowired
    private ObjectMapper objectMapper;

    // 内存缓存
    private volatile BigDecimal cachedFineRate;

    /**
     * 逾期罚款费率（元/天）。未配置或解析失败时返回默认值 0.50。
     */
    public BigDecimal getFineRatePerDay() {
        BigDecimal cached = cachedFineRate;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (cachedFineRate != null) {
                return cachedFineRate;
            }
            BigDecimal rate = DEFAULT_FINE_RATE;
            SystemSetting s = systemSettingMapper.selectByKey(KEY_LIBRARY_RULES);
            if (s != null && s.getSettingValue() != null && !s.getSettingValue().isBlank()) {
                try {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = objectMapper.readValue(s.getSettingValue(), Map.class);
                    Object v = m.get("fineRatePerDay");
                    if (v != null && !v.toString().isBlank()) {
                        rate = new BigDecimal(v.toString());
                    }
                } catch (Exception e) {
                    log.warn("[配置] library_rules 解析失败，使用默认罚款费率: {}", e.getMessage());
                }
            }
            cachedFineRate = rate;
            return rate;
        }
    }

    /**
     * 保存馆内规则（目前仅罚款费率，后续扩展字段同样写入此 JSON）。
     */
    public synchronized void saveFineRate(BigDecimal fineRatePerDay) {
        try {
            String json = objectMapper.writeValueAsString(Map.of("fineRatePerDay", fineRatePerDay));
            systemSettingMapper.upsert(KEY_LIBRARY_RULES, json);
            cachedFineRate = fineRatePerDay;
            log.info("[配置] 逾期罚款费率已更新为 {} 元/天", fineRatePerDay);
        } catch (Exception e) {
            throw new BusinessException(500, "保存馆内规则失败：" + e.getMessage());
        }
    }
}
