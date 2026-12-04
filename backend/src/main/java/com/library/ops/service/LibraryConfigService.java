package com.library.ops.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.library.ai.model.AiChannelConfigService;
import com.library.ai.model.AsrChannelConfigService;
import com.library.ai.prompt.PromptSegmentConfigService;
import com.library.ai.rag.RagConfigService;
import com.library.borrow.service.FineRateConfigService;
import com.library.ai.dto.AiChannelRequest;
import com.library.ai.dto.AsrChannelRequest;

/**
 * 图书馆运营配置门面：统一入口保留旧名 {@code LibraryConfigService}，内部委托各职责单一的配置服务。
 * <p>
 * 本类原为 763 行的多职责大类（AI 渠道 / ASR 渠道 / 罚款费率 / RAG 配置 / Prompt 段），
 * 读写逻辑已按职责拆分到：
 * <ul>
 *   <li>{@link AiChannelConfigService} — AI 渠道 CRUD 与迁移</li>
 *   <li>{@link AsrChannelConfigService} — ASR 渠道 CRUD</li>
 *   <li>{@link FineRateConfigService} — 馆内规则（罚款费率）</li>
 *   <li>{@link RagConfigService} — RAG 检索/切分参数</li>
 *   <li>{@link PromptSegmentConfigService} — AI 可调整 Prompt 段</li>
 * </ul>
 * <p>
 * 数据类型（Channel/AsrChannel/RagConfig）保留在本类：调用方共 12 处引用了嵌套类型
 * 限定名 {@code LibraryConfigService.Channel} 等，Java 嵌套类型限定名无法用继承别名替代。
 * 各子服务直接引用本类类型；后续渐进迁移调用方引用后，本门面可整体移除。
 */
@Service
public class LibraryConfigService {

    // ==== 静态常量转发（保持 KEY_/EMBEDDING_ 静态引用兼容）====

    public static final String KEY_AI_CHANNELS = AiChannelConfigService.KEY_AI_CHANNELS;
    public static final String KEY_AI_CONFIG_LEGACY = AiChannelConfigService.KEY_AI_CONFIG_LEGACY;
    public static final String KEY_ASR_CHANNELS = AsrChannelConfigService.KEY_ASR_CHANNELS;
    public static final String KEY_LIBRARY_RULES = FineRateConfigService.KEY_LIBRARY_RULES;
    public static final String KEY_RAG_CONFIG = RagConfigService.KEY_RAG_CONFIG;
    public static final String EMBEDDING_MODEL_NAME = RagConfigService.EMBEDDING_MODEL_NAME;
    public static final int EMBEDDING_DIM = RagConfigService.EMBEDDING_DIM;
    public static final java.math.BigDecimal DEFAULT_FINE_RATE = FineRateConfigService.DEFAULT_FINE_RATE;

    @Autowired
    private AiChannelConfigService aiChannelConfigService;
    @Autowired
    private AsrChannelConfigService asrChannelConfigService;
    @Autowired
    private FineRateConfigService fineRateConfigService;
    @Autowired
    private RagConfigService ragConfigService;
    @Autowired
    private PromptSegmentConfigService promptSegmentConfigService;

    // ==== AI 渠道（委托 AiChannelConfigService）====

    /** @see AiChannelConfigService#listChannels() */
    public java.util.List<Channel> listChannels() {
        return aiChannelConfigService.listChannels();
    }

    /** @see AiChannelConfigService#getActiveChannel() */
    public Channel getActiveChannel() {
        return aiChannelConfigService.getActiveChannel();
    }

    /** @see AiChannelConfigService#getEnabledChannels() */
    public java.util.List<Channel> getEnabledChannels() {
        return aiChannelConfigService.getEnabledChannels();
    }

    /** @see AiChannelConfigService#addChannel(AiChannelRequest) */
    public Channel addChannel(com.library.ai.dto.AiChannelRequest req) {
        return aiChannelConfigService.addChannel(req);
    }

    /** @see AiChannelConfigService#updateChannel(AiChannelRequest) */
    public Channel updateChannel(com.library.ai.dto.AiChannelRequest req) {
        return aiChannelConfigService.updateChannel(req);
    }

    /** @see AiChannelConfigService#toggleChannel(Long, boolean) */
    public void toggleChannel(Long id, boolean enabled) {
        aiChannelConfigService.toggleChannel(id, enabled);
    }

