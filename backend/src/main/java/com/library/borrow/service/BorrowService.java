package com.library.borrow.service;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.library.book.service.BookService;
import com.library.common.BorrowStatus;
import com.library.common.EnabledStatus;
import com.library.common.FineStatus;
import com.library.common.PageClamp;
import com.library.common.PageResult;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.borrow.dto.BorrowQuotaVo;
import com.library.borrow.dto.PickupResultVo;
import com.library.security.CurrentUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import com.library.ops.service.LibraryConfigService;
import com.library.user.entity.User;
import com.library.user.mapper.UserMapper;
import com.library.book.entity.Book;
import com.library.book.mapper.BookMapper;
import com.library.borrow.entity.Borrow;
import com.library.borrow.entity.BorrowLimit;
import com.library.borrow.entity.Fine;
import com.library.borrow.mapper.BorrowLimitMapper;
import com.library.borrow.mapper.BorrowMapper;
import com.library.borrow.mapper.FineMapper;

/**
 * 借阅服务（核心业务）
 */
@Slf4j
@Service
public class BorrowService {

    @Autowired
    private BorrowMapper borrowMapper;
    @Autowired
    private BorrowLimitMapper borrowLimitMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private BookMapper bookMapper;
    @Autowired
    private BookService bookService;
    @Autowired
    private FineMapper fineMapper;
    /** 馆内规则（逾期罚款费率等），管理员可在系统设置中调整 */
    @Autowired
    private LibraryConfigService libraryConfigService;

    /** 借阅申请需要在事务内按死锁退避重试，故用编程式事务而非注解 */
    @Autowired
    private PlatformTransactionManager transactionManager;

    /** 取消原因的长度上限：remark 列是 VARCHAR(100)，要留出身份前缀和分隔符的余量 */
    private static final int CANCEL_REASON_MAX_LEN = 50;

    /**
     * 同步借阅状态
     * 待取书超期 → 已取消 + 恢复库存
     * 借阅中超期 → 已逾期
     * <p>
     * SQL 条件化批量执行（不再全表加载到 Java 过滤），数据量增长时开销稳定。
     * 取消走「先查后逐条取消」以便精确恢复对应库存；逾期标记是纯 UPDATE 一步完成。
     */
    // 定时同步借阅状态：读接口不产生写副作用
    @Scheduled(fixedDelay = 60000)
    @Transactional
    public void syncBorrowStatus() {
        // 待取书超期 → 已取消（恢复库存）：条件更新，只有真正从「待取书」迁移成功的才回增库存，
        // 避免与管理员取书确认并发时把已取走的书记录误取消并虚增库存。
        List<Borrow> expiredPickups = borrowMapper.cancelExpiredPickups();
        for (Borrow b : expiredPickups) {
            int rows = borrowMapper.cancelPendingPickup(b.getId(), "取书超期已自动取消");
            if (rows > 0) {
                bookMapper.increaseAvailable(b.getBookId(), 1);
            }
        }
        // 借阅中超期 → 已逾期：单条 UPDATE 完成
        borrowMapper.markOverdueBorrows();
    }

    /**
     * 借阅列表（管理员全量 / 读者本人记录）。
     *
     * @param status 状态过滤，取值见 {@link BorrowStatus}；null 为全部
     * @param search 关键词（书名/借阅人等，语义见 XML）
     */
    public PageResult<Borrow> list(int page, int size, Integer status, String search) {
        CurrentUser cu = CurrentUser.get();
        boolean isAdmin = UserType.isAdminLevel(cu.getUserType());
        PageHelper.startPage(PageClamp.page(page), PageClamp.size(size));
        List<Borrow> list = borrowMapper.selectList(cu.getUserId(), isAdmin, status, search);
        PageInfo<Borrow> info = new PageInfo<>(list);
        return new PageResult<>(info.getList(), info.getTotal());
    }

    /**
     * 查询指定读者的全部借阅记录（显式传 userId，供书单进度、AI 书单历史摘要等使用）。
     * 不走 CurrentUser，避免在异步线程/工具调用里丢失登录上下文。
     */
    public List<Borrow> listByUser(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return borrowMapper.selectList(userId, false, null, null);
    }

    /**
     * 借阅申请（以当前登录读者身份）。
     *
     * @throws BusinessException(403) 用户不存在或已禁用 / 管理员账号不可借阅
     * @throws BusinessException(400) 额度已满、有逾期未还、图书不存在、已下架或无库存、重复借阅同书
     * @throws BusinessException(409) 并发冲突重试后仍失败
     */
    public Borrow apply(Long bookId) {
        return apply(CurrentUser.get().getUserId(), bookId);
    }

