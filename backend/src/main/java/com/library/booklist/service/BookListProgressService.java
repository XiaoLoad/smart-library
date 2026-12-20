package com.library.booklist.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.book.entity.Book;
import com.library.book.service.BookService;
import com.library.booklist.dto.BookListCoverVo;
import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.dto.BookListItemVo;
import com.library.booklist.dto.BookListStageVo;
import com.library.booklist.dto.BookListSummaryVo;
import com.library.booklist.entity.BookList;
import com.library.booklist.entity.BookListItem;
import com.library.booklist.entity.BookListStage;
import com.library.booklist.mapper.BookListMapper;
import com.library.borrow.service.BorrowService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 书单详情/摘要聚合：批量取图书与借阅记录，在内存中计算阅读进度并组装 VO。
 * <p>
 * 进度口径统一委托 {@link ReadingProgressCalculator}；本类不写库。
 */
@Slf4j
@Service
public class BookListProgressService {

    private static final int PERCENT_BASE = 100;

    @Autowired
    private BookListMapper bookListMapper;
    @Autowired
    private BookService bookService;
    @Autowired
    private BorrowService borrowService;
    @Autowired
    private ObjectMapper objectMapper;

    private final ReadingProgressCalculator progressCalculator = new ReadingProgressCalculator();

    /** 组装书单详情（导读 + 阅读线 + 进度 + 下一本推荐） */
    public BookListDetailVo buildDetail(BookList list) {
        List<BookListStage> stages = bookListMapper.selectStagesByListId(list.getId());
        List<BookListItem> items = bookListMapper.selectItemsByListId(list.getId());
        Map<Long, Book> books = loadBooks(items);
        Map<Long, ReadingProgressCalculator.BookProgress> progress = calculateProgress(list.getUserId(), items);

        Map<Long, List<BookListItem>> itemsByStage = new HashMap<>();
        for (BookListItem item : items) {
            itemsByStage.computeIfAbsent(item.getStageId(), k -> new ArrayList<>()).add(item);
        }
        List<BookListStageVo> stageVos = new ArrayList<>();
        for (BookListStage stage : stages) {
            BookListStageVo vo = new BookListStageVo();
            vo.setId(stage.getId());
            vo.setName(stage.getName() == null ? "" : stage.getName());
            vo.setGoal(stage.getGoal() == null ? "" : stage.getGoal());
            vo.setSortOrder(stage.getSortOrder());
            for (BookListItem item : itemsByStage.getOrDefault(stage.getId(), List.of())) {
                vo.getItems().add(toItemVo(item, books.get(item.getBookId()), progress.get(item.getBookId())));
            }
            stageVos.add(vo);
        }
        // 兜底：理论上阶段被级联删除时条目也会删除；若存在游离条目仍展示出来，避免静默丢书
        for (Map.Entry<Long, List<BookListItem>> e : itemsByStage.entrySet()) {
            boolean known = stages.stream().anyMatch(s -> s.getId().equals(e.getKey()));
            if (known || e.getValue().isEmpty()) {
                continue;
            }
            BookListStageVo orphan = new BookListStageVo();
            orphan.setName("");
            orphan.setGoal("");
            orphan.setSortOrder(stageVos.size() + 1);
            for (BookListItem item : e.getValue()) {
                orphan.getItems().add(toItemVo(item, books.get(item.getBookId()), progress.get(item.getBookId())));
            }
            stageVos.add(orphan);
        }

        BookListDetailVo vo = new BookListDetailVo();
        vo.setId(list.getId());
        vo.setTitle(list.getTitle());
        vo.setDescription(list.getDescription() == null ? "" : list.getDescription());
        vo.setSource(list.getSource());
        vo.setGuide(list.getGuide() == null ? "" : list.getGuide());
        vo.setGenerationMeta(parseMeta(list.getGenerationMeta()));
        vo.setStrategyLabel(strategyLabel(vo.getGenerationMeta()));
        vo.setStages(stageVos);
        vo.setCreateTime(list.getCreateTime());
        vo.setUpdateTime(list.getUpdateTime());
        fillProgress(vo, stageVos);
        return vo;
    }

