package com.library.book.service;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.library.common.EnabledStatus;
import com.library.common.PageClamp;
import com.library.common.PageResult;
import com.library.common.exception.BusinessException;
import com.library.book.entity.Book;
import com.library.book.mapper.BookMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import com.library.recommend.service.BookEmbeddingService;
import com.library.book.service.CategoryService;
import com.library.borrow.mapper.BorrowMapper;

/**
 * 图书服务
 */
@Service
public class BookService {

    @Autowired
    private BookMapper bookMapper;

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private BookEmbeddingService bookEmbeddingService;

    @Autowired
    private com.library.borrow.mapper.BorrowMapper borrowMapper;

    /**
     * 图书详情
     */
    public Book getById(Long id) {
        return bookMapper.selectById(id);
    }

    /**
     * 图书列表（支持分类递归过滤）
     *
     * @param status 管理端上架状态过滤：1=仅在架 0=仅下架 null=全部。
     *               读者视角恒传 1（只能看到在架图书）。
     */
    public PageResult<Book> list(int page, int size, String keyword, Long categoryId, Integer status) {
        List<Long> categoryIds = null;
        if (categoryId != null && categoryId > 0) {
            categoryIds = categoryService.collectDescendantIds(categoryId);
        }
        PageHelper.startPage(PageClamp.page(page), PageClamp.size(size));
        List<Book> list = bookMapper.selectForAdmin(keyword, categoryIds, status);
        PageInfo<Book> info = new PageInfo<>(list);
        return new PageResult<>(info.getList(), info.getTotal());
    }

    /**
     * 读者视角图书列表：恒只返回在架图书。
     */
    public PageResult<Book> list(int page, int size, String keyword, Long categoryId) {
        return list(page, size, keyword, categoryId, EnabledStatus.ENABLED);
    }

    /**
     * 新增图书：ISBN 查重、分类可用性校验，初始状态在架、可借数=馆藏数。
     *
     * @throws BusinessException(400) ISBN 已存在 / 分类被禁用或不存在
     */
    public Book add(Book book) {
        if (bookMapper.selectByIsbn(book.getIsbn()) != null) {
            throw new BusinessException("ISBN 已存在");
        }
        // 分类自身及祖先链必须全部启用
        categoryService.assertSelectable(book.getCategoryId());
        if (book.getTotalCount() == null || book.getTotalCount() < 1) {
            book.setTotalCount(1);
        }
        book.setAvailableCount(book.getTotalCount());
        book.setStatus(EnabledStatus.ENABLED);
        if (book.getCoverUrl() == null) book.setCoverUrl("");
        if (book.getDescription() == null) book.setDescription("");
        if (book.getPublisher() == null) book.setPublisher("");
        if (book.getLocation() == null) book.setLocation("");
        bookMapper.insert(book);
        // 增量维护图书向量索引（智能检索语义召回用），失败不影响新增主流程
        try {
            bookEmbeddingService.indexBook(book.getId());
        } catch (Exception ignored) {
        }
        return book;
    }

    /**
     * 更新图书（ISBN 查重 + 按馆藏数量差值同步可借数量）。
     *
     * @throws BusinessException(400) 图书不存在 / ISBN 已存在 / 分类被禁用或不存在
     */
    public Book update(Book book) {
        Book exist = bookMapper.selectById(book.getId());
        if (exist == null) {
            throw new BusinessException("图书不存在");
        }
        Book sameIsbn = bookMapper.selectByIsbn(book.getIsbn());
        if (sameIsbn != null && !sameIsbn.getId().equals(book.getId())) {
            throw new BusinessException("ISBN 已存在");
        }
        // 分类自身及祖先链必须全部启用
        categoryService.assertSelectable(book.getCategoryId());
        if (book.getTotalCount() == null || book.getTotalCount() < 1) {
            book.setTotalCount(1);
        }
        // 可借数量随馆藏数量差值增减，并夹取到 [0, totalCount]
        int delta = book.getTotalCount() - exist.getTotalCount();
        int available = exist.getAvailableCount() + delta;
        available = Math.max(0, Math.min(available, book.getTotalCount()));
        book.setAvailableCount(available);
        if (book.getCoverUrl() == null) book.setCoverUrl("");
        if (book.getDescription() == null) book.setDescription("");
        if (book.getPublisher() == null) book.setPublisher("");
        if (book.getLocation() == null) book.setLocation("");
        bookMapper.update(book);
        // 图书元数据变更后同步向量索引，失败不影响更新主流程
        try {
            bookEmbeddingService.indexBook(book.getId());
        } catch (Exception ignored) {
        }
        return bookMapper.selectById(book.getId());
    }

