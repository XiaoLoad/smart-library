package com.library.ai.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.common.BookListLimits;
import com.library.common.exception.BusinessException;
import com.library.security.OutboundUrlGuard;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import com.library.ops.service.LibraryConfigService;
import com.library.ai.chat.AiService;

/**
 * AI 渠道与模型管理：配置加载、多渠道故障转移（冷却/候选排序/错误判定）、
 * 模型实例构建与缓存（流式 + 非流式）、模型列表动态拉取。
 * <p>
 * 从 {@link AiService} 迁出（渠道/模型域的完整内聚块）。
 * 模型缓存 Map 随类迁移，单例持有，避免重复创建 OkHttpClient。
 */
@Slf4j
@Component
public class AiModelFactory {

    /** 模型流式调用总时长上限（OkHttp call timeout 覆盖整个流式过程，含深度思考阶段；
    // 60s 会在思考型模型长回复中途掐断流导致末尾断字，故放宽至 5 分钟，与 SSE 容器超时对齐） */
    private static final long MODEL_TIMEOUT_SECONDS = 300L;
    /** 建议追问：模型调用超时（秒）——辅助任务必须快速返回，失败静默不影响主对话 */
    private static final long FOLLOW_UP_TIMEOUT_SECONDS = 20L;
    /** 管理员自由分析 SQL 生成超时（秒）与输出上限：只输出一段 JSON+SQL，需足够但不过长 */
    private static final long ANALYTICS_TIMEOUT_SECONDS = 30L;
    private static final int ANALYTICS_MAX_TOKENS = 1200;
    /** 渠道冷却时长：刚被上游拒绝的渠道在此时间内不再作为首选，避免每次对话都先撞一次限流 */
    private static final long CHANNEL_COOLDOWN_MS = 60_000L;

    @Autowired private LibraryConfigService libraryConfigService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private OutboundUrlGuard outboundUrlGuard;

    /** 缓存各渠道配置构建的流式模型（key = 配置 hash）。故障转移时多渠道并存复用，避免重复创建 OkHttpClient */
    private final Map<String, OpenAiStreamingChatModel> modelCache = new ConcurrentHashMap<>();

    /** 缓存各渠道配置构建的非流式模型（key = 配置 hash）。建议追问等辅助任务使用，独立超时更快失败 */
    private final Map<String, OpenAiChatModel> syncModelCache = new ConcurrentHashMap<>();

    /** 缓存书单导读生成用的非流式模型（输出上限与超时都高于建议追问，单独缓存避免串用） */
    private final Map<String, OpenAiChatModel> bookListModelCache = new ConcurrentHashMap<>();

    /** 缓存管理员自由分析 SQL 生成用的非流式模型 */
    private final Map<String, OpenAiChatModel> analyticsModelCache = new ConcurrentHashMap<>();

    /** 缓存确认档“漏调写工具”纠偏重试用非流式模型（需容纳工具调用 JSON + 简短说明） */
    private final Map<String, OpenAiChatModel> guardRetryModelCache = new ConcurrentHashMap<>();
    /** 纠偏重试模型超时（秒）与输出上限 */
    private static final long GUARD_RETRY_TIMEOUT_SECONDS = 30L;
    private static final int GUARD_RETRY_MAX_TOKENS = 800;

    // 模型请求/响应日志开关（application.yml app.ai.log-requests/log-responses）
    // 完整 prompt 含用户借阅记录等个人信息，日志打开等于把 PII 写进日志文件——生产必须关闭
    @Value("${app.ai.log-requests:true}")
    private boolean logRequestsEnabled;
    @Value("${app.ai.log-responses:true}")
    private boolean logResponsesEnabled;

    /** 当前主渠道配置（第一个启用渠道）；无启用渠道时返回全空配置 */
    public AiConfig loadConfig() {
        List<AiConfig> configs = loadEnabledConfigs();
        return configs.isEmpty() ? AiConfig.empty() : configs.get(0);
    }