    /** 批量组装我的书单摘要（一次取齐全部书单的条目、图书、借阅记录，避免 N+1） */
    public List<BookListSummaryVo> buildSummaries(List<BookList> lists, Long containsBookId) {
        if (lists == null || lists.isEmpty()) {
            return List.of();
        }
        List<Long> listIds = lists.stream().map(BookList::getId).toList();
        List<BookListStage> stages = bookListMapper.selectStagesByListIds(listIds);
        List<BookListItem> items = bookListMapper.selectItemsByListIds(listIds);

        Map<Long, Integer> stageOrder = new HashMap<>();
        for (BookListStage s : stages) {
            stageOrder.put(s.getId(), s.getSortOrder() == null ? 0 : s.getSortOrder());
        }
        Map<Long, List<BookListItem>> itemsByList = new HashMap<>();
        for (BookListItem item : items) {
            itemsByList.computeIfAbsent(item.getBooklistId(), k -> new ArrayList<>()).add(item);
        }
        for (List<BookListItem> listItems : itemsByList.values()) {
            listItems.sort(Comparator
                    .comparing((BookListItem i) -> stageOrder.getOrDefault(i.getStageId(), 0))
                    .thenComparing(i -> i.getSortOrder() == null ? 0 : i.getSortOrder())
                    .thenComparing(i -> i.getId() == null ? 0L : i.getId()));
        }

        Map<Long, Book> books = loadBooks(items);
        Map<Long, ReadingProgressCalculator.BookProgress> progress =
                calculateProgress(lists.get(0).getUserId(), items);

        List<BookListSummaryVo> result = new ArrayList<>(lists.size());
        for (BookList list : lists) {
            List<BookListItem> listItems = itemsByList.getOrDefault(list.getId(), List.of());
            BookListSummaryVo vo = new BookListSummaryVo();
            vo.setId(list.getId());
            vo.setTitle(list.getTitle());
            vo.setDescription(list.getDescription() == null ? "" : list.getDescription());
            vo.setSource(list.getSource());
            vo.setCreateTime(list.getCreateTime());
            vo.setUpdateTime(list.getUpdateTime());
            Map<String, Object> meta = parseMeta(list.getGenerationMeta());
            vo.setStrategyLabel(strategyLabel(meta));
            int completed = 0;
            int reading = 0;
            int pending = 0;
            int notStarted = 0;
            boolean contains = false;
            for (BookListItem item : listItems) {
                ReadingProgressCalculator.BookProgress p = progress.get(item.getBookId());
                if (p != null) {
                    if (p.completed()) {
                        completed++;
                    }
                    if (p.state() == BookListReadingState.READING) {
                        reading++;
                    } else if (p.state() == BookListReadingState.PENDING_PICKUP) {
                        pending++;
                    } else if (!p.completed() && p.state() == BookListReadingState.NOT_STARTED) {
                        notStarted++;
                    }
                }
                if (containsBookId != null && containsBookId.equals(item.getBookId())) {
                    contains = true;
                }
                // 卡片封面墙需要展示全部书目：即使没有封面图也返回书名，前端生成占位封面
                Book book = books.get(item.getBookId());
                BookListCoverVo cover = new BookListCoverVo();
                cover.setBookId(item.getBookId());
                cover.setTitle(book == null ? "未知图书" : book.getTitle());
                cover.setCoverUrl(book == null ? null : book.getCoverUrl());
                vo.getCoverBooks().add(cover);
            }
            int total = listItems.size();
            vo.setBookCount(total);
            vo.setCompletedCount(completed);
            vo.setReadingCount(reading);
            vo.setPendingPickupCount(pending);
            vo.setNotStartedCount(notStarted);
            vo.setProgressPercent(percent(completed, total));
            if (containsBookId != null) {
                vo.setContainsBook(contains);
            }
            result.add(vo);
        }
        return result;
    }

