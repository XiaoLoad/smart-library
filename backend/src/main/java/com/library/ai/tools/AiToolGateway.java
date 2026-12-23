package com.library.ai.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.book.mapper.AnnouncementMapper;
import com.library.book.mapper.BookMapper;
import com.library.book.mapper.CategoryMapper;
import com.library.book.service.CategoryService;
import com.library.borrow.mapper.BorrowLimitMapper;
import com.library.borrow.mapper.BorrowMapper;
import com.library.borrow.mapper.FineMapper;
import com.library.borrow.service.BorrowService;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.notify.mapper.NotificationMapper;
import com.library.notify.service.NotificationService;
import com.library.ops.service.StatsService;
import com.library.recommend.service.RecommendService;
import com.library.ai.booklist.BookListAiService;
import com.library.booklist.service.BookListDraftService;
import com.library.booklist.service.BookListManageService;
import com.library.booklist.service.BookListService;
import com.library.ai.booksearch.BookSearchService;
import com.library.ai.analytics.AdminAnalyticsService;
import com.library.security.CurrentUser;
import com.library.user.mapper.UserMapper;
import com.library.user.mapper.WechatAccountMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * AI 工具门面。
 * <p>
 * 职责域：AiToolContext 构建、ReaderTools/AdminTools 实例化、
 * 已确认写操作的统一执行入口。业务域的全部 Mapper/Service 依赖到此处为止——
 * 编排层（Orchestrator/ConfirmationExecutor）不直接接触任何业务表。
 */
@Component
public class AiToolGateway {

    @Autowired private BorrowMapper borrowMapper;
    @Autowired private BookMapper bookMapper;
    @Autowired private FineMapper fineMapper;
    @Autowired private AnnouncementMapper announcementMapper;
    @Autowired private BorrowLimitMapper borrowLimitMapper;
    @Autowired private UserMapper userMapper;
    @Autowired private WechatAccountMapper wechatAccountMapper;
    @Autowired private CategoryMapper categoryMapper;
    @Autowired private NotificationMapper notificationMapper;
    @Autowired private CategoryService categoryService;
    @Autowired private BorrowService borrowService;
    @Autowired private StatsService statsService;
    @Autowired private NotificationService notificationService;
    @Autowired private RecommendService recommendService;
    @Autowired private BookListAiService bookListAiService;
    @Autowired private BookSearchService bookSearchService;
    @Autowired private AdminAnalyticsService adminAnalyticsService;
    @Autowired private BookListDraftService bookListDraftService;
    @Autowired private BookListService bookListService;
    @Autowired private BookListManageService bookListManageService;
    @Autowired private ObjectMapper objectMapper;

    /** 构造工具依赖上下文 */
    public AiToolContext buildToolContext() {
        return new AiToolContext(
                borrowMapper, bookMapper, fineMapper, announcementMapper,
                borrowLimitMapper, userMapper, categoryMapper, notificationMapper,
                categoryService, borrowService, statsService, notificationService,
                recommendService, bookListAiService, bookSearchService, adminAnalyticsService,
                objectMapper, bookListDraftService, bookListService, bookListManageService);
    }

    /** 当前登录用户的类型（见 {@link UserType}，管理员为 {@link UserType#ADMIN}） */
    public Integer currentUserType() {
        CurrentUser cu = CurrentUser.get();
        return cu == null ? null : cu.getUserType();
    }

    /** 构建读者工具实例（烘焙 userId/userType，规避异步线程丢失 CurrentUser） */
    public ReaderTools readerTools(Long userId) {
        return new ReaderTools(userId, currentUserType(), buildToolContext());
    }

    /** 构建管理员工具实例 */
    public AdminTools adminTools(Long userId) {
        return new AdminTools(userId, currentUserType(), buildToolContext());
    }