    /** 全部启用渠道的配置（按 sort 升序）。 */
    public List<AiConfig> loadEnabledConfigs() {
        List<LibraryConfigService.Channel> channels = libraryConfigService.getEnabledChannels();
        List<AiConfig> configs = new ArrayList<>(channels.size());
        for (LibraryConfigService.Channel ch : channels) {
            String endpoint = str(ch.getEndpoint(), "");
            // 出站地址安全校验：防止历史配置或绕过保存校验的数据把请求导向内网
            if (!endpoint.isBlank()) {
                outboundUrlGuard.validate(endpoint, "AI 渠道接口");
            }
            configs.add(new AiConfig(
                    ch.getId(),
                    str(ch.getName(), ""),
                    str(ch.getProvider(), ""),
                    str(ch.getApiKey(), ""),
                    str(ch.getModel(), ""),
                    endpoint,
                    Boolean.TRUE.equals(ch.getThinkingEnabled())));
        }
        return configs;
    }

    /** 渠道冷却表：channelId → 冷却截止时间戳（毫秒） */
    private final Map<Long, Long> channelCooldownUntil = new ConcurrentHashMap<>();

    /** 标记渠道进入冷却期：刚被上游拒绝的渠道在此时间内不再作为首选 */
    public void markCooldown(Long channelId) {
        if (channelId != null) {
            channelCooldownUntil.put(channelId, System.currentTimeMillis() + CHANNEL_COOLDOWN_MS);
        }
    }

    /**
     * B4：截取异常链的错误摘要用于尝试审计条目（取首个非空 message，限 120 字符）。
     * 审计列是 TEXT 且条目在 JSON 数组内，截断保证单条不撑爆展示；完整原文仍在 error_msg 与日志。
     */
    public String truncateAttempt(Throwable err) {
        for (Throwable t = err; t != null; t = t.getCause()) {
            if (t.getMessage() != null && !t.getMessage().isBlank()) {
                String s = t.getMessage().replaceAll("\\s+", " ").trim();
                return s.length() > 120 ? s.substring(0, 120) + "…" : s;
            }
        }
        return err == null ? "" : err.getClass().getSimpleName();
    }

    /**
     * 对话的渠道尝试顺序：启用渠道按 sort 升序，其中未冷却的排前、冷却中的垫底兜底。
     */
    public List<AiConfig> orderedCandidates() {
        List<AiConfig> all = loadEnabledConfigs();
        List<AiConfig> healthy = new ArrayList<>(all.size());
        List<AiConfig> cooling = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (AiConfig c : all) {
            Long until = c.channelId() == null ? null : channelCooldownUntil.get(c.channelId());
            (until != null && until > now ? cooling : healthy).add(c);
        }
        healthy.addAll(cooling);
        return healthy;
    }

    /**
     * 渠道故障转移判定：上游限流/过载/超时/连接失败/key 无效时值得换渠道再试；
     * 请求参数类错误（400）换渠道结果相同，不切换。
     * <p>
     * LangChain4j 异常的 message 通常含 HTTP 状态码与上游响应体（如硅基流动 50609 限流 JSON），
     * 沿 cause 链做宽松关键字匹配即可；误判的代价只是多试一个渠道，最终仍有统一报错兜底。
     */
    public boolean isSwitchableError(Throwable err) {
        StringBuilder s = new StringBuilder();
        for (Throwable t = err; t != null && s.length() < 2000; t = t.getCause()) {
            if (t.getMessage() != null) {
                s.append(t.getMessage().toLowerCase()).append(' ');
            }
            s.append(t.getClass().getSimpleName().toLowerCase()).append(' ');
        }
        String msg = s.toString();
        return msg.contains("50609") || msg.contains("429") || msg.contains("rate limit") || msg.contains("too busy")
                || msg.contains("503") || msg.contains("502") || msg.contains("bad gateway") || msg.contains("service unavailable")
                // 上游 500/internal_error 同属服务端瞬态故障，零输出时切换下一候选渠道重跑
                || msg.contains("500") || msg.contains("internal error") || msg.contains("internal_error")
                || msg.contains("timeout") || msg.contains("timed out") || msg.contains("connection")
                || msg.contains("401") || msg.contains("403") || msg.contains("unauthorized") || msg.contains("forbidden")
                // DeepSeek 401 响应体不含状态码，靠语义关键字识别密钥失效（实测消息形如
                // "Authentication Fails, Your api key: ... is invalid"，code=authentication_error）
                || msg.contains("authentication") || msg.contains("invalid api key")
                || msg.contains("interrupted");
    }