    /**
     * 借阅申请（显式操作人，供 AI 工具在无 ThreadLocal 的异步线程中调用）。
     * <p>
     * 校验链：用户可用性 → 借阅额度 → 逾期拦截 → 图书库存 → 同书查重；
     * 通过后原子扣减库存。
     * <p>
     * 并发控制：
     * <ul>
     *   <li>先对用户行加排他锁，把同一用户的额度/查重校验串行化；</li>
     *   <li>借阅码由 biz_sequence 按天原子分配，不再使用 MAX(borrow_no)+1；</li>
     *   <li>整段事务遇到死锁按退避重试，避免并发下直接抛 500。</li>
     * </ul>
     *
     * @param operatorUserId 借阅人（而非当前登录人）的用户 ID
     * @param bookId         目标图书 ID
     * @throws BusinessException(403) 用户不存在或已禁用 / 管理员账号不可借阅
     * @throws BusinessException(400) 额度已满、有逾期未还、图书不存在、已下架或无库存、重复借阅同书
     * @throws BusinessException(409) 并发冲突重试后仍失败
     */
    public Borrow apply(Long operatorUserId, Long bookId) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int maxAttempts = 3;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return tx.execute(status -> doApply(operatorUserId, bookId));
            } catch (DeadlockLoserDataAccessException | CannotAcquireLockException e) {
                log.warn("借阅申请锁冲突，第 {}/{} 次重试：userId={}, bookId={}",
                        attempt, maxAttempts, operatorUserId, bookId);
                if (attempt >= maxAttempts) {
                    throw new BusinessException(409, "系统繁忙，请稍后重试");
                }
                sleepQuietly(50L * attempt);
            } catch (DuplicateKeyException e) {
                // uk_active_borrow：同一用户同一本书已有活跃借阅（并发场景下的数据库兜底）
                log.warn("借阅申请命中唯一键：userId={}, bookId={}", operatorUserId, bookId);
                throw new BusinessException(409, "该图书已在您的借阅中，请刷新后重试");
            }
        }
        throw new BusinessException(409, "系统繁忙，请稍后重试");
    }

    /**
     * 借阅申请事务体。调用方负责开启事务与死锁重试。
     */
    private Borrow doApply(Long operatorUserId, Long bookId) {
        // 先加用户行锁，再建立一致性读快照：
        // 若先 selectById（普通读）再加锁，RR 快照会在锁等待前生成，
        // 等锁结束后额度计数仍看不到前面事务刚提交的记录，并发申请会一起穿透。
        if (userMapper.lockById(operatorUserId) == null) {
            throw new BusinessException(403, "用户不存在或已禁用");
        }
        User user = userMapper.selectById(operatorUserId);
        if (user == null || user.getStatus() != EnabledStatus.ENABLED) {
            throw new BusinessException(403, "用户不存在或已禁用");
        }
        BorrowLimit limit = borrowLimitMapper.selectByType(user.getUserType());
        if (limit == null) {
            throw new BusinessException(403, "管理员账号不可借阅");
        }
        // 额度校验（待取书 + 借阅中 + 待确认归还，书仍在借阅人手上）。
        // 用户行锁已在前面拿到，其他同用户事务必须等锁提交，因此这里的一致性读快照
        // 一定能看到前序事务的结果；不要再对 borrows 做 FOR UPDATE（空区间间隙锁会死锁）。
        int used = borrowMapper.countByUserAndStatuses(user.getId(),
                List.of(BorrowStatus.PENDING_PICKUP, BorrowStatus.BORROWING, BorrowStatus.PENDING_RETURN_CONFIRM));
        if (used >= limit.getMaxBooks()) {
            throw new BusinessException(400, "借阅额度已满（" + limit.getMaxBooks() + "本），请先归还");
        }
        // 逾期校验（书在手逾期；「逾期之后才申请归还、罚款未结算」的同样拦截）
        List<Borrow> overdue = borrowMapper.selectOverduePending(user.getId());
        if (!overdue.isEmpty()) {
            throw new BusinessException(400, overdueBlockMessage(overdue));
        }
        // 图书校验
        Book book = bookMapper.selectById(bookId);
        if (book == null) {
            throw new BusinessException(400, "图书不存在");
        }
        // 上架校验：读者列表与 AI 检索已隐藏下架图书，这里兜住直接调接口申请下架图书的情况。
        // 检查通过到扣减之间若被并发下架，由 decreaseAvailable 的 status = 1 条件兜底（影响 0 行同样回滚）
        if (!onShelf(book)) {
            throw new BusinessException(400, "《" + book.getTitle() + "》已下架，无法借阅");
        }
        if (book.getAvailableCount() <= 0) {
            throw new BusinessException(400, "该图书暂无库存");
        }
        // 同书查重：该书仍在借阅人手上（待取书/借阅中/逾期/待确认归还）时禁止重复借阅
        Borrow active = borrowMapper.selectActiveByUserAndBook(user.getId(), book.getId());
        if (active != null) {
            throw new BusinessException(400, "《" + book.getTitle() + "》已在您的借阅中（单号 " + active.getBorrowNo()
                    + "，" + activeStateText(active.getStatus()) + "），无法重复借阅");
        }

        String day = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String seqKey = "borrow:" + day;
        Long seq = allocateBorrowSeq(seqKey);
        String borrowNo = "BR" + day + String.format("%04d", seq == null ? 1L : seq);

        LocalDateTime now = LocalDateTime.now();
        Borrow record = new Borrow();
        record.setUserId(user.getId());
        record.setUserName(user.getRealName());
        record.setBookId(book.getId());
        record.setBookTitle(book.getTitle());
        record.setApplyTime(now);
        record.setRenewCount(0);
        record.setRenewMaxCount(limit.getRenewMaxCount());
        record.setPickupDeadline(now.plusDays(limit.getPickupDays()));
        record.setStatus(BorrowStatus.PENDING_PICKUP);
        record.setRemark("待取书");
        record.setBorrowNo(borrowNo);
        record.setQrPayload(String.format(
                "{\"borrowNo\":\"%s\",\"userId\":%d,\"bookId\":%d,\"bookTitle\":\"%s\"}",
                borrowNo, user.getId(), book.getId(), book.getTitle()));

        borrowMapper.insert(record);
        int rows = bookMapper.decreaseAvailable(book.getId(), 1);
        if (rows == 0) {
            // 条件扣减失败：库存已被其他事务抢空，或图书在校验后被并发下架；抛异常回滚本次借阅记录
            throw new BusinessException(400, "该图书暂无库存或已下架，请刷新后重试");
        }
        return record;
    }

    /** 死锁重试退避；中断时保留中断标记，让上层尽快退出 */
    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 分配当天借阅码序号：先 UPDATE 自增（已存在行走这条快路径，直接 X 锁串行）；
     * 当天首单才 INSERT，若并发创建撞唯一键则回到 UPDATE 路径重试。
     */
    private Long allocateBorrowSeq(String seqKey) {
        if (borrowMapper.bumpSequence(seqKey) == 0) {
            try {
                borrowMapper.createSequence(seqKey);
            } catch (DuplicateKeyException e) {
                // 其他事务已创建当天序列行，回到 UPDATE 路径
                if (borrowMapper.bumpSequence(seqKey) == 0) {
                    throw new BusinessException(409, "借阅码分配冲突，请重试");
                }
            }
        }
        return borrowMapper.lastSequence();
    }

    /**
     * 取书确认（管理员，支持批量，供借阅码弹窗等场景）。
     *
     * @param borrowNos 借阅码列表（逐条办理，单条失败不影响其余）
     * @throws BusinessException(403) 非管理员
     */
    public PickupResultVo pickup(List<String> borrowNos) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            throw new BusinessException(403, "仅管理员可取书确认");
        }
        return pickup(borrowNos, cu.getUserId());
    }

    /**
     * 取书确认（显式管理员 ID，供 AI 工具调用）。
     *
     * @param borrowNos 借阅码列表（逐条办理，单条失败不影响其余）
     * @param adminId   取书操作管理员 ID（写入 pickupAdminId）
     */
    @Transactional
    public PickupResultVo pickup(List<String> borrowNos, Long adminId) {
        List<Map<String, Object>> results = new ArrayList<>();
        int success = 0;
        for (String no : borrowNos) {
            Map<String, Object> r = new HashMap<>();
            r.put("borrowNo", no);
            try {
                Borrow record = borrowMapper.selectByBorrowNo(no);
                if (record == null) {
                    throw new BusinessException("借阅码不存在");
                }
                doPickup(record, adminId);
                r.put("success", true);
                r.put("record", record);
                success++;
            } catch (BusinessException e) {
                r.put("success", false);
                r.put("message", e.getMessage());
            }
        }
        int fail = borrowNos.size() - success;
        return new PickupResultVo(results, success, fail);
    }

    /**
     * 执行取书：{@link BorrowStatus#PENDING_PICKUP} → {@link BorrowStatus#BORROWING}，
     * 按借阅人类型额度计算应还时间。
     */
    private void doPickup(Borrow record, Long adminId) {
        if (record.getStatus() != BorrowStatus.PENDING_PICKUP) {
            throw new BusinessException("该记录非待取书状态");
        }
        User borrower = userMapper.selectById(record.getUserId());
        BorrowLimit limit = borrower == null ? null : borrowLimitMapper.selectByType(borrower.getUserType());
        if (limit == null) {
            throw new BusinessException("无法获取借阅额度");
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = borrowMapper.updatePickup(
                record.getId(), BorrowStatus.BORROWING, now,
                now.plusDays(limit.getLoanDays()), "",
                adminId
        );
        if (rows == 0) {
            throw new BusinessException("该记录已被处理，请刷新后重试");
        }
    }

    /**
     * 取消待取书记录（以当前登录人身份）。读者只能取消本人记录，管理员可取消任意记录。
     *
     * @param id       借阅记录 ID（与 borrowNo 二选一）
     * @param borrowNo 借阅码（与 id 二选一）
     * @param reason   取消原因（可空，写入备注）
     * @throws BusinessException(403) 非管理员取消他人记录
     * @throws BusinessException(400) 记录不存在 / 取消原因过长
     * @throws BusinessException(409) 非待取书状态 / 已被取书或取消
     */
    @Transactional
    public Borrow cancel(Long id, String borrowNo, String reason) {
        CurrentUser cu = CurrentUser.get();
        return cancel(cu.getUserId(), cu.getUserType(), id, borrowNo, reason);
    }

    /**
     * 取消待取书记录（显式操作人，供AI工具在无 ThreadLocal 的异步线程中调用）。
     * 先用条件更新把状态从待取书改为已取消，影响行数为 1 才恢复库存；影响为 0 行说明已被取书确认
     * 超期任务或另一次取消抢先处理，此时不做任何后续写入
     * 借阅额度按照【待取书/借阅中/待确认归还】的记录数实时统计，记录离开待取书后自动释放，无需单独处理。
     *
     * @param operatorUserId    操作人用户 ID
     * @param operatorUserType  操作人类型（3=管理员可取消任意记录，否则仅限本人记录）
     * @param id    借阅记录 ID（与 borrowNo 二选一）
     * @param borrowNo  借阅码（与 id 二选一）
     * @param reason   取消原因（可空，写入备注）
     * @return 返回记录
     */
    @Transactional
    public Borrow cancel(Long operatorUserId, Integer operatorUserType, Long id, String borrowNo, String reason) {
        Borrow record = findRecord(id, borrowNo);
        // 非管理员只能操作本人记录
        if (!UserType.isAdminLevel(operatorUserType) && !record.getUserId().equals(operatorUserId)) {
            throw new BusinessException(403, "只能取消本人的借阅记录");
        }
        if (reason != null && reason.length() > CANCEL_REASON_MAX_LEN) {
            throw new BusinessException(400, "取消原因不能超过" + CANCEL_REASON_MAX_LEN + "字");
        }
        // 读到的状态只用来给出明确提示；真正决定能否取消的是下面条件更新的影响行数
        if (record.getStatus() != BorrowStatus.PENDING_PICKUP) {
            throw new BusinessException(409, "该记录非待取书状态，无法取消");
        }
        String remark = cancelRemark(operatorUserType, reason);
        int rows = borrowMapper.cancelPendingPickup(record.getId(), remark);
        if (rows == 0) {
            throw new BusinessException(409, "该记录已被取书或取消，请刷新后重试");
        }
        // 跨模块不直接用别人的 Mapper：库存的增减走图书模块自己的服务方法
        int stockRows = bookService.restoreAvailable(record.getBookId(), 1);
        if (stockRows == 0) {
            // 正常不会发生：可借数已等于馆藏总数，说明库存数据此前已异常，记录告警供排查
            log.warn("取消后库存未回增（可能已经达到馆藏上限）: borrowId={}, bookId={}", record.getId(), record.getBookId());
        }
        record.setStatus(BorrowStatus.CANCELLED);
        record.setRemark(remark);
        return record;
    }

    /** 取消备注：按照操作人身份区分【读者主动取消】和【管理员取消】，原因（如有）追加在后 */
    private String cancelRemark(Integer operatorUserType, String reason) {
        String base = UserType.isAdminLevel(operatorUserType) ? "管理员取消" : "读者主动取消";
        if (reason == null || reason.isBlank()) {
            return base;
        }
        // 分隔符与 rejectReturn 写备注的写法保持一致
        return base + "：" + reason.trim();
    }

    /**
     * 归还入口（按当前登录人角色分流）。
     * 用户：发起归还申请 1/3 → 5（待确认归还），库存不变，需管理员确认
     * 管理员：直接归还 1/3 → 2（柜台现场收书场景），库存 +1
     *
     * @param id       借阅记录 ID（与 borrowNo 二选一）
     * @param borrowNo 借阅码（与 id 二选一）
     * @throws BusinessException(403) 非管理员归还他人图书
     * @throws BusinessException(400) 记录不存在 / 状态不可归还
     */
    public Borrow returnBook(Long id, String borrowNo) {
        CurrentUser cu = CurrentUser.get();
        return returnBook(cu.getUserId(), cu.getUserType(), id, borrowNo);
    }

    /**
     * 归还入口（显式操作人，供 AI 工具在无 ThreadLocal 的异步线程中调用）。
     *
     * @param operatorUserId    操作人用户 ID
     * @param operatorUserType  操作人类型（3=管理员直接归还，否则仅限本人记录发起归还申请）
     * @throws BusinessException(403) 非管理员归还他人图书
     * @throws BusinessException(400) 记录不存在 / 状态不可归还
     */
    @Transactional
    public Borrow returnBook(Long operatorUserId, Integer operatorUserType, Long id, String borrowNo) {
        Borrow record = findRecord(id, borrowNo);
        // 非管理员只能操作本人记录
        if (!UserType.isAdminLevel(operatorUserType) && !record.getUserId().equals(operatorUserId)) {
            throw new BusinessException(403, "只能归还本人借阅的图书");
        }
        if (record.getStatus() != BorrowStatus.BORROWING && record.getStatus() != BorrowStatus.OVERDUE) {
            throw new BusinessException("该记录状态不可归还");
        }
        LocalDateTime now = LocalDateTime.now();
        if (UserType.isAdminLevel(operatorUserType)) {
            // 管理员直接归还，罚款按当前时间结算
            return completeReturn(record, now, operatorUserId, "已归还（管理员确认）");
        }
        // 用户发起归还申请，进入待确认归还；条件更新防止与直接归还并发时覆盖已完结状态
        int rows = borrowMapper.updateReturnRequest(record.getId(), now, "待确认归还");
        if (rows == 0) {
            throw new BusinessException(409, "该记录状态已变化，请刷新后重试");
        }
        record.setStatus(BorrowStatus.PENDING_RETURN_CONFIRM);
        record.setReturnRequestTime(now);
        record.setRemark("待确认归还");
        return record;
    }

    /**
     * 归还确认（管理员）：实物核对后完成归还 5 → 2。
     * 逾期罚款以「用户申请归还时间」为基准计算。
     *
     * @throws BusinessException(403) 非管理员
     * @throws BusinessException(400) 记录不存在 / 非 {@link BorrowStatus#PENDING_RETURN_CONFIRM} 状态
     */
    @Transactional
    public Borrow confirmReturn(Long id, String borrowNo) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            throw new BusinessException(403, "仅管理员可确认归还");
        }
        Borrow record = findRecord(id, borrowNo);
        if (record.getStatus() != BorrowStatus.PENDING_RETURN_CONFIRM) {
            throw new BusinessException("该记录非待确认归还状态");
        }
        LocalDateTime effective = record.getReturnRequestTime() != null
                ? record.getReturnRequestTime() : LocalDateTime.now();
        return completeReturn(record, effective, cu.getUserId(), "已归还");
    }

    /**
     * 驳回归还申请（管理员）：未收到书 / 图书污损等。
     * 状态按是否超期回落到 1 借阅中 / 3 已逾期，逾期继续计算。
     *
     * @param reason 驳回原因（写入备注，可为空）
     * @throws BusinessException(403) 非管理员
     * @throws BusinessException(400) 记录不存在 / 非 {@link BorrowStatus#PENDING_RETURN_CONFIRM} 状态
     */
    @Transactional
    public Borrow rejectReturn(Long id, String borrowNo, String reason) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            throw new BusinessException(403, "仅管理员可驳回归还申请");
        }
        Borrow record = findRecord(id, borrowNo);
        if (record.getStatus() != BorrowStatus.PENDING_RETURN_CONFIRM) {
            throw new BusinessException("该记录非待确认归还状态");
        }
        LocalDateTime now = LocalDateTime.now();
        boolean overdue = record.getDueTime() != null && record.getDueTime().isBefore(now);
        int backStatus = overdue ? BorrowStatus.OVERDUE : BorrowStatus.BORROWING;
        String remark = "归还申请被驳回" + (reason == null || reason.isBlank() ? "" : "：" + reason);
        int rows = borrowMapper.updateReturnReject(record.getId(), backStatus, remark);
        if (rows == 0) {
            throw new BusinessException(409, "该记录已被处理，请刷新后重试");
        }
        record.setStatus(backStatus);
        record.setReturnRequestTime(null);
        record.setRemark(remark);
        return record;
    }

    /**
     * 完成归还（库存 +1 + 按生效时间结算逾期罚款）。
     * <p>
     * 先做条件状态迁移，只有迁移成功的事务才允许加库存/插罚款；
     * 并发确认时其余事务影响行数为 0，直接抛 409，不会重复加库存或重复罚款。
     *
     * @param effectiveTime 罚款结算基准时间：用户申请归还时间 / 管理员直接归还时间
     */
    private Borrow completeReturn(Borrow record, LocalDateTime effectiveTime, Long adminId, String remark) {
        // 逾期罚款：应还日之后按自然日计费
        int days = 0;
        if (record.getDueTime() != null && effectiveTime.isAfter(record.getDueTime())) {
            days = (int) java.time.temporal.ChronoUnit.DAYS.between(
                    record.getDueTime().toLocalDate(), effectiveTime.toLocalDate());
        }
        boolean needFine = days > 0;
        BigDecimal fineAmount = needFine
                ? libraryConfigService.getFineRatePerDay().multiply(BigDecimal.valueOf(days))
                : null;
        String finalRemark = needFine ? remark + "，逾期罚款已生成" : remark;

        LocalDateTime now = LocalDateTime.now();
        int rows = borrowMapper.updateReturn(record.getId(), now, BorrowStatus.RETURNED, finalRemark, adminId);
        if (rows == 0) {
            throw new BusinessException(409, "该记录已被处理，请刷新后重试");
        }
        if (needFine) {
            Fine fine = new Fine();
            fine.setUserId(record.getUserId());
            fine.setUserName(record.getUserName());
            fine.setBorrowRecordId(record.getId());
            fine.setBorrowNo(record.getBorrowNo());
            fine.setBookTitle(record.getBookTitle());
            fine.setDaysOverdue(days);
            // 罚款费率取馆内规则配置（系统设置 · 借阅规则，默认 0.50 元/天）
            fine.setAmount(fineAmount);
            fine.setReason("逾期归还");
            fine.setFineType("OVERDUE_RETURN");
            fine.setStatus(FineStatus.UNPAID);
            // ON DUPLICATE KEY + uk_fine_borrow_type 保证同一借阅同类型罚款只落一条
            fineMapper.insert(fine);
        }
        int stockRows = bookMapper.increaseAvailable(record.getBookId(), 1);
        if (stockRows == 0) {
            // 正常情况下不会发生；若触发说明库存已异常（>= total_count），记录告警供运维排查
            log.warn("归还后库存未回增（可能已达馆藏上限）：borrowId={}, bookId={}",
                    record.getId(), record.getBookId());
        }
        record.setStatus(BorrowStatus.RETURNED);
        record.setReturnTime(now);
        record.setRemark(finalRemark);
        return record;
    }

    /**
     * 批量办理（管理员，柜台统一事务入口）。
     * 取书 / 归还 / 归还确认本质是同一笔柜台事务，仅目的不同，
     * 按记录状态自动分流：0 待取书 → 取书；1/3 → 直接归还；5 → 归还确认。
     *
     * @throws BusinessException(403) 非管理员
     */
    public PickupResultVo batchProcess(List<Long> ids, List<String> borrowNos) {
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType())) {
            throw new BusinessException(403, "仅管理员可批量办理");
        }
        return batchProcess(ids, borrowNos, cu.getUserId());
    }

    /**
     * 批量办理（显式管理员 ID，供 AI 工具在无 ThreadLocal 的异步线程中调用）。
     * 调用方需自行保证操作者为管理员。
     */
    @Transactional
    public PickupResultVo batchProcess(List<Long> ids, List<String> borrowNos, Long adminId) {
        List<Long> idList = ids == null ? Collections.emptyList() : ids;
        List<String> noList = borrowNos == null ? Collections.emptyList() : borrowNos;
        List<Map<String, Object>> results = new ArrayList<>(idList.size() + noList.size());
        int success = 0;
        for (Long id : idList) {
            Map<String, Object> r = new HashMap<>();
            r.put("requestId", id);
            success += processOne(r, id, null, adminId);
            results.add(r);
        }
        for (String no : noList) {
            Map<String, Object> r = new HashMap<>();
            r.put("requestBorrowNo", no);
            success += processOne(r, null, no, adminId);
            results.add(r);
        }
        return new PickupResultVo(results, success, idList.size() + noList.size() - success);
    }

    /**
     * 按状态分流办理单条记录
     * @return 1 成功 / 0 失败（失败原因写入 result.message）
     */
    private int processOne(Map<String, Object> result, Long id, String borrowNo, Long adminId) {
        try {
            Borrow record = findRecord(id, borrowNo);
            result.put("id", record.getId());
            result.put("borrowNo", record.getBorrowNo());
            result.put("bookTitle", record.getBookTitle());
            result.put("userName", record.getUserName());
            String action;
            switch (record.getStatus()) {
                case BorrowStatus.PENDING_PICKUP -> {
                    doPickup(record, adminId);
                    action = "pickup";
                }
                case BorrowStatus.BORROWING, BorrowStatus.OVERDUE -> {
                    completeReturn(record, LocalDateTime.now(), adminId, "已归还（柜台办理）");
                    action = "return";
                }
                case BorrowStatus.PENDING_RETURN_CONFIRM -> {
                    LocalDateTime effective = record.getReturnRequestTime() != null
                            ? record.getReturnRequestTime() : LocalDateTime.now();
                    completeReturn(record, effective, adminId, "已归还");
                    action = "confirm";
                }
                default -> throw new BusinessException("该状态无需柜台办理");
            }
            result.put("success", true);
            result.put("action", action);
            return 1;
        } catch (BusinessException e) {
            result.put("success", false);
            result.put("message", e.getMessage());
            return 0;
        }
    }

    /**
     * 续借（以当前登录人身份）。
     *
     * @throws BusinessException(403) 非管理员续借他人记录
     * @throws BusinessException(400) 记录不存在 / 非借阅中 / 次数用完 / 有逾期未还
     */
    @Transactional
    public Borrow renew(Long id, String borrowNo) {
        CurrentUser cu = CurrentUser.get();
        return renew(cu.getUserId(), cu.getUserType(), id, borrowNo);
    }

    /**
     * 续借（显式操作人，供 AI 工具在无 ThreadLocal 的异步线程中调用）。
     * 非管理员只能续借本人记录；应还时间顺延借阅人类型的续借天数。
     *
     * @throws BusinessException(403) 非管理员续借他人记录
     * @throws BusinessException(400) 记录不存在 / 非借阅中 / 次数用完 / 有逾期未还
     */
    @Transactional
    public Borrow renew(Long operatorUserId, Integer operatorUserType, Long id, String borrowNo) {
        Borrow record;
        if (id != null) {
            record = borrowMapper.selectById(id);
        } else if (borrowNo != null) {
            record = borrowMapper.selectByBorrowNo(borrowNo);
        } else {
            throw new BusinessException("请提供借阅记录ID或借阅码");
        }
        if (record == null) {
            throw new BusinessException("借阅记录不存在");
        }
        if (!UserType.isAdminLevel(operatorUserType) && !record.getUserId().equals(operatorUserId)) {
            throw new BusinessException(403, "只能续借本人借阅的图书");
        }
        if (record.getStatus() != BorrowStatus.BORROWING) {
            throw new BusinessException("只有借阅中的记录可续借");
        }
        if (record.getRenewCount() >= record.getRenewMaxCount()) {
            throw new BusinessException("续借次数已用完");
        }
        // 有其他逾期不可续借（书在手逾期 / 逾期归还罚款未结算）
        List<Borrow> overdueForRenew = borrowMapper.selectOverduePending(record.getUserId());
        if (!overdueForRenew.isEmpty()) {
            throw new BusinessException(overdueBlockMessage(overdueForRenew) + "，暂不可续借");
        }
        // 获取额度规则
        User user = userMapper.selectById(record.getUserId());
        BorrowLimit limit = borrowLimitMapper.selectByType(user.getUserType());
        LocalDateTime newDueTime = record.getDueTime().plusDays(limit.getRenewDays());
        int expectedRenewCount = record.getRenewCount();
        // 以 renew_count 为乐观锁版本：并发续借时只有一个事务能命中，其余返回 409
        int rows = borrowMapper.updateRenew(record.getId(), newDueTime, expectedRenewCount + 1, expectedRenewCount);
        if (rows == 0) {
            throw new BusinessException(409, "该记录状态已变化，请刷新后重试");
        }
        record.setDueTime(newDueTime);
        record.setRenewCount(expectedRenewCount + 1);
        return record;
    }

    /**
     * 当前读者的借阅额度概览：上限、已用、剩余、逾期数、是否可借。
     * 管理员账号（无借阅额度配置）返回全零且 canBorrow=false。
     */
    public BorrowQuotaVo quota() {
        CurrentUser cu = CurrentUser.get();
        User user = userMapper.selectById(cu.getUserId());
        BorrowLimit limit = borrowLimitMapper.selectByType(user.getUserType());
        BorrowQuotaVo vo = new BorrowQuotaVo();
        if (limit == null) {
            vo.setMaxBooks(0);
            vo.setUsed(0);
            vo.setRemaining(0);
            vo.setOverdueCount(0);
            vo.setCanBorrow(false);
            return vo;
        }
        int used = borrowMapper.countByUserAndStatuses(user.getId(),
                List.of(BorrowStatus.PENDING_PICKUP, BorrowStatus.BORROWING, BorrowStatus.PENDING_RETURN_CONFIRM));
        List<Borrow> overdue = borrowMapper.selectOverduePending(user.getId());
        int holding = (int) overdue.stream().filter(b -> b.getStatus() == BorrowStatus.OVERDUE).count();
        vo.setMaxBooks(limit.getMaxBooks());
        vo.setUsed(used);
        vo.setRemaining(Math.max(0, limit.getMaxBooks() - used));
        vo.setOverdueCount(overdue.size());
        vo.setOverdueHolding(holding);
        vo.setPendingReturnOverdue(overdue.size() - holding);
        vo.setCanBorrow(used < limit.getMaxBooks() && overdue.isEmpty());
        return vo;
    }

    /**
     * 借阅可借性预检：可借返回 null，不可借返回拒绝原因（不抛异常）。
     * 供 AI 工具在弹出授权卡之前预检——把业务拦截提前到用户确认之前，
     * 避免用户在授权卡上确认后才被 {@link #apply} 的校验打回。校验规则与 apply 保持一致。
     *
     * @param bookId 目标图书（可空：为空时跳过同书查重，仅做用户级校验）
     */
    public String checkBorrowable(Long userId, Long bookId) {
        User user = userMapper.selectById(userId);
        if (user == null || user.getStatus() != EnabledStatus.ENABLED) {
            return "用户不存在或已禁用，无法办理借阅";
        }
        BorrowLimit limit = borrowLimitMapper.selectByType(user.getUserType());
        if (limit == null) {
            return "当前账号类型不可借阅";
        }
        int used = borrowMapper.countByUserAndStatuses(userId,
                List.of(BorrowStatus.PENDING_PICKUP, BorrowStatus.BORROWING, BorrowStatus.PENDING_RETURN_CONFIRM));
        if (used >= limit.getMaxBooks()) {
            return "借阅额度已用满（" + used + "/" + limit.getMaxBooks() + " 本），请先归还部分图书后再申请";
        }
        List<Borrow> overdue = borrowMapper.selectOverduePending(userId);
        if (!overdue.isEmpty()) {
            return overdueBlockMessage(overdue);
        }
        if (bookId != null) {
            Book book = bookMapper.selectById(bookId);
            if (book == null) {
                return "图书不存在";
            }
            if (!onShelf(book)) {
                return "《" + book.getTitle() + "》已下架，无法借阅";
            }
            Borrow active = borrowMapper.selectActiveByUserAndBook(userId, bookId);
            if (active != null) {
                return "《" + active.getBookTitle() + "》已在您的借阅中（单号 " + active.getBorrowNo()
                        + "，" + activeStateText(active.getStatus()) + "），无法重复借阅；如需归还请说明归还意图";
            }
        }
        return null;
    }

    /** 在借状态文案（同书查重的提示语用） */
    private String activeStateText(Integer status) {
        return BorrowStatus.label(status);
    }

    /** 图书是否在架（status=1）。下架图书不出现在读者列表与 AI 检索中，同样不可申请借阅 */
    private static boolean onShelf(Book book) {
        return book.getStatus() != null && book.getStatus() == EnabledStatus.ENABLED;
    }

    /**
     * 逾期未还拦截文案：区分「书在手逾期」与「逾期归还待确认（罚款未结算）」，带具体书名，
     * 避免笼统的「有逾期未还」让读者误以为是历史罚款未缴清。
     */
    private String overdueBlockMessage(List<Borrow> overdue) {
        String holding = titles(overdue.stream().filter(b -> b.getStatus() == BorrowStatus.OVERDUE).toList());
        String pending = titles(overdue.stream().filter(b -> b.getStatus() != BorrowStatus.OVERDUE).toList());
        StringBuilder msg = new StringBuilder();
        if (!holding.isEmpty()) {
            msg.append("您有逾期未还图书 ").append(holding).append("，请先归还后再借阅");
        }
        if (!pending.isEmpty()) {
            if (msg.length() > 0) {
                msg.append("；");
            }
            msg.append(pending).append("为逾期归还，待管理员确认结算罚款前暂不可借阅");
        }
        return msg.toString();
    }

    private String titles(List<Borrow> list) {
        return list.stream()
                .map(b -> "《" + b.getBookTitle() + "》")
                .reduce((a, b) -> a + "、" + b)
                .orElse("");
    }

    /**
     * 按记录 ID 或借阅码查找借阅记录
     */
    private Borrow findRecord(Long id, String borrowNo) {
        Borrow record;
        if (id != null) {
            record = borrowMapper.selectById(id);
        } else if (borrowNo != null && !borrowNo.isBlank()) {
            record = borrowMapper.selectByBorrowNo(borrowNo);
        } else {
            throw new BusinessException("请提供借阅记录ID或借阅码");
        }
        if (record == null) {
            throw new BusinessException("借阅记录不存在");
        }
        return record;
    }
}
