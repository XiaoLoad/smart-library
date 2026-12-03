package com.library.ai.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.common.exception.BusinessException;
import com.library.ops.entity.SystemSetting;
import com.library.ops.mapper.SystemSettingMapper;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.library.ops.service.LibraryConfigService;

/**
 * RAG 知识库配置服务：检索/切分参数在线调整与 embedding 模型签名记录。
 * <p>
 * 从 {@link LibraryConfigService} 按职责拆出（原 RAG 配置段，L625-738）。
 * 数据类型 {@link LibraryConfigService.RagConfig} 保留在门面（嵌套类型限定名被
 * 多处引用），本服务直接引用门面类型。
 * 存储：system_settings 键值表（key={@value #KEY_RAG_CONFIG}），
 * 解析结果在内存缓存，保存后立即生效（新的检索请求按新参数执行）。
 */
@Service
public class RagConfigService {

    private static final Logger log = LoggerFactory.getLogger(RagConfigService.class);

    public static final String KEY_RAG_CONFIG = "rag_config";
    /** 当前使用的本地中文 embedding 模型标识（启动校验用：与配置不符则强制重建索引） */
    public static final String EMBEDDING_MODEL_NAME = "bge-small-zh-v15-q";
    /** bge-small-zh-v1.5 隐藏层维度；实测 BgeSmallZhV15QuantizedEmbeddingModel.dimension() = 512 */
    public static final int EMBEDDING_DIM = 512;

    @Autowired
    private SystemSettingMapper systemSettingMapper;
    @Autowired
    private ObjectMapper objectMapper;

    private volatile LibraryConfigService.RagConfig cachedRagConfig;

    /**
     * RAG 配置。未配置或字段缺失时返回默认值（不落种子行，避免空值覆盖默认）。
     */
    public LibraryConfigService.RagConfig getRagConfig() {
        LibraryConfigService.RagConfig cached = cachedRagConfig;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (cachedRagConfig != null) {
                return cachedRagConfig;
            }
            LibraryConfigService.RagConfig cfg = new LibraryConfigService.RagConfig();
            SystemSetting s = systemSettingMapper.selectByKey(KEY_RAG_CONFIG);
            if (s != null && s.getSettingValue() != null && !s.getSettingValue().isBlank()) {
                try {
                    cfg = objectMapper.readValue(s.getSettingValue(), LibraryConfigService.RagConfig.class);
                } catch (Exception e) {
                    log.warn("[配置] rag_config 解析失败，使用默认参数: {}", e.getMessage());
                    cfg = new LibraryConfigService.RagConfig();
                }
            }
            normalize(cfg);
            cachedRagConfig = cfg;
            return cfg;
        }
    }

    /**
     * 保存 RAG 配置（保存后立即生效，新的检索请求按新参数执行）。
     */
    public synchronized void saveRagConfig(LibraryConfigService.RagConfig cfg) {
        try {
            normalize(cfg);
            systemSettingMapper.upsert(KEY_RAG_CONFIG, objectMapper.writeValueAsString(cfg));
            cachedRagConfig = cfg;
            log.info("[配置] RAG 参数已更新：enabled={} maxResults={} minScore={} chunkSize={} chunkOverlap={}",
                    cfg.getEnabled(), cfg.getMaxResults(), cfg.getMinScore(), cfg.getChunkSize(), cfg.getChunkOverlap());
        } catch (Exception e) {
            throw new BusinessException(500, "保存 RAG 配置失败：" + e.getMessage());
        }
    }

    /**
     * 记录本次建索引实际使用的模型与维度（索引重建完成后调用）。
     * 模型/维度与记录不符是「必须重建索引」的判据，因此重建后要回写。
     */
    public synchronized void updateRagEmbeddingInfo(String embeddingModel, int embeddingDim) {
        LibraryConfigService.RagConfig cfg = getRagConfig();
        if (embeddingModel.equals(cfg.getEmbeddingModel()) && cfg.getEmbeddingDim() == embeddingDim) {
            return;
        }
        cfg.setEmbeddingModel(embeddingModel);
        cfg.setEmbeddingDim(embeddingDim);
        saveRagConfig(cfg);
    }

    /** 缺省值兜底：键存在但值为 null / 非法时按默认值处理 */
    private static void normalize(LibraryConfigService.RagConfig cfg) {
        LibraryConfigService.RagConfig d = new LibraryConfigService.RagConfig();
        if (cfg.getEnabled() == null) {
            cfg.setEnabled(d.getEnabled());
        }
        if (cfg.getMaxResults() == null || cfg.getMaxResults() < 1) {
            cfg.setMaxResults(d.getMaxResults());
        }
        if (cfg.getMinScore() == null || cfg.getMinScore() < 0 || cfg.getMinScore() > 1) {
            cfg.setMinScore(d.getMinScore());
        }
        if (cfg.getChunkSize() == null || cfg.getChunkSize() < 50) {
            cfg.setChunkSize(d.getChunkSize());
        }
        if (cfg.getChunkOverlap() == null || cfg.getChunkOverlap() < 0) {
            cfg.setChunkOverlap(d.getChunkOverlap());
        }
        if (cfg.getEmbeddingModel() == null || cfg.getEmbeddingModel().isBlank()) {
            cfg.setEmbeddingModel(d.getEmbeddingModel());
        }
        if (cfg.getEmbeddingDim() == null || cfg.getEmbeddingDim() < 1) {
            cfg.setEmbeddingDim(d.getEmbeddingDim());
        }
    }
}