    /**
     * 把上游原始错误文本（HTTP 响应体 JSON、堆栈片段等）净化为用户可读文案。
     * <p>
     * LangChain4j 异常 message 常为上游响应体原文（形如 {@code {"error":{"message":"Internal Server
     * Error (request_id: ...)","type":"internal_error",...}}}），原样推给用户只是噪音；
     * 完整原文仅进服务端日志与 Agent 轨迹，前端 error 事件只收净化文案。
     */
    public String friendlyModelError(String raw) {
        if (raw == null || raw.isBlank()) {
            return "AI 服务暂时不可用，请稍后重试";
        }
        String s = raw.toLowerCase();
        if (s.contains("internal_error") || s.contains("internal error")) {
            return "模型服务暂时不可用（上游内部错误），请稍后重试";
        }
        if (s.contains("authentication") || s.contains("invalid api key")
                || s.contains("401") || s.contains("403")
                || s.contains("unauthorized") || s.contains("forbidden")) {
            return "模型服务认证失败，请检查渠道 API Key 配置";
        }
        if (s.contains("429") || s.contains("rate limit") || s.contains("50609") || s.contains("too busy")) {
            return "模型服务限流中，请稍后重试";
        }
        if (s.contains("502") || s.contains("503") || s.contains("bad gateway") || s.contains("service unavailable")) {
            return "模型服务过载，请稍后重试";
        }
        if (s.contains("timeout") || s.contains("timed out") || s.contains("connection") || s.contains("interrupted")) {
            return "模型服务连接异常，请稍后重试";
        }
        if (raw.trim().startsWith("{") || raw.trim().startsWith("<") || raw.length() > 200) {
            return "模型服务返回异常，请稍后重试";
        }
        return raw;
    }

    /** 渠道展示名：优先渠道名，缺省回落「模型名」或「主渠道」。 */
    public String channelLabel(AiConfig cfg) {
        if (cfg.name() != null && !cfg.name().isBlank()) {
            return cfg.name();
        }
        return cfg.model() == null || cfg.model().isBlank() ? "主渠道" : cfg.model();
    }

    /** 流式模型构建（主对话），配置 hash 缓存复用 */
    public OpenAiStreamingChatModel getOrBuildModel(AiConfig cfg) {
        String hash = cfg.provider() + "|" + cfg.apiKey() + "|" + cfg.model() + "|" + cfg.endpoint()
                + "|thinking=" + cfg.thinkingEnabled()
                + "|log=" + logRequestsEnabled + "," + logResponsesEnabled;
        OpenAiStreamingChatModel cached = modelCache.get(hash);
        if (cached != null) {
            return cached;
        }
        // endpoint 可能是完整 chat/completions URL，需转为 baseUrl（LangChain4j 会自动追加 /chat/completions）
        String baseUrl = resolveBaseUrl(cfg.endpoint(), cfg.provider());
        var builder = OpenAiStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(cfg.apiKey())
                .modelName(cfg.model());
        if (cfg.thinkingEnabled()) {
            // 深度思考（思维链）开启：returnThinking 解析响应中的 reasoning_content，
            // sendThinking 在后续轮次（含工具调用）自动回传思维链——满足 DeepSeek 思考模式
            // 「工具调用轮必须回传 reasoning_content」的协议要求，由框架原生处理。
            // 无 reasoning_content 的服务商（通义/Kimi 等未开启思考时）该字段为 null，
            // 不会序列化进请求体，互不影响。
            builder.returnThinking(true).sendThinking(true);
        } else {
            // 深度思考关闭：DeepSeek V3.1+/V4 默认开启思考且无法通过缺省参数关闭，
            // 需装饰 HTTP 客户端在请求体注入 thinking:disabled；其他厂商默认即不思考，
            // 装饰器只改写 DeepSeek 模型请求，不影响其他渠道。
            builder.httpClientBuilder(new DeepSeekThinkingDisableHttpClient.Builder());
        }
        OpenAiStreamingChatModel model = builder
                // 模型调用超时：避免长时间无响应卡死 SSE（参考 langchain4j-examples）
                .timeout(Duration.ofSeconds(MODEL_TIMEOUT_SECONDS))
                // 请求/响应日志：便于排查调用失败、token 用量等问题（app.ai.log-* 配置，生产建议关闭）
                .logRequests(logRequestsEnabled)
                .logResponses(logResponsesEnabled)
                .build();
        modelCache.put(hash, model);
        return model;
    }

