package com.library.booklist.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.book.entity.Book;
import com.library.book.service.BookService;
import com.library.booklist.dto.BookListAddItemsRequest;
import com.library.booklist.dto.BookListAddResultVo;
import com.library.booklist.dto.BookListCreateRequest;
import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListItemRequest;
import com.library.booklist.dto.BookListOrderRequest;
import com.library.booklist.dto.BookListStageOrderRequest;
import com.library.booklist.dto.BookListStageRequest;
import com.library.booklist.dto.BookListSummaryVo;
import com.library.booklist.dto.BookListUpdateRequest;
import com.library.booklist.entity.BookList;
import com.library.booklist.entity.BookListItem;
import com.library.booklist.entity.BookListStage;
import com.library.booklist.mapper.BookListMapper;
import com.library.borrow.service.BorrowService;
import com.library.common.BookListLimits;
import com.library.common.BookListSource;
import com.library.common.EnabledStatus;
import com.library.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 书单核心服务：CRUD、添加/移除书目、阅读线与顺序维护。
 * <p>
 * 权限：所有方法显式接收 userId，非本人书单统一按 404 处理，避免泄露他人书单是否存在。
 * 进度计算委托 {@link BookListProgressService}，本类只负责写操作与校验。
 */
@Service
public class BookListService {

    private static final String NOT_FOUND_MSG = "书单不存在或无权访问";
    private static final String CONFLICT_MSG = "书单内容已变化，请刷新后重试";

    @Autowired
    private BookListMapper bookListMapper;
    @Autowired
    private BookListProgressService progressService;
    @Autowired
    private BookService bookService;
    @Autowired
    private BorrowService borrowService;
    @Autowired
    private ObjectMapper objectMapper;

    private final ReadingProgressCalculator progressCalculator = new ReadingProgressCalculator();

    /** 我的书单摘要列表（可携带某本书的 containsBook 标记） */
    public List<BookListSummaryVo> listMine(Long userId, Long containsBookId) {
        return progressService.buildSummaries(bookListMapper.selectByUserId(userId), containsBookId);
    }

    /** 书单详情 */
    public BookListDetailVo detail(Long userId, Long listId) {
        return progressService.buildDetail(requireOwned(listId, userId));
    }

    /** 创建书单（手动创建或保存 AI 预览） */
    @Transactional
    public BookListDetailVo create(Long userId, BookListCreateRequest req) {
        if (bookListMapper.countByUserId(userId) >= BookListLimits.MAX_LISTS_PER_USER) {
            throw new BusinessException(400, "书单数量已达上限（" + BookListLimits.MAX_LISTS_PER_USER + " 个）");
        }
        int source = req.getSource() == null ? BookListSource.MANUAL : req.getSource();
        if (source != BookListSource.MANUAL && source != BookListSource.AI) {
            throw new BusinessException(400, "书单来源不合法");
        }
        List<StagePlan> plans = normalizeStages(req.getStages());
        validateBooksForWrite(collectBookIds(plans));

        BookList list = new BookList();
        list.setUserId(userId);
        list.setTitle(req.getTitle().trim());
        list.setDescription(trimToEmpty(req.getDescription()));
        list.setSource(source);
        list.setGuide(trimToNull(req.getGuide()));
        list.setGenerationMeta(source == BookListSource.AI ? serializeMeta(req.getGenerationMeta()) : null);
        bookListMapper.insert(list);

        int stageOrder = 1;
        for (StagePlan plan : plans) {
            BookListStage stage = new BookListStage();
            stage.setBooklistId(list.getId());
            stage.setName(plan.name());
            stage.setGoal(plan.goal());
            stage.setSortOrder(stageOrder++);
            bookListMapper.insertStage(stage);
            int itemOrder = 1;
            for (ItemPlan itemPlan : plan.items()) {
                BookListItem item = new BookListItem();
                item.setBooklistId(list.getId());
                item.setStageId(stage.getId());
                item.setBookId(itemPlan.bookId());
                item.setSortOrder(itemOrder++);
                item.setReason(itemPlan.reason());
                bookListMapper.insertItemIgnore(item);
            }
        }
        return progressService.buildDetail(bookListMapper.selectById(list.getId()));
    }