    /** @see AiChannelConfigService#moveChannel(Long, int) */
    public void moveChannel(Long id, int direction) {
        aiChannelConfigService.moveChannel(id, direction);
    }

    /** @see AiChannelConfigService#deleteChannel(Long) */
    public void deleteChannel(Long id) {
        aiChannelConfigService.deleteChannel(id);
    }

    /** @see AiChannelConfigService#getChannelById(Long) */
    public Channel getChannelById(Long id) {
        return aiChannelConfigService.getChannelById(id);
    }

    // ==== ASR 渠道（委托 AsrChannelConfigService）====

    /** @see AsrChannelConfigService#listAsrChannels() */
    public java.util.List<AsrChannel> listAsrChannels() {
        return asrChannelConfigService.listAsrChannels();
    }

    /** @see AsrChannelConfigService#getActiveAsrChannel() */
    public AsrChannel getActiveAsrChannel() {
        return asrChannelConfigService.getActiveAsrChannel();
    }

    /** @see AsrChannelConfigService#addAsrChannel(AsrChannelRequest) */
    public AsrChannel addAsrChannel(com.library.ai.dto.AsrChannelRequest req) {
        return asrChannelConfigService.addAsrChannel(req);
    }

    /** @see AsrChannelConfigService#updateAsrChannel(AsrChannelRequest) */
    public AsrChannel updateAsrChannel(com.library.ai.dto.AsrChannelRequest req) {
        return asrChannelConfigService.updateAsrChannel(req);
    }

    /** @see AsrChannelConfigService#toggleAsrChannel(Long, boolean) */
    public void toggleAsrChannel(Long id, boolean enabled) {
        asrChannelConfigService.toggleAsrChannel(id, enabled);
    }

    /** @see AsrChannelConfigService#moveAsrChannel(Long, int) */
    public void moveAsrChannel(Long id, int direction) {
        asrChannelConfigService.moveAsrChannel(id, direction);
    }

    /** @see AsrChannelConfigService#deleteAsrChannel(Long) */
    public void deleteAsrChannel(Long id) {
        asrChannelConfigService.deleteAsrChannel(id);
    }

    /** @see AsrChannelConfigService#getAsrChannelById(Long) */
    public AsrChannel getAsrChannelById(Long id) {
        return asrChannelConfigService.getAsrChannelById(id);
    }

    // ==== 馆内规则（委托 FineRateConfigService）====

    /** @see FineRateConfigService#getFineRatePerDay() */
    public java.math.BigDecimal getFineRatePerDay() {
        return fineRateConfigService.getFineRatePerDay();
    }

    /** @see FineRateConfigService#saveFineRate(BigDecimal) */
    public void saveFineRate(java.math.BigDecimal fineRatePerDay) {
        fineRateConfigService.saveFineRate(fineRatePerDay);
    }

    // ==== RAG 配置（委托 RagConfigService）====

    /** @see RagConfigService#getRagConfig() */
    public RagConfig getRagConfig() {
        return ragConfigService.getRagConfig();
    }

    /** @see RagConfigService#saveRagConfig(RagConfig) */
    public void saveRagConfig(RagConfig cfg) {
        ragConfigService.saveRagConfig(cfg);
    }

    /** @see RagConfigService#updateRagEmbeddingInfo(String, int) */
    public void updateRagEmbeddingInfo(String embeddingModel, int embeddingDim) {
        ragConfigService.updateRagEmbeddingInfo(embeddingModel, embeddingDim);
    }

    // ==== AI 可调整 Prompt 段（委托 PromptSegmentConfigService）====

    /** @see PromptSegmentConfigService#loadCustomizablePromptSegment() */
    public String loadCustomizablePromptSegment() {
        return promptSegmentConfigService.loadCustomizablePromptSegment();
    }

    /** @see PromptSegmentConfigService#saveCustomizablePromptSegment(String) */
    public void saveCustomizablePromptSegment(String content) {
        promptSegmentConfigService.saveCustomizablePromptSegment(content);
    }

    // ==== 数据类型（嵌套类型限定名被 12 处引用，保留在此）====

