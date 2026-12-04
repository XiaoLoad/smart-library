package com.library.ai.controller;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.library.common.EnabledStatus;
import com.library.common.PageClamp;
import com.library.common.PageResult;
import com.library.common.Result;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.ai.dto.RagConfigRequest;
import com.library.ai.dto.RagConfigVo;
import com.library.ai.dto.RagIndexResultVo;
import com.library.ai.dto.RagSearchItemVo;
import com.library.ai.dto.RagTextRequest;
import com.library.ai.rag.entity.RagDocument;
import com.library.ai.rag.entity.RagSegment;
import com.library.ai.rag.mapper.RagDocumentMapper;
import com.library.ai.rag.mapper.RagSegmentMapper;
import com.library.security.CurrentUser;
import com.library.ops.service.LibraryConfigService;
import com.library.ai.rag.RagIndexService;
import com.library.ai.rag.RagRetriever;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.library.ai.rag.RagSearchResult;
import com.library.ai.rag.RagSource;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * RAG 知识库管理控制器（仅管理员）。
 * <p>
 * 首期文档来源仅两类：上传 txt/md（只解析文本入库，不保留原文件，避免任意文件上传与路径穿越）、
 * 粘贴文本录入。书目同步（{@code source_type=book}）为预留。
 */
@Tag(name = "RAG 知识库", description = "知识库文档管理、切片查看、检索测试与配置（仅管理员）")
@RestController
@RequestMapping("/rag")
public class RagController {

    /** 允许上传的扩展名白名单 */
    private static final List<String> ALLOWED_EXTENSIONS = List.of(".txt", ".md");

    @Autowired
    private RagIndexService ragIndexService;
    @Autowired
    private RagRetriever ragRetriever;
    @Autowired
    private RagDocumentMapper documentMapper;
    @Autowired
    private RagSegmentMapper segmentMapper;
    @Autowired
    private LibraryConfigService configService;

    /** 仅管理员可操作 */
    private void requireAdmin() {
        CurrentUser cu = CurrentUser.get();
        if (cu == null || cu.getUserType() == null || cu.getUserType() != UserType.ADMIN) {
            throw new BusinessException(403, "仅管理员可操作");
        }
    }

    // 文档

    /**
     * 文档列表（分页）。
     */
    @Operation(summary = "文档列表（管理员）", description = "分页，可按标题关键词与可见范围（public/admin）过滤")
    @GetMapping("/documents")
    public Result<PageResult<RagDocument>> listDocuments(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") Integer page,
            @Parameter(description = "每页条数") @RequestParam(defaultValue = "10") Integer size,
            @Parameter(description = "标题关键词") @RequestParam(required = false) String keyword,
            @Parameter(description = "可见范围：public-读者可见，admin-仅管理员") @RequestParam(required = false) String scope) {
        requireAdmin();
        PageHelper.startPage(PageClamp.page(page), PageClamp.size(size));
        List<RagDocument> list = documentMapper.selectPage(keyword, scope);
        PageInfo<RagDocument> info = new PageInfo<>(list);
        return Result.success(new PageResult<>(info.getList(), info.getTotal()));
    }

    /**
     * 上传 txt/md 文件入库（只解析文本，不保存原文件）。
     */
    @Operation(summary = "上传文档（管理员）",
            description = "仅支持 txt/md 文本文件；只解析文本入库，不保存原文件。title 缺省取文件名（去扩展名）。")
    @PostMapping("/documents/upload")
    public Result<RagDocument> uploadDocument(
            @Parameter(description = "txt/md 文本文件") @RequestParam("file") MultipartFile file,
            @Parameter(description = "文档标题，缺省取文件名（去扩展名）") @RequestParam(required = false) String title,
            @Parameter(description = "可见范围：public-读者可见，admin-仅管理员") @RequestParam(defaultValue = "public") String scope) {
        requireAdmin();
        if (file == null || file.isEmpty()) {
            throw new BusinessException(400, "请选择要上传的文件");
        }
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        String lower = filename.toLowerCase();
        if (ALLOWED_EXTENSIONS.stream().noneMatch(lower::endsWith)) {
            throw new BusinessException(400, "仅支持 txt / md 文本文件");
        }
        String docTitle = (title == null || title.isBlank())
                ? filename.replaceAll("\\.[^.]+$", "")
                : title.trim();
        return Result.success("文档已入库", ragIndexService.createDocument(docTitle, scope, readAsText(file)));
    }