    /** 修改标题/简介/导读 */
    @Transactional
    public BookListDetailVo update(Long userId, Long listId, BookListUpdateRequest req) {
        requireOwned(listId, userId);
        BookList list = new BookList();
        list.setId(listId);
        list.setTitle(req.getTitle().trim());
        list.setDescription(trimToEmpty(req.getDescription()));
        list.setGuide(trimToNull(req.getGuide()));
        if (bookListMapper.updateInfo(list) == 0) {
            throw new BusinessException(404, NOT_FOUND_MSG);
        }
        return progressService.buildDetail(bookListMapper.selectById(listId));
    }

    /** 删除书单（阶段与条目由外键级联删除） */
    @Transactional
    public void delete(Long userId, Long listId) {
        requireOwned(listId, userId);
        if (bookListMapper.deleteByIdAndUser(listId, userId) == 0) {
            throw new BusinessException(404, NOT_FOUND_MSG);
        }
    }

    /** 批量添加图书：已存在的书幂等跳过，并提示本次新增中历史已读完的书 */
    @Transactional
    public BookListAddResultVo addItems(Long userId, Long listId, BookListAddItemsRequest req) {
        requireOwned(listId, userId);
        if (req == null || req.getBookIds() == null || req.getBookIds().isEmpty()) {
            throw new BusinessException(400, "请提供要添加的图书");
        }
        // Service 也是 AI 工具的直连入口，不经过 Controller @Valid，批量上限必须在这里兜底
        if (req.getBookIds().size() > BookListLimits.MAX_ADD_BATCH) {
            throw new BusinessException(400, "一次最多添加 " + BookListLimits.MAX_ADD_BATCH + " 本图书");
        }
        List<BookListItem> existing = bookListMapper.selectItemsByListId(listId);
        Set<Long> existingBookIds = new HashSet<>();
        for (BookListItem item : existing) {
            existingBookIds.add(item.getBookId());
        }
        List<Long> requested = new ArrayList<>(new LinkedHashSet<>(req.getBookIds()));
        if (requested.contains(null)) {
            throw new BusinessException(400, "图书ID不能为空");
        }
        List<Long> newBookIds = requested.stream().filter(id -> !existingBookIds.contains(id)).toList();
        if (existing.size() + newBookIds.size() > BookListLimits.MAX_ITEMS_PER_LIST) {
            throw new BusinessException(400, "单个书单最多收录 " + BookListLimits.MAX_ITEMS_PER_LIST + " 本图书");
        }
        validateBooksForWrite(newBookIds);
        BookListStage targetStage = resolveTargetStage(listId, req.getStageId());

        int nextOrder = nextSortOrder(existing, targetStage.getId());
        List<Long> addedIds = new ArrayList<>();
        List<Long> skipped = new ArrayList<>();
        for (Long bookId : requested) {
            if (existingBookIds.contains(bookId)) {
                skipped.add(bookId);
                continue;
            }
            BookListItem item = new BookListItem();
            item.setBooklistId(listId);
            item.setStageId(targetStage.getId());
            item.setBookId(bookId);
            item.setSortOrder(nextOrder);
            item.setReason(trimToEmpty(req.getReason()));
            if (bookListMapper.insertItemIgnore(item) > 0) {
                nextOrder++;
                addedIds.add(bookId);
            } else {
                // 并发添加时唯一键兜底，影响行数为 0 视为已存在
                skipped.add(bookId);
            }
        }
        if (!addedIds.isEmpty()) {
            bookListMapper.touchUpdateTime(listId);
        }
        return buildAddResult(userId, addedIds, skipped);
    }

    /** 从书单移除一本书 */
    @Transactional
    public void removeItem(Long userId, Long listId, Long itemId) {
        requireOwned(listId, userId);
        BookListItem item = bookListMapper.selectItemById(itemId);
        if (item == null || !listId.equals(item.getBooklistId())) {
            throw new BusinessException(404, "书单条目不存在");
        }
        bookListMapper.deleteItem(itemId, listId);
        bookListMapper.touchUpdateTime(listId);
    }