    /**
     * 图书上下架（1上架 / 0下架）。
     * <p>
     * 下架不删数据：图书记录与历史借阅关联全部保留，可随时重新上架。
     * 之所以不做物理删除——borrows 对 books 有物理外键（V2 迁移），
     * 只要有借阅历史引用就无法删除；下架同样能让图书从读者列表与 AI 检索中消失，
     * 且保留了「重新上架」的可能。
     * <p>
     * 下架前校验：仍有图书在读者手上（待取书/借阅中/已逾期/待确认归还）时拒绝，
     * 需先把所有书收回再下架，避免出现「书已下架但还在流通」的账实不符。
     */
    /**
     * 图书上下架（{@link EnabledStatus#ENABLED} 上架 / {@link EnabledStatus#DISABLED} 下架）。
     * <p>
     * 下架不删数据：图书记录与历史借阅关联全部保留，可随时重新上架。
     * 之所以不做物理删除——borrows 对 books 有物理外键（V2 迁移），
     * 只要有借阅历史引用就无法删除；下架同样能让图书从读者列表与 AI 检索中消失，
     * 且保留了「重新上架」的可能。
     * <p>
     * 下架前校验：仍有图书在读者手上（待取书/借阅中/已逾期/待确认归还）时拒绝，
     * 需先把所有书收回再下架，避免出现「书已下架但还在流通」的账实不符。
     *
     * @throws BusinessException(400) 图书不存在 / 状态参数不合法 / 仍有在借图书
     */
    public Book changeStatus(Long id, Integer status) {
        Book exist = bookMapper.selectById(id);
        if (exist == null) {
            throw new BusinessException("图书不存在");
        }
        if (status == null || (status != EnabledStatus.ENABLED && status != EnabledStatus.DISABLED)) {
            throw new BusinessException("状态参数不合法");
        }
        if (exist.getStatus() != null && exist.getStatus().equals(status)) {
            return exist;
        }
        // 下架前拦截在借图书
        if (status == EnabledStatus.DISABLED) {
            int active = borrowMapper.countActiveByBook(id);
            if (active > 0) {
                throw new BusinessException("《" + exist.getTitle() + "》仍有 " + active
                        + " 本未归还，请全部收回后再下架");
            }
        }
        bookMapper.updateStatus(id, status);
        // 下架时 indexBook 会自动把该书移出向量索引；上架时重新建索引
        try {
            bookEmbeddingService.indexBook(id);
        } catch (Exception ignored) {
        }
        return bookMapper.selectById(id);
    }

    /**
     * 回增图书可借阅数：借阅取消、归还后恢复库存时由借阅模块调用
     *
     * @return 影响行数；0 表示可借数已经到了馆藏上限（库存数据异常），调用方记录告警
     */
    public int restoreAvailable(Long bookId, int count) {
        return bookMapper.increaseAvailable(bookId, count);
    }

    /**
     * 按 ID 批量取图书（含已下架）。
     * 书单等模块需要保留历史条目并展示下架状态，因此不走「仅在架」过滤。
     */
    public List<Book> getByIds(java.util.Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return bookMapper.selectByIds(List.copyOf(ids));
    }

    /**
     * 在架图书关键词检索（书名/作者/ISBN），按入库倒序取前 limit 条。
     * 供 AI 书单主题召回等需要「只从馆藏取候选」的场景使用。
     */
    public List<Book> searchOnShelf(String keyword, int limit) {
        if (keyword == null || keyword.isBlank() || limit <= 0) {
            return List.of();
        }
        return bookMapper.selectList(keyword.trim(), null).stream().limit(limit).toList();
    }

    /**
     * 在架图书列表（可按分类过滤），按入库倒序；供 AI 关键词/语义检索统一加载候选并打分。
     */
    public List<Book> listOnShelf(List<Long> categoryIds) {
        return bookMapper.selectList(null, categoryIds);
    }
}