    /**
     * AI 渠道（可变 POJO，便于 Jackson 序列化与控制器读取）。
     */
    @lombok.Data
    @io.swagger.v3.oas.annotations.media.Schema(description = "AI 对话渠道配置")
    public static class Channel {
        @io.swagger.v3.oas.annotations.media.Schema(description = "渠道 ID")
        private Long id;
        @io.swagger.v3.oas.annotations.media.Schema(description = "渠道名称")
        private String name;
        @io.swagger.v3.oas.annotations.media.Schema(description = "服务商标识（如 deepseek / openai）")
        private String provider;
        @io.swagger.v3.oas.annotations.media.Schema(description = "API Key（列表接口不返回，仅内部使用）")
        private String apiKey;
        @io.swagger.v3.oas.annotations.media.Schema(description = "模型名")
        private String model;
        @io.swagger.v3.oas.annotations.media.Schema(description = "接口地址")
        private String endpoint;
        @io.swagger.v3.oas.annotations.media.Schema(description = "是否启用")
        private Boolean enabled;
        /**
         * 是否开启深度思考（思维链 reasoning_content）。默认关闭：
         * 开启后回答更严谨但首字响应更慢、Token 消耗更高；仅思考型模型有效
         * （如 DeepSeek V3.1+/V4）。由管理员按渠道控制，读者无权切换。
         */
        @io.swagger.v3.oas.annotations.media.Schema(description = "是否开启深度思考（思维链）")
        private Boolean thinkingEnabled;
        /** 排序值，越小优先级越高 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "排序值，越小优先级越高")
        private Integer sort;
    }

    /**
     * ASR（语音转文字）渠道（可变 POJO）。
     * <p>
     * 与 AI 对话渠道同构：多渠道 + 启停 + 排序，系统按 sort 顺序使用第一个启用中的渠道。
     * 接口协议统一为「HTTP multipart file + Bearer 鉴权 + 响应取 text 字段」的通用形态，
     * DeepSeek（/v1/tools/asr）、OpenAI / 硅基流动（/v1/audio/transcriptions）均属此类；
     * 讯飞（WebSocket + 签名）等私有协议将来以新增实现的方式扩展，不在本结构中存协议细节。
     */
    @lombok.Data
    @io.swagger.v3.oas.annotations.media.Schema(description = "ASR（语音转文字）渠道配置")
    public static class AsrChannel {
        @io.swagger.v3.oas.annotations.media.Schema(description = "渠道 ID")
        private Long id;
        @io.swagger.v3.oas.annotations.media.Schema(description = "渠道名称")
        private String name;
        /** 转写接口完整地址（如 https://api.deepseek.com/v1/tools/asr） */
        @io.swagger.v3.oas.annotations.media.Schema(description = "转写接口完整地址")
        private String endpoint;
        @io.swagger.v3.oas.annotations.media.Schema(description = "API Key（列表接口不返回，仅内部使用）")
        private String apiKey;
        /** 模型名；DeepSeek 等自动识别的服务商可留空，OpenAI 兼容端点按需填写 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "模型名（可空）")
        private String model;
        @io.swagger.v3.oas.annotations.media.Schema(description = "是否启用")
        private Boolean enabled;
        /** 排序值，越小优先级越高 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "排序值，越小优先级越高")
        private Integer sort;
    }

    /**
     * RAG 检索/切分参数（可在 Web 端在线调整，无需改代码重启）。
     */
    @lombok.Data
    @io.swagger.v3.oas.annotations.media.Schema(description = "RAG 检索/切分参数")
    public static class RagConfig {
        /** RAG 总开关 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "RAG 总开关")
        private Boolean enabled = true;
        /** 检索返回片段数 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "检索返回片段数（1~20）")
        private Integer maxResults = 3;
        /** 相似度下限，低于该分数的片段不注入（防止硬塞不相关片段）。
         *  实测：相关问句 0.79~0.84，无关问句也有 0.70~0.71，故取 0.72 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "相似度下限（0~1），低于该分数的片段不注入")
        private Double minScore = 0.72;
        /** 切片字数 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "切片字数（100~2000）")
        private Integer chunkSize = 400;
        /** 切片重叠字数 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "切片重叠字数（须小于 chunkSize）")
        private Integer chunkOverlap = 60;
        /** 建索引所用 embedding 模型标识 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "建索引所用 embedding 模型标识")
        private String embeddingModel = EMBEDDING_MODEL_NAME;
        /** 向量维度 */
        @io.swagger.v3.oas.annotations.media.Schema(description = "向量维度")
        private Integer embeddingDim = EMBEDDING_DIM;
    }
}