    /** 调整阶段名称/目标与全部书目顺序（请求必须覆盖书单当前全部阶段与条目） */
    @Transactional
    public void reorder(Long userId, Long listId, BookListOrderRequest req) {
        requireOwned(listId, userId);
        List<BookListStage> stages = bookListMapper.selectStagesByListId(listId);
        List<BookListItem> items = bookListMapper.selectItemsByListId(listId);
        Map<Long, BookListStage> stageMap = new HashMap<>();
        for (BookListStage s : stages) {
            stageMap.put(s.getId(), s);
        }
        Map<Long, BookListItem> itemMap = new HashMap<>();
        for (BookListItem item : items) {
            itemMap.put(item.getId(), item);
        }
        validateReorderCoverage(req.getStages(), stageMap.keySet(), itemMap.keySet());

        Set<Long> seenItems = new HashSet<>();
        int stageOrder = 1;
        for (BookListStageOrderRequest reqStage : req.getStages()) {
            BookListStage stage = stageMap.get(reqStage.getStageId());
            if (reqStage.getName() != null) {
                stage.setName(reqStage.getName().trim());
            }
            if (reqStage.getGoal() != null) {
                stage.setGoal(reqStage.getGoal().trim());
            }
            stage.setSortOrder(stageOrder++);
            bookListMapper.updateStage(stage);

            int itemOrder = 1;
            for (Long itemId : reqStage.getItemIds()) {
                if (!seenItems.add(itemId) || !itemMap.containsKey(itemId)) {
                    throw new BusinessException(409, CONFLICT_MSG);
                }
                int rows = bookListMapper.updateItemStageAndOrder(itemId, listId, stage.getId(), itemOrder++);
                if (rows == 0) {
                    throw new BusinessException(409, CONFLICT_MSG);
                }
            }
        }
        bookListMapper.touchUpdateTime(listId);
    }

    /** 校验书单归属；不存在或非本人一律 404，避免被枚举 */
    private BookList requireOwned(Long listId, Long userId) {
        BookList list = listId == null ? null : bookListMapper.selectById(listId);
        if (list == null || userId == null || !userId.equals(list.getUserId())) {
            throw new BusinessException(404, NOT_FOUND_MSG);
        }
        return list;
    }

    private List<StagePlan> normalizeStages(List<BookListStageRequest> reqStages) {
        List<StagePlan> plans = new ArrayList<>();
        if (reqStages == null || reqStages.isEmpty()) {
            plans.add(new StagePlan("", "", List.of()));
            return plans;
        }
        if (reqStages.size() > BookListLimits.MAX_STAGES_PER_LIST) {
            throw new BusinessException(400, "阶段数不能超过 " + BookListLimits.MAX_STAGES_PER_LIST + " 个");
        }
        Set<Long> seenBooks = new HashSet<>();
        int totalItems = 0;
        for (BookListStageRequest reqStage : reqStages) {
            if (reqStage == null) {
                throw new BusinessException(400, "阶段信息不能为空");
            }
            List<ItemPlan> itemPlans = new ArrayList<>();
            List<BookListItemRequest> reqItems = reqStage.getItems() == null ? List.of() : reqStage.getItems();
            for (BookListItemRequest reqItem : reqItems) {
                if (reqItem == null || reqItem.getBookId() == null) {
                    throw new BusinessException(400, "图书ID不能为空");
                }
                if (!seenBooks.add(reqItem.getBookId())) {
                    throw new BusinessException(400, "同一本书不能重复加入书单");
                }
                totalItems++;
                itemPlans.add(new ItemPlan(reqItem.getBookId(), trimToEmpty(reqItem.getReason())));
            }
            plans.add(new StagePlan(trimToEmpty(reqStage.getName()), trimToEmpty(reqStage.getGoal()), itemPlans));
        }
        if (totalItems > BookListLimits.MAX_ITEMS_PER_LIST) {
            throw new BusinessException(400, "单个书单最多收录 " + BookListLimits.MAX_ITEMS_PER_LIST + " 本图书");
        }
        return plans;
    }

    private List<Long> collectBookIds(List<StagePlan> plans) {
        List<Long> ids = new ArrayList<>();
        for (StagePlan plan : plans) {
            for (ItemPlan item : plan.items()) {
                ids.add(item.bookId());
            }
        }
        return ids;
    }