    /** 解析 generation_meta JSON，失败返回空 Map（不影响书单展示） */
    public Map<String, Object> parseMeta(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return map == null ? new LinkedHashMap<>() : map;
        } catch (Exception e) {
            log.debug("[BookList] 生成元信息解析失败，按空处理：{}", e.getMessage());
            return new LinkedHashMap<>();
        }
    }

    /** 策略文案：优先取元信息里的 strategyLabel，缺失时按 strategy 兜底翻译 */
    public String strategyLabel(Map<String, Object> meta) {
        if (meta == null) {
            return "";
        }
        Object label = meta.get("strategyLabel");
        if (label instanceof String s && !s.isBlank()) {
            return s;
        }
        Object strategy = meta.get("strategy");
        if (!(strategy instanceof String s)) {
            return "";
        }
        return switch (s) {
            case "CF" -> "借阅协同过滤";
            case "CF_VECTOR" -> "协同过滤 + 语义召回";
            case "THEME" -> "主题语义召回";
            case "PROFILE" -> "专业画像推荐";
            case "HOT" -> "馆藏热门推荐";
            case "FALLBACK" -> "基础书单";
            default -> "";
        };
    }

    private Map<Long, Book> loadBooks(List<BookListItem> items) {
        List<Long> bookIds = items.stream().map(BookListItem::getBookId).distinct().toList();
        Map<Long, Book> map = new HashMap<>();
        for (Book b : bookService.getByIds(bookIds)) {
            map.put(b.getId(), b);
        }
        return map;
    }

    private Map<Long, ReadingProgressCalculator.BookProgress> calculateProgress(Long userId, List<BookListItem> items) {
        List<Long> bookIds = items.stream().map(BookListItem::getBookId).distinct().toList();
        return progressCalculator.calculate(bookIds, borrowService.listByUser(userId), LocalDateTime.now());
    }

    private BookListItemVo toItemVo(BookListItem item, Book book,
                                    ReadingProgressCalculator.BookProgress progress) {
        BookListItemVo vo = new BookListItemVo();
        vo.setItemId(item.getId());
        vo.setBookId(item.getBookId());
        vo.setReason(item.getReason() == null ? "" : item.getReason());
        vo.setSortOrder(item.getSortOrder());
        if (book != null) {
            vo.setTitle(book.getTitle());
            vo.setAuthor(book.getAuthor());
            vo.setCoverUrl(book.getCoverUrl());
            vo.setIsbn(book.getIsbn());
            vo.setLocation(book.getLocation());
            vo.setBookStatus(book.getStatus());
            vo.setAvailableCount(book.getAvailableCount());
            vo.setTotalCount(book.getTotalCount());
        } else {
            // 正常不会发生（book_id 外键保证存在），兜底避免前端空指针
            vo.setTitle("未知图书");
            vo.setAuthor("");
            vo.setBookStatus(0);
            vo.setAvailableCount(0);
            vo.setTotalCount(0);
        }
        if (progress != null) {
            vo.setReadingState(progress.state());
            vo.setCompleted(progress.completed());
            vo.setOverdue(progress.overdue());
            vo.setBorrowNo(progress.borrowNo());
            vo.setDueTime(progress.dueTime());
            vo.setPickupDeadline(progress.pickupDeadline());
        } else {
            vo.setReadingState(BookListReadingState.NOT_STARTED);
            vo.setCompleted(false);
            vo.setOverdue(false);
        }
        return vo;
    }

    /** 汇总计数与下一本推荐，写入详情 VO */
    private void fillProgress(BookListDetailVo vo, List<BookListStageVo> stages) {
        int total = 0;
        int completed = 0;
        int reading = 0;
        int pending = 0;
        int notStarted = 0;
        for (BookListStageVo stage : stages) {
            for (BookListItemVo item : stage.getItems()) {
                total++;
                boolean done = Boolean.TRUE.equals(item.getCompleted());
                if (done) {
                    completed++;
                }
                if (item.getReadingState() == BookListReadingState.READING) {
                    reading++;
                } else if (item.getReadingState() == BookListReadingState.PENDING_PICKUP) {
                    pending++;
                } else if (!done && item.getReadingState() == BookListReadingState.NOT_STARTED) {
                    notStarted++;
                }
                if (!done && vo.getNextItemId() == null) {
                    vo.setNextItemId(item.getItemId());
                    vo.setNextBookId(item.getBookId());
                    vo.setNextBookTitle(item.getTitle());
                }
            }
        }
        vo.setTotalCount(total);
        vo.setCompletedCount(completed);
        vo.setReadingCount(reading);
        vo.setPendingPickupCount(pending);
        vo.setNotStartedCount(notStarted);
        vo.setProgressPercent(percent(completed, total));
    }

    private int percent(int completed, int total) {
        if (total <= 0) {
            return 0;
        }
        return (int) Math.round(completed * (double) PERCENT_BASE / total);
    }
}