    /** 非流式模型构建（建议追问等辅助任务），配置 hash 缓存复用 */
    public OpenAiChatModel getOrBuildSyncModel(AiConfig cfg) {
        String hash = cfg.provider() + "|" + cfg.apiKey() + "|" + cfg.model() + "|" + cfg.endpoint()
                + "|sync|log=" + logRequestsEnabled + "," + logResponsesEnabled;
        OpenAiChatModel cached = syncModelCache.get(hash);
        if (cached != null) {
            return cached;
        }
        String baseUrl = resolveBaseUrl(cfg.endpoint(), cfg.provider());
        OpenAiChatModel model = OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(cfg.apiKey())
                .modelName(cfg.model())
                // 辅助任务关思考：即使渠道开了深度思考，这里也注入 thinking:disabled，
                // 思维链只在用户对话的主流式请求里展开（两模型实例互不影响）。
                // 装饰器只改写 DeepSeek 协议请求体，其他厂商不序列化该字段，互不干扰
                .httpClientBuilder(new DeepSeekThinkingDisableHttpClient.Builder())
                // 限制输出长度：3 条短句 + JSON 语法的上限（留余量防截断），避免生成冗长输出拖慢返回
                .maxTokens(200)
                .timeout(Duration.ofSeconds(FOLLOW_UP_TIMEOUT_SECONDS))
                // 建议追问是增强能力：单渠道超时不再自动重试，避免失败时长时间占用请求
                .maxRetries(0)
                .logRequests(logRequestsEnabled)
                .logResponses(logResponsesEnabled)
                .build();
        syncModelCache.put(hash, model);
        return model;
    }

    /**
     * 书单导读生成用非流式模型：关闭深度思考，输出上限与超时按书单场景单独配置。
     * 不复用建议追问模型（后者只有 200 tokens / 20 秒，生成导读会被截断）。
     */
    public OpenAiChatModel getOrBuildBookListModel(AiConfig cfg) {
        String hash = cfg.provider() + "|" + cfg.apiKey() + "|" + cfg.model() + "|" + cfg.endpoint()
                + "|booklist|log=" + logRequestsEnabled + "," + logResponsesEnabled;
        OpenAiChatModel cached = bookListModelCache.get(hash);
        if (cached != null) {
            return cached;
        }
        String baseUrl = resolveBaseUrl(cfg.endpoint(), cfg.provider());
        OpenAiChatModel model = OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(cfg.apiKey())
                .modelName(cfg.model())
                // 结构化 JSON 生成不需要思维链；关闭思考避免输出被 reasoning 挤占
                .httpClientBuilder(new DeepSeekThinkingDisableHttpClient.Builder())
                .maxTokens(BookListLimits.AI_MAX_TOKENS)
                .timeout(Duration.ofSeconds(BookListLimits.AI_TIMEOUT_SECONDS))
                // 关闭内置重试：单渠道超时不再自动重试 2 次（避免 3 倍等待与 RetryUtils 堆栈告警），
                // 由 BookListAiService 按渠道故障转移并走本地兜底
                .maxRetries(BookListLimits.AI_MODEL_RETRIES)
                .logRequests(logRequestsEnabled)
                .logResponses(logResponsesEnabled)
                .build();
        bookListModelCache.put(hash, model);
        return model;
    }