    /**
     * 执行已确认的写操作（授权卡确认后的统一入口）。
     * <p>
     * 按工具名分发到对应工具实例的 *Confirmed 方法；管理员工具执行前
     * 再次校验执行者角色，防止管理员发起授权后令牌被同账户其他入口/降权场景复用。
     *
     * @param userId   执行者用户 ID
     * @param toolName 授权的工具名
     * @param args     服务端保存的原始参数（客户端不可篡改）
     * @return 工具执行结果 Map（含 success/message 等字段）
     */
    public Object executeConfirmed(Long userId, String toolName, java.util.Map<String, Object> args) {
        Integer userType = currentUserType();
        boolean admin = UserType.isAdminLevel(userType);
        return switch (toolName) {
            case "applyBorrow" -> readerTools(userId).applyBorrowConfirmed(
                    str(args.get("bookTitle")), blankToNull(str(args.get("isbn"))));
            case "renewMyBorrow" -> readerTools(userId).renewMyBorrowConfirmed(str(args.get("borrowNo")));
            case "requestReturn" -> readerTools(userId).requestReturnConfirmed(str(args.get("borrowNo")));
            case "adminCounterProcess" -> {
                if (!admin) throw new BusinessException(403, "仅管理员可执行柜台办理");
                yield adminTools(userId).adminCounterProcessConfirmed(str(args.get("borrowNo")));
            }
            case "adminCounterProcessBatch" -> {
                if (!admin) throw new BusinessException(403, "仅管理员可执行批量柜台办理");
                yield adminTools(userId).adminCounterProcessBatchConfirmed(str(args.get("borrowNos")));
            }
            case "adminUrgeOverdue" -> {
                if (!admin) throw new BusinessException(403, "仅管理员可执行催还");
                yield adminTools(userId).adminUrgeOverdueConfirmed(str(args.get("borrowNos")));
            }
            case "cancelMyBorrow" -> readerTools(userId).cancelMyBorrowConfirmed(str(args.get("borrowNo")));
            case "saveBookListDraft" -> new ReaderBookListTools(userId, userType, buildToolContext())
                    .saveBookListDraftConfirmed(longArg(args.get("draftId")), blankToNull(str(args.get("title"))));
            case "updateBookListInfo" -> savedBookListEditTools(userId).updateBookListInfoConfirmed(
                    longArg(args.get("listId")), nullableStr(args.get("title")),
                    nullableStr(args.get("description")), nullableStr(args.get("guide")));
            case "updateBookListStage" -> savedBookListEditTools(userId).updateBookListStageConfirmed(
                    longArg(args.get("listId")), longArg(args.get("stageId")),
                    nullableStr(args.get("name")), nullableStr(args.get("goal")));
            case "addBookListItems" -> savedBookListEditTools(userId).addBookListItemsConfirmed(
                    longArg(args.get("listId")), str(args.get("bookIds")),
                    longArg(args.get("stageId")), nullableStr(args.get("reason")));
            case "updateBookListItem" -> savedBookListEditTools(userId).updateBookListItemConfirmed(
                    longArg(args.get("listId")), longArg(args.get("itemId")),
                    nullableStr(args.get("reason")), longArg(args.get("targetStageId")),
                    integerArg(args.get("position")));
            case "removeBookListItem" -> savedBookListEditTools(userId).removeBookListItemConfirmed(
                    longArg(args.get("listId")), longArg(args.get("itemId")));
            case "deleteBookList" -> savedBookListEditTools(userId).deleteBookListConfirmed(
                    longArg(args.get("listId")));
            case "adminCancelPickup" -> {
                if (!admin) throw new BusinessException(403, "仅管理员可取消借阅");
                yield adminTools(userId).adminCancelPickupConfirmed(
                        str(args.get("borrowNo")), blankToNull(str(args.get("reason"))));
            }

            default -> throw new BusinessException(400, "不支持的授权操作：" + toolName);
        };
    }

    private ReaderSavedBookListEditTools savedBookListEditTools(Long userId) {
        return new ReaderSavedBookListEditTools(userId, currentUserType(), buildToolContext());
    }

    private String str(Object o) {
        return o == null ? "" : o.toString();
    }

    /** 可空字符串参数：null 表示未传（保持原值/不改），空串保留为「清空」语义 */
    private String nullableStr(Object o) {
        return o == null ? null : o.toString();
    }

    private Integer integerArg(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        if (o == null) {
            return null;
        }
        try {
            String text = o.toString().trim();
            return text.isEmpty() ? null : Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** 授权参数可能经 JSON 反序列化成 Integer/String，统一转为 Long */
    private Long longArg(Object o) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        if (o == null) {
            return null;
        }
        try {
            String text = o.toString().trim();
            return text.isEmpty() ? null : Long.parseLong(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