    /**
     * 粘贴文本入库。
     */
    @Operation(summary = "粘贴文本入库（管理员）")
    @PostMapping("/documents/text")
    public Result<RagDocument> createByText(@Valid @RequestBody RagTextRequest req) {
        requireAdmin();
        return Result.success("文档已入库",
                ragIndexService.createDocument(req.getTitle(), req.getScope(), req.getContent()));
    }

    /**
     * 启用 / 停用文档（停用后立即不再被检索命中，片段保留；重新启用按原向量回填索引）。
     */
    @Operation(summary = "启停文档（管理员）", description = "停用后立即不再被检索命中，片段保留；重新启用按原向量回填索引。status：1 启用 / 0 停用")
    @PutMapping("/documents/{id}/status")
    public Result<Void> updateStatus(@Parameter(description = "文档 ID") @PathVariable Long id,
                                     @Parameter(description = "状态：1-启用，0-停用") @RequestParam Integer status) {
        requireAdmin();
        ragIndexService.setDocumentStatus(id, status != null && status == EnabledStatus.ENABLED
                ? EnabledStatus.ENABLED : EnabledStatus.DISABLED);
        return Result.success("状态已更新", null);
    }

    /**
     * 删除文档（连带片段，并移出内存索引）。
     */
    @Operation(summary = "删除文档（管理员）", description = "连带删除片段并移出内存索引")
    @DeleteMapping("/documents/{id}")
    public Result<Void> deleteDocument(@Parameter(description = "文档 ID") @PathVariable Long id) {
        requireAdmin();
        ragIndexService.remove(id);
        return Result.success("文档已删除", null);
    }

    /**
     * 重建单篇索引（按当前 chunkSize/chunkOverlap 重新切分）。
     */
    @Operation(summary = "重建单篇索引（管理员）", description = "按当前切分参数重新切分与嵌入，返回片段数；文档须为启用状态且已保存原文")
    @PostMapping("/documents/{id}/reindex")
    public Result<RagIndexResultVo> reindexDocument(@Parameter(description = "文档 ID") @PathVariable Long id) {
        requireAdmin();
        int count = ragIndexService.reindex(id);
        RagIndexResultVo data = new RagIndexResultVo();
        data.setSegmentCount(count);
        return Result.success("索引已重建", data);
    }

    /**
     * 全量重建索引（切换切分参数或 embedding 模型后使用）。
     */
    @Operation(summary = "全量重建索引（管理员）", description = "切换切分参数或 embedding 模型后使用，返回总片段数")
    @PostMapping("/rebuild")
    public Result<RagIndexResultVo> rebuildAll() {
        requireAdmin();
        int count = ragIndexService.rebuildAll();
        RagIndexResultVo data = new RagIndexResultVo();
        data.setSegmentCount(count);
        return Result.success("全量重建完成", data);
    }

    /**
     * 某文档的片段明细。
     */
    @Operation(summary = "文档片段明细（管理员）")
    @GetMapping("/documents/{id}/segments")
    public Result<List<RagSegment>> listSegments(@Parameter(description = "文档 ID") @PathVariable Long id) {
        requireAdmin();
        return Result.success(segmentMapper.listByDocumentId(id));
    }

    // 检索测试

    /**
     * 检索测试：输入 query，返回 Top N 片段与相似度分数。
     * <p>
     * 唯一能直观验证「切分与阈值调得对不对」的入口。
     * <p>
     * 走 {@link com.library.ai.rag.RagRetriever} seam 而非直连内存索引：
     * 与对话链路同一检索入口，切换检索实现后本测试页无需改动（分数等实现细节
     * 由 seam 实现决定，seam 不暴露分数时本接口相应退化）。
     *
     * @param scope 传 public 可模拟读者视角（验证 admin 文档不会被读者检索到）；不传表示不过滤
     */
    @Operation(summary = "检索测试（管理员）",
            description = "输入 query 返回 Top N 片段与相似度分数（实现暴露分数时），验证切分与阈值调参效果。"
                    + "scope 传 public 可模拟读者视角，验证 admin 文档不会被读者检索到。")
    @PostMapping("/search-test")
    public Result<List<RagSearchItemVo>> searchTest(
            @Parameter(description = "检索问句") @RequestParam String query,
            @Parameter(description = "返回片段数（缺省用配置值）") @RequestParam(required = false) Integer maxResults,
            @Parameter(description = "相似度下限（缺省用配置值）") @RequestParam(required = false) Double minScore,
            @Parameter(description = "可见范围过滤：public 可模拟读者视角；不传表示不过滤")
            @RequestParam(required = false) String scope) {
        requireAdmin();
        com.library.ai.rag.RagSearchResult result = ragRetriever.retrieve(
                query,
                maxResults != null ? maxResults : -1,
                minScore != null ? minScore : -1,
                scope == null || scope.isBlank() ? null : scope);
        List<RagSearchItemVo> list = new ArrayList<>();
        for (com.library.ai.rag.RagSource s : result.sources()) {
            RagSearchItemVo item = new RagSearchItemVo();
            item.setSourceNo(s.sourceNo());
            item.setDocTitle(s.docTitle());
            item.setContent(s.snippet());
            // 相似度分数：检索实现暴露时返回（前端展示 0~1 并按分数排序），
            // 实现不暴露分数时为 null，前端显示为占位
            item.setScore(s.score());
            item.setTruncated(result.truncated());
            list.add(item);
        }
        return Result.success(list);
    }