    /**
     * 管理员自由分析 SQL 生成用非流式模型：关闭深度思考，输出上限只容纳 JSON + 单条 SQL。
     * 不复用书单/建议追问模型，避免 maxTokens/超时相互挤压。
     */
    public OpenAiChatModel getOrBuildAnalyticsModel(AiConfig cfg) {
        String hash = cfg.provider() + "|" + cfg.apiKey() + "|" + cfg.model() + "|" + cfg.endpoint()
                + "|analytics|log=" + logRequestsEnabled + "," + logResponsesEnabled;
        OpenAiChatModel cached = analyticsModelCache.get(hash);
        if (cached != null) {
            return cached;
        }
        String baseUrl = resolveBaseUrl(cfg.endpoint(), cfg.provider());
        OpenAiChatModel model = OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(cfg.apiKey())
                .modelName(cfg.model())
                .httpClientBuilder(new DeepSeekThinkingDisableHttpClient.Builder())
                .maxTokens(ANALYTICS_MAX_TOKENS)
                .timeout(Duration.ofSeconds(ANALYTICS_TIMEOUT_SECONDS))
                .maxRetries(0)
                .logRequests(logRequestsEnabled)
                .logResponses(logResponsesEnabled)
                .build();
        analyticsModelCache.put(hash, model);
        return model;
    }

    /**
     * 确认档“回复声称已发起授权/办理但未调用写工具”时的纠偏重试用非流式模型：
     * 关思考、输出上限与超时高于建议追问（需容纳工具调用 JSON + 简短收尾说明），
     * 与建议追问/书单/分析模型分缓存，避免参数互相挤压。
     */
    public OpenAiChatModel getOrBuildGuardRetryModel(AiConfig cfg) {
        String hash = cfg.provider() + "|" + cfg.apiKey() + "|" + cfg.model() + "|" + cfg.endpoint()
                + "|guard-retry|log=" + logRequestsEnabled + "," + logResponsesEnabled;
        OpenAiChatModel cached = guardRetryModelCache.get(hash);
        if (cached != null) {
            return cached;
        }
        String baseUrl = resolveBaseUrl(cfg.endpoint(), cfg.provider());
        OpenAiChatModel model = OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(cfg.apiKey())
                .modelName(cfg.model())
                .httpClientBuilder(new DeepSeekThinkingDisableHttpClient.Builder())
                .maxTokens(GUARD_RETRY_MAX_TOKENS)
                .timeout(Duration.ofSeconds(GUARD_RETRY_TIMEOUT_SECONDS))
                .maxRetries(0)
                .logRequests(logRequestsEnabled)
                .logResponses(logResponsesEnabled)
                .build();
        guardRetryModelCache.put(hash, model);
        return model;
    }

    // 模型列表动态拉取