    /** 写操作前校验图书：必须存在且在架，否则拒绝并指明书名 */
    private void validateBooksForWrite(List<Long> bookIds) {
        if (bookIds.isEmpty()) {
            return;
        }
        Map<Long, Book> books = new HashMap<>();
        for (Book b : bookService.getByIds(bookIds)) {
            books.put(b.getId(), b);
        }
        List<String> missing = new ArrayList<>();
        List<String> offShelf = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(bookIds)) {
            Book b = books.get(id);
            if (b == null) {
                missing.add(String.valueOf(id));
            } else if (b.getStatus() == null || b.getStatus() != EnabledStatus.ENABLED) {
                offShelf.add("《" + b.getTitle() + "》");
            }
        }
        if (!missing.isEmpty()) {
            throw new BusinessException(400, "部分图书不存在，请刷新后重试");
        }
        if (!offShelf.isEmpty()) {
            throw new BusinessException(400, String.join("、", offShelf) + "已下架，无法加入书单");
        }
    }

    private BookListStage resolveTargetStage(Long listId, Long stageId) {
        List<BookListStage> stages = bookListMapper.selectStagesByListId(listId);
        if (stages.isEmpty()) {
            BookListStage stage = new BookListStage();
            stage.setBooklistId(listId);
            stage.setName("");
            stage.setGoal("");
            stage.setSortOrder(1);
            bookListMapper.insertStage(stage);
            return stage;
        }
        if (stageId == null) {
            return stages.get(0);
        }
        for (BookListStage stage : stages) {
            if (stageId.equals(stage.getId())) {
                return stage;
            }
        }
        throw new BusinessException(400, "目标阶段不存在或不属于该书单");
    }

    private int nextSortOrder(List<BookListItem> existing, Long stageId) {
        int max = 0;
        for (BookListItem item : existing) {
            if (stageId.equals(item.getStageId()) && item.getSortOrder() != null && item.getSortOrder() > max) {
                max = item.getSortOrder();
            }
        }
        return max + 1;
    }

    private BookListAddResultVo buildAddResult(Long userId, List<Long> addedIds, List<Long> skipped) {
        BookListAddResultVo vo = new BookListAddResultVo();
        vo.setAddedCount(addedIds.size());
        vo.setSkippedBookIds(skipped);
        List<Long> alreadyRead = new ArrayList<>();
        if (!addedIds.isEmpty()) {
            Map<Long, ReadingProgressCalculator.BookProgress> progress = progressCalculator.calculate(
                    addedIds, borrowService.listByUser(userId), LocalDateTime.now());
            for (Long id : addedIds) {
                ReadingProgressCalculator.BookProgress p = progress.get(id);
                if (p != null && p.completed()) {
                    alreadyRead.add(id);
                }
            }
        }
        vo.setAlreadyReadBookIds(alreadyRead);
        return vo;
    }

    private void validateReorderCoverage(List<BookListStageOrderRequest> reqStages,
                                         Set<Long> existingStageIds, Set<Long> existingItemIds) {
        if (reqStages == null || reqStages.size() != existingStageIds.size()) {
            throw new BusinessException(409, CONFLICT_MSG);
        }
        Set<Long> reqStageIds = new HashSet<>();
        Set<Long> reqItemIds = new HashSet<>();
        for (BookListStageOrderRequest stage : reqStages) {
            if (stage == null || stage.getStageId() == null || !reqStageIds.add(stage.getStageId())
                    || !existingStageIds.contains(stage.getStageId())) {
                throw new BusinessException(409, CONFLICT_MSG);
            }
            List<Long> itemIds = stage.getItemIds() == null ? List.of() : stage.getItemIds();
            for (Long itemId : itemIds) {
                if (itemId == null || !reqItemIds.add(itemId)) {
                    throw new BusinessException(409, CONFLICT_MSG);
                }
            }
        }
        if (!reqItemIds.equals(existingItemIds)) {
            throw new BusinessException(409, CONFLICT_MSG);
        }
    }

    private String serializeMeta(Map<String, Object> meta) {
        if (meta == null || meta.isEmpty()) {
            return null;
        }
        try {
            String json = objectMapper.writeValueAsString(meta);
            if (json.length() > BookListLimits.META_MAX_LEN) {
                throw new BusinessException(400, "生成信息过长，无法保存");
            }
            return json;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(400, "生成信息格式不合法");
        }
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private record StagePlan(String name, String goal, List<ItemPlan> items) {
    }

    private record ItemPlan(Long bookId, String reason) {
    }
}