    // 参数配置

    /**
     * 读取 RAG 参数（含当前索引状态）。
     */
    @Operation(summary = "读取 RAG 配置（管理员）", description = "返回检索参数、切分参数与当前索引就绪状态/已索引片段数")
    @GetMapping("/config")
    public Result<RagConfigVo> getConfig() {
        requireAdmin();
        LibraryConfigService.RagConfig cfg = configService.getRagConfig();
        RagConfigVo data = new RagConfigVo();
        data.setConfig(cfg);
        data.setReady(ragIndexService.isReady());
        data.setIndexedSegmentCount(ragIndexService.indexedSegmentCount());
        return Result.success(data);
    }

    /**
     * 更新 RAG 参数（保存后立即生效；改切分参数需手动全量重建索引）。
     * <p>
     * {@code getRagConfig()} 返回的是共享缓存对象，必须先按 req 值完成全部校验、
     * 任何一项不合法直接抛出，才能把值 set 上去——先改后验会把非法值污染进缓存。
     */
    @Operation(summary = "更新 RAG 配置（管理员）",
            description = "保存后立即生效；改切分参数（chunkSize/chunkOverlap）需手动全量重建索引。"
                    + "约束：maxResults 1~20，minScore 0~1，chunkSize 100~2000，overlap < chunkSize。")
    @PostMapping("/config")
    public Result<LibraryConfigService.RagConfig> saveConfig(@RequestBody RagConfigRequest req) {
        requireAdmin();
        LibraryConfigService.RagConfig cfg = configService.getRagConfig();
        // 先验后改：overlap 与 chunkSize 需要合成后比较（req 传了用 req 值，没传用现值）
        int maxResults = req.getMaxResults() != null ? req.getMaxResults() : cfg.getMaxResults();
        if (req.getMaxResults() != null && (maxResults < 1 || maxResults > 20)) {
            throw new BusinessException(400, "maxResults 须在 1~20 之间");
        }
        Double minScore = req.getMinScore() != null ? req.getMinScore() : cfg.getMinScore();
        if (req.getMinScore() != null && (minScore < 0 || minScore > 1)) {
            throw new BusinessException(400, "minScore 须在 0~1 之间");
        }
        int chunkSize = req.getChunkSize() != null ? req.getChunkSize() : cfg.getChunkSize();
        if (req.getChunkSize() != null && (chunkSize < 100 || chunkSize > 2000)) {
            throw new BusinessException(400, "chunkSize 须在 100~2000 之间");
        }
        int chunkOverlap = req.getChunkOverlap() != null ? req.getChunkOverlap() : cfg.getChunkOverlap();
        if (req.getChunkOverlap() != null && (chunkOverlap < 0 || chunkOverlap >= chunkSize)) {
            throw new BusinessException(400, "chunkOverlap 须在 0~(chunkSize-1) 之间（当前合成值 chunkSize=" + chunkSize + "）");
        }
        // 校验全部通过后才逐项写入缓存对象
        if (req.getEnabled() != null) {
            cfg.setEnabled(req.getEnabled());
        }
        if (req.getMaxResults() != null) {
            cfg.setMaxResults(req.getMaxResults());
        }
        if (req.getMinScore() != null) {
            cfg.setMinScore(req.getMinScore());
        }
        if (req.getChunkSize() != null) {
            cfg.setChunkSize(req.getChunkSize());
        }
        if (req.getChunkOverlap() != null) {
            cfg.setChunkOverlap(req.getChunkOverlap());
        }
        configService.saveRagConfig(cfg);
        return Result.success("参数已保存", cfg);
    }

    // 工具

    /** 按 UTF-8 读取上传文本（去掉可能的 BOM 头） */
    private static String readAsText(MultipartFile file) {
        try {
            String text = new String(file.getBytes(), StandardCharsets.UTF_8);
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (IOException e) {
            throw new BusinessException(400, "文件读取失败：" + e.getMessage());
        }
    }
}