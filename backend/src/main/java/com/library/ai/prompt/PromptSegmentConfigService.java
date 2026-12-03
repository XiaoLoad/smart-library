package com.library.ai.prompt;

import com.library.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import com.library.ops.service.LibraryConfigService;

/**
 * AI 可调整 Prompt 段服务：人设/语气/称呼的外部文件热加载与在线编辑。
 * <p>
 * 从 {@link LibraryConfigService} 按职责拆出（原 Prompt 段，L740-820）。
 * <p>
 * 加载顺序：外部文件（运行目录 prompts/，支持热更新）→ classpath 内置 → 硬编码兜底。
 * 通过文件最后修改时间 + 文件大小检测变更，避免每次请求读文件。
 * 核心业务规则（工具调用、数据完整性等）硬编码在 {@link AiPrompts}，不受此文件影响。
 */
@Service
public class PromptSegmentConfigService {

    private static final Logger log = LoggerFactory.getLogger(PromptSegmentConfigService.class);

    /** Prompt 模板文件名（classpath 内置 + 外部覆盖） */
    private static final String PROMPT_RESOURCE_PATH = "prompts/library-system-prompt.txt";
    /** 外部 Prompt 文件路径（运行目录下 prompts/，优先于 classpath，支持热更新与在线保存） */
    private static final Path PROMPT_EXTERNAL_PATH = Path.of("prompts", "library-system-prompt.txt");

    // 内存缓存
    private volatile String cachedPromptTemplate;
    private volatile long cachedPromptLastModified;
    private volatile long cachedPromptLength;

    /**
     * 加载可调整 Prompt 段（人设/语气/称呼，热加载）。
     * <p>
     * 加载顺序：外部文件（运行目录 prompts/，支持热更新）→ classpath 内置 → 硬编码兜底。
     * 通过文件最后修改时间 + 文件大小检测变更，避免每次请求读文件。
     */
    public String loadCustomizablePromptSegment() {
        // 1. 外部文件（运行目录下，支持热更新与在线保存）
        if (Files.exists(PROMPT_EXTERNAL_PATH)) {
            try {
                long lastModified = Files.getLastModifiedTime(PROMPT_EXTERNAL_PATH).toMillis();
                long fileSize = Files.size(PROMPT_EXTERNAL_PATH);
                if (cachedPromptTemplate != null
                        && lastModified == cachedPromptLastModified
                        && fileSize == cachedPromptLength) {
                    return cachedPromptTemplate;
                }
                String content = Files.readString(PROMPT_EXTERNAL_PATH, StandardCharsets.UTF_8);
                cachedPromptTemplate = content;
                cachedPromptLastModified = lastModified;
                cachedPromptLength = fileSize;
                log.info("[AI] 可调整 Prompt 段已热加载: {} ({} bytes)", PROMPT_EXTERNAL_PATH, fileSize);
                return content;
            } catch (IOException e) {
                log.warn("[AI] 读取外部 Prompt 文件失败，回退到 classpath: {}", e.getMessage());
            }
        }

        // 2. 外部文件不存在或读取失败 → 使用已缓存模板（可能来自之前的 classpath 加载）
        if (cachedPromptTemplate != null) {
            return cachedPromptTemplate;
        }

        // 3. 首次加载 classpath 资源
        try {
            ClassPathResource resource = new ClassPathResource(PROMPT_RESOURCE_PATH);
            try (InputStream is = resource.getInputStream()) {
                String content = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                cachedPromptTemplate = content;
                log.info("[AI] 可调整 Prompt 段已从 classpath 加载: {} ({} bytes)", PROMPT_RESOURCE_PATH, content.length());
                return content;
            }
        } catch (IOException e) {
            log.warn("[AI] classpath Prompt 加载失败，使用硬编码默认人设: {}", e.getMessage());
        }

        // 4. 兜底：硬编码默认人设（不含核心规则，核心规则由 AiPrompts.CORE_RULES 注入）
        String fallback = """
                你是智慧图书借阅管理系统的 AI 助手「智」。

                风格：
                - 使用中文，简洁友好。
                - 称呼当前用户为 {username}。
                - 涉及日期/金额时按返回值原样表述。
                """;
        cachedPromptTemplate = fallback;
        return fallback;
    }

    /**
     * 保存可调整 Prompt 段到外部文件（运行目录 prompts/library-system-prompt.txt），
     * 保存后即时生效（下一次 AI 对话即使用新内容）。
     */
    public synchronized void saveCustomizablePromptSegment(String content) {
        try {
            Files.createDirectories(PROMPT_EXTERNAL_PATH.getParent());
            Files.writeString(PROMPT_EXTERNAL_PATH, content, StandardCharsets.UTF_8);
            cachedPromptTemplate = content;
            try {
                cachedPromptLastModified = Files.getLastModifiedTime(PROMPT_EXTERNAL_PATH).toMillis();
                cachedPromptLength = Files.size(PROMPT_EXTERNAL_PATH);
            } catch (IOException ignored) {
                // 缓存字段刷新失败不影响保存结果
            }
            log.info("[AI] 可调整 Prompt 段已保存到外部文件: {}", PROMPT_EXTERNAL_PATH.toAbsolutePath());
        } catch (IOException e) {
            throw new BusinessException(500, "保存 Prompt 文件失败：" + e.getMessage());
        }
    }
}