    /**
     * 从 AI 服务商 API 动态拉取可用模型列表。
     * <p>
     * 各厂商均兼容 OpenAI GET /models 格式，响应为：
     * <pre>{ "object": "list", "data": [{ "id": "...", "owned_by": "..." }] }</pre>
     *
     * @param provider 服务商（可选，空则用已保存配置）
     * @param apiKey  API Key（可选，空则用已保存配置）
     * @param endpoint 接口地址（可选，空则用已保存配置）
     */
    public List<Map<String, String>> fetchAvailableModels(String provider, String apiKey, String endpoint) {
        AiConfig cfg = loadConfig();
        String p = (provider != null && !provider.isBlank()) ? provider : cfg.provider();
        String key = (apiKey != null && !apiKey.isBlank()) ? apiKey : cfg.apiKey();
        String ep = (endpoint != null && !endpoint.isBlank()) ? endpoint : cfg.endpoint();

        if (key == null || key.isBlank()) {
            throw new BusinessException(400, "请先配置 API Key");
        }
        if (ep != null && !ep.isBlank()) {
            outboundUrlGuard.validate(ep, "AI 渠道接口");
        }

        String modelsUrl = deriveModelsUrl(p, ep);
        if (modelsUrl == null) {
            throw new BusinessException(400, "无法确定模型列表接口地址，请检查接口地址配置");
        }

        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(modelsUrl))
                    .header("Authorization", "Bearer " + key)
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                throw new BusinessException(400, "服务商返回错误（HTTP " + response.statusCode() + "）");
            }

            JsonNode root = objectMapper.readTree(response.body());
            JsonNode data = root.get("data");
            if (data == null || !data.isArray()) {
                throw new BusinessException(500, "模型列表格式异常，无法解析");
            }

            List<Map<String, String>> models = new ArrayList<>();
            for (JsonNode m : data) {
                String id = m.has("id") ? m.get("id").asText() : null;
                if (id != null && !id.isBlank()) {
                    models.add(Map.of("id", id, "name", id));
                }
            }
            models.sort(Comparator.comparing(m -> m.get("id")));
            if (models.isEmpty()) {
                throw new BusinessException(404, "服务商未返回任何可用模型");
            }
            return models;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(500, "拉取模型列表失败：" + e.getMessage());
        }
    }

    /**
     * 根据服务商和接口地址推导模型列表 API URL。
     * 各 OpenAI 兼容服务商的模型列表路径一般为 baseUrl + /models。
     */
    private String deriveModelsUrl(String provider, String endpoint) {
        // 优先从接口地址推导：去掉 /chat/completions 后缀，追加 /models
        if (endpoint != null && !endpoint.isBlank()) {
            String base = endpoint;
            int idx = base.indexOf("/chat/completions");
            if (idx > 0) {
                return base.substring(0, idx) + "/models";
            }
            idx = base.indexOf("/chatcompletion");
            if (idx > 0) {
                return base.substring(0, idx) + "/models";
            }
        }
        // 回退到服务商默认地址
        if (provider == null) {
            return null;
        }
        return switch (provider) {
            case "openai" -> "https://api.openai.com/v1/models";
            case "deepseek" -> "https://api.deepseek.com/models";
            case "qwen" -> "https://dashscope.aliyuncs.com/compatible-mode/v1/models";
            case "moonshot" -> "https://api.moonshot.cn/v1/models";
            case "zhipu" -> "https://open.bigmodel.cn/api/paas/v4/models";
            case "baichuan" -> "https://api.baichuan-ai.com/v1/models";
            case "minimax" -> "https://api.minimax.chat/v1/models";
            default -> null;
        };
    }

    /**
     * 将用户填写的接口地址规范化为 baseUrl；为空时按服务商回退默认地址。
     * 用户可能填写完整 chat/completions URL，需去掉后缀；LangChain4j 会自动追加 /chat/completions。
     */
    private String resolveBaseUrl(String endpoint, String provider) {
        String baseUrl = normalizeBaseUrl(endpoint);
        if (baseUrl == null || baseUrl.isBlank()) {
            String p = provider == null ? "deepseek" : provider;
            return switch (p) {
                case "openai" -> "https://api.openai.com/v1";
                case "deepseek" -> "https://api.deepseek.com";
                case "qwen" -> "https://dashscope.aliyuncs.com/compatible-mode/v1";
                case "moonshot" -> "https://api.moonshot.cn/v1";
                case "zhipu" -> "https://open.bigmodel.cn/api/paas/v4";
                case "baichuan" -> "https://api.baichuan-ai.com/v1";
                case "minimax" -> "https://api.minimax.chat/v1";
                default -> "https://api.deepseek.com";
            };
        }
        return baseUrl;
    }

    /**
     * 将用户填写的接口地址规范化为 baseUrl。
     * 用户可能填写完整 chat/completions URL，需去掉后缀；LangChain4j 会自动追加 /chat/completions。
     */
    private String normalizeBaseUrl(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            return "";
        }
        String url = endpoint.trim();
        int idx = url.indexOf("/chat/completions");
        if (idx > 0) {
            return url.substring(0, idx);
        }
        idx = url.indexOf("/chatcompletion");
        if (idx > 0) {
            return url.substring(0, idx);
        }
        return url;
    }

    private String str(Object o, String def) {
        return o == null || o.toString().isBlank() ? def : o.toString();
    }
}
