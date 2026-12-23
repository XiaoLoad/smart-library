package com.library.ops.service;

import com.library.book.entity.Book;
import com.library.book.mapper.BookMapper;
import com.library.common.BorrowStatus;
import com.library.common.FineStatus;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.borrow.entity.Borrow;
import com.library.borrow.entity.BorrowLimit;
import com.library.borrow.entity.Fine;
import com.library.borrow.mapper.BorrowLimitMapper;
import com.library.borrow.mapper.BorrowMapper;
import com.library.borrow.mapper.FineMapper;
import com.library.ops.dto.DemoClearResultVo;
import com.library.ops.dto.DemoSeedRequest;
import com.library.ops.dto.DemoSeedResultVo;
import com.library.security.CurrentUser;
import com.library.user.entity.User;
import com.library.user.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 演示数据服务（仅超级管理，超级管理 = 4）。
 * <p>
 * 目标：为演示快速制造平时难以自然产生的数据（逾期记录、罚款等），
 * 且可整体清理恢复。设计要点：
 * <ul>
 *   <li>生成的记录全部打 is_demo=1 标记，清理接口据此恢复库存、删罚款、物理删除；</li>
 *   <li>「已逾期」场景只把 due_time 设为过去，真正的逾期状态由定时任务
 *       （syncBorrowStatus，每分钟）自然标记，界面上与真实逾期完全一致；</li>
 *   <li>「逾期已归还」场景复用归还链路的罚款算法（逾期自然日 × 费率），金额真实；</li>
 *   <li>库存走条件扣减/回增，失败即回滚，不产生孤立记录。</li>
 * </ul>
 */
@Slf4j
@Service
public class DemoDataService {

    /** 逾期场景默认逾期天数 */
    private static final int DEFAULT_OVERDUE_DAYS = 5;
    /** 借阅中场景默认已借天数（应还时间落在未来，不会被定时任务标逾期） */
    private static final int DEFAULT_BORROWED_DAYS = 10;

    @Autowired
    private BorrowMapper borrowMapper;
    @Autowired
    private FineMapper fineMapper;
    @Autowired
    private BookMapper bookMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private BorrowLimitMapper borrowLimitMapper;
    /** 馆内规则（罚款费率），与归还链路同一来源 */
    @Autowired
    private LibraryConfigService libraryConfigService;
    /** 造数逐条独立事务用编程式事务：同 Bean 内调注解方法会被代理绕过，故不用 @Transactional */
    @Autowired
    private PlatformTransactionManager transactionManager;

    /** 仅超级管理可操作；Controller 已校验，服务层再兜底一次（防御纵深） */
    private void requireSuperAdmin() {
        CurrentUser cu = CurrentUser.get();
        if (cu == null || cu.getUserType() == null || cu.getUserType() != UserType.SUPER_ADMIN) {
            throw new BusinessException(403, "仅超级管理可操作");
        }
    }

    /**
     * 生成演示借阅数据（仅超级管理）。
     * 逐条独立事务：单条失败（如图书无库存、已有同书在借）不影响其余，且失败不会留下扣掉的库存。
     */
    public DemoSeedResultVo seed(DemoSeedRequest req) {
        requireSuperAdmin();
        User user = userMapper.selectById(req.getUserId());
        if (user == null || user.getStatus() == null || user.getStatus() != 1) {
            throw new BusinessException(400, "目标读者不存在或已禁用");
        }
        if (user.getUserType() == null || UserType.isAdminLevel(user.getUserType())) {
            throw new BusinessException(400, "目标读者只能是教师/学生账号");
        }
        BorrowLimit limit = borrowLimitMapper.selectByType(user.getUserType());
        if (limit == null) {
            throw new BusinessException(400, "该读者身份缺少借阅额度配置，无法生成");
        }
        if (req.getScenarios() == null || req.getScenarios().isEmpty()) {
            throw new BusinessException(400, "生成场景不能为空");
        }
        if (req.getBookIds() == null || req.getBookIds().isEmpty()) {
            throw new BusinessException(400, "图书列表不能为空");
        }
        int overdueDays = req.getOverdueDays() != null ? req.getOverdueDays() : DEFAULT_OVERDUE_DAYS;
        int borrowedDays = req.getBorrowedDays() != null ? req.getBorrowedDays() : DEFAULT_BORROWED_DAYS;

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        List<Long> ids = new ArrayList<>();
        List<String> nos = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < req.getScenarios().size(); i++) {
            String scenario = req.getScenarios().get(i);
            // 图书少于场景数时循环复用：同一场景批次的图书顺序与场景一一对应
            Long bookId = req.getBookIds().get(i % req.getBookIds().size());
            try {
                Borrow record = tx.execute(status ->
                        seedOne(req.getUserId(), user.getRealName(), bookId, scenario, overdueDays, borrowedDays));
                if (record == null) {
                    throw new BusinessException(500, "生成失败");
                }
                ids.add(record.getId());
                nos.add(record.getBorrowNo());
            } catch (BusinessException e) {
                failures.add("场景 " + scenario + "（图书 " + bookId + "）：" + e.getMessage());
            } catch (DuplicateKeyException e) {
                // uk_active_borrow：该读者同一本书已有未完结记录，事务已回滚（库存不扣）
                failures.add("场景 " + scenario + "（图书 " + bookId + "）：该读者已有同一本书的在借记录，无法重复生成");
            }
        }
        DemoSeedResultVo vo = new DemoSeedResultVo();
        vo.setBorrowIds(ids);
        vo.setBorrowNos(nos);
        vo.setCreated(ids.size());
        vo.setFailures(failures);
        return vo;
    }

    /**
     * 生成单条演示记录（由 {@link #seed} 用 TransactionTemplate 包裹，扣库存/插记录/插罚款同成同败）。
     */
    private Borrow seedOne(Long userId, String userName, Long bookId, String scenario,
                           int overdueDays, int borrowedDays) {
        Book book = bookMapper.selectById(bookId);
        if (book == null) {
            throw new BusinessException(400, "图书不存在");
        }
        int rows = bookMapper.decreaseAvailable(bookId, 1);
        if (rows == 0) {
            throw new BusinessException(400, "《" + book.getTitle() + "》无库存或已下架");
        }
        LocalDateTime now = LocalDateTime.now();
        Borrow record = new Borrow();
        record.setUserId(userId);
        record.setUserName(userName);
        record.setBookId(bookId);
        record.setBookTitle(book.getTitle());
        record.setRenewCount(0);
        record.setRenewMaxCount(1);
        record.setIsDemo(1);
        record.setBorrowNo(allocateBorrowNo());
        record.setApplyTime(now.minusDays(borrowedDays + overdueDays));

        String s = scenario == null ? "" : scenario;
        boolean needFine = false;
        switch (s) {
            case "BORROWING" -> {
                record.setBorrowTime(now.minusDays(borrowedDays));
                record.setDueTime(now.plusDays(1));
                record.setStatus(BorrowStatus.BORROWING);
                record.setRemark("演示数据：借阅中");
            }
            case "OVERDUE" -> {
                // 只把应还时间设为过去，状态由定时任务自然标记为逾期，界面与真实逾期一致
                record.setBorrowTime(now.minusDays(borrowedDays + overdueDays));
                record.setDueTime(now.minusDays(overdueDays));
                record.setStatus(BorrowStatus.BORROWING);
                record.setRemark("演示数据：待定时任务标记逾期");
            }
            case "RETURNED_OVERDUE" -> {
                // 与真实归还同口径：罚款天数 = 应还日到归还日的自然日差，
                // 这里反推 dueTime，保证 DAYS.between(dueDate, returnDate) 正好等于 overdueDays
                record.setReturnTime(now.minusDays(1));
                record.setDueTime(record.getReturnTime().minusDays(overdueDays));
                record.setBorrowTime(record.getDueTime().minusDays(borrowedDays));
                record.setApplyTime(record.getBorrowTime().minusDays(1));
                record.setStatus(BorrowStatus.RETURNED);
                record.setRemark("演示数据：逾期已归还，罚款已生成");
                needFine = true;
            }
            default -> throw new BusinessException(400,
                    "未知场景：" + s + "（可选 BORROWING / OVERDUE / RETURNED_OVERDUE）");
        }
        borrowMapper.insert(record);
        // 罚款依赖借阅记录主键（fines.borrow_record_id NOT NULL 且有外键），必须在 insert 回填 id 之后插
        if (needFine) {
            insertOverdueFine(record, overdueDays);
        }
        return record;
    }

    /** 逾期罚款组装：与归还链路（BorrowService.completeReturn）同一算法与来源 */
    private void insertOverdueFine(Borrow record, int days) {
        Fine fine = new Fine();
        fine.setUserId(record.getUserId());
        fine.setUserName(record.getUserName());
        fine.setBorrowRecordId(record.getId());
        fine.setBorrowNo(record.getBorrowNo());
        fine.setBookTitle(record.getBookTitle());
        fine.setDaysOverdue(days);
        BigDecimal rate = libraryConfigService.getFineRatePerDay();
        fine.setAmount(rate.multiply(BigDecimal.valueOf(days)));
        fine.setReason("逾期归还");
        fine.setFineType("OVERDUE_RETURN");
        fine.setStatus(FineStatus.UNPAID);
        fineMapper.insert(fine);
    }

    /**
     * 清理单条演示记录（仅超级管理）：单事务原子完成，逻辑同 {@link #clear()} 的单条路径。
     */
    @Transactional
    public void removeOne(Long id) {
        requireSuperAdmin();
        if (id == null) {
            throw new BusinessException(400, "借阅记录 ID 不能为空");
        }
        // 先锁借阅行，避免与并发归还/取书交错导致重复回增库存
        Borrow record = borrowMapper.selectByIdForUpdate(id);
        if (record == null || record.getIsDemo() == null || record.getIsDemo() != 1) {
            throw new BusinessException(404, "演示借阅记录不存在");
        }
        if (isOnHand(record.getStatus())) {
            int rows = bookMapper.increaseAvailable(record.getBookId(), 1);
            if (rows == 0) {
                throw new BusinessException(409, "库存恢复失败（可能已达馆藏上限），请核对后重试");
            }
        }
        borrowMapper.deleteDemoFines(List.of(record.getBorrowNo()));
        int deleted = borrowMapper.deleteDemoById(record.getId());
        if (deleted == 0) {
            // 正常情况下锁行后不会发生；若发生说明已被处理，补偿回已回增的库存并报错
            compensateStock(record);
            throw new BusinessException(409, "该记录已被清理，请刷新后重试");
        }
    }

    /**
     * 清理全部演示数据（仅超级管理）：单事务原子完成，
     * 锁定演示记录后先恢复在借库存、删关联罚款，再物理删除借阅记录（fines 外键先删）。
     */
    @Transactional
    public DemoClearResultVo clear() {
        requireSuperAdmin();
        List<Borrow> demoList = borrowMapper.selectDemoListForUpdate();
        DemoClearResultVo vo = new DemoClearResultVo();
        List<String> borrowNos = new ArrayList<>();
        int restored = 0;
        for (Borrow b : demoList) {
            borrowNos.add(b.getBorrowNo());
            if (isOnHand(b.getStatus())) {
                int rows = bookMapper.increaseAvailable(b.getBookId(), 1);
                if (rows == 0) {
                    throw new BusinessException(409, "清理失败：借阅记录 " + b.getBorrowNo()
                            + " 对应图书库存恢复异常（可借数已达馆藏上限），请先核对库存");
                }
                restored++;
            }
        }
        // fk_fines_borrow 外键引用 borrows(id)：必须先删罚款再删借阅记录
        int removedFines = borrowNos.isEmpty() ? 0 : borrowMapper.deleteDemoFines(borrowNos);
        int removedBorrows = 0;
        for (Borrow b : demoList) {
            removedBorrows += borrowMapper.deleteDemoById(b.getId());
        }
        vo.setRemovedBorrows(removedBorrows);
        vo.setRemovedFines(removedFines);
        vo.setRestoredStock(restored);
        vo.setSkipped(new ArrayList<>());
        return vo;
    }

    /** 书是否仍在借阅人手上（需回增库存）：待取书/借阅中/已逾期/待确认归还 */
    private static boolean isOnHand(Integer status) {
        return status != null && (status == BorrowStatus.PENDING_PICKUP
                || status == BorrowStatus.BORROWING
                || status == BorrowStatus.OVERDUE
                || status == BorrowStatus.PENDING_RETURN_CONFIRM);
    }

    /** 补偿：删除失败时把前面已回增的库存扣回（失败只记录告警，不掩盖主异常） */
    private void compensateStock(Borrow record) {
        if (!isOnHand(record.getStatus())) {
            return;
        }
        int revert = bookMapper.decreaseAvailable(record.getBookId(), 1);
        if (revert == 0) {
            log.warn("库存补偿扣回失败（图书可能已下架或库存异常）：borrowId={}, bookId={}",
                    record.getId(), record.getBookId());
        }
    }

    // ==== 数据维护（真删业务数据，仅超管；与演示数据清理的区别：不限 is_demo 标记） ====

    /**
     * 删除单条借阅记录（真删，不限演示标记）。
     * 顺序不可换：锁行 → 删罚款（外键引用 borrows）→ 在借态回增库存 → 删记录；任一步失败整体回滚。
     */
    @Transactional
    public void removeBorrow(Long id) {
        requireSuperAdmin();
        if (id == null) {
            throw new BusinessException(400, "借阅记录 ID 不能为空");
        }
        // 先锁借阅行，避免与并发归还/取书交错导致库存重复回增
        Borrow record = borrowMapper.selectByIdForUpdate(id);
        if (record == null) {
            throw new BusinessException(404, "借阅记录不存在");
        }
        borrowMapper.deleteFinesByBorrowIds(List.of(id));
        if (isOnHand(record.getStatus())) {
            int rows = bookMapper.increaseAvailable(record.getBookId(), 1);
            if (rows == 0) {
                throw new BusinessException(409, "库存恢复失败（可能已达馆藏上限），请核对库存后重试");
            }
        }
        int deleted = borrowMapper.deleteById(id);
        if (deleted == 0) {
            compensateStock(record);
            throw new BusinessException(409, "该记录已被删除，请刷新后重试");
        }
    }

    /**
     * 清空全部借阅记录（真删，含在借，罚款同步删除）。
     * 先锁全部借阅行（与并发借阅/归还串行化），逐条恢复库存后删罚款、删记录；
     * 全部在一个事务里，中途失败整体回滚不留半清空状态。
     */
    @Transactional
    public Map<String, Integer> clearBorrows() {
        requireSuperAdmin();
        List<Borrow> all = borrowMapper.selectAllForMaintain();
        int restored = 0;
        List<Long> ids = new ArrayList<>(all.size());
        for (Borrow b : all) {
            ids.add(b.getId());
            if (isOnHand(b.getStatus())) {
                int rows = bookMapper.increaseAvailable(b.getBookId(), 1);
                if (rows == 0) {
                    // 库存异常直接整体回滚：清空要求全有或全无，避免留下不一致的中间态
                    throw new BusinessException(409, "清空失败：借阅记录 " + b.getId()
                            + " 对应图书库存恢复异常（可借数已达馆藏上限），请先核对库存");
                }
                restored++;
            }
        }
        int removedFines = ids.isEmpty() ? 0 : borrowMapper.deleteFinesByBorrowIds(ids);
        int removedBorrows = 0;
        for (Long id : ids) {
            removedBorrows += borrowMapper.deleteById(id);
        }
        Map<String, Integer> result = new LinkedHashMap<>();
        result.put("removedBorrows", removedBorrows);
        result.put("removedFines", removedFines);
        result.put("restoredStock", restored);
        return result;
    }

    /**
     * 分配演示借阅码：复用业务链路的按天序列（biz_sequence），保证单号格式与真实数据一致且唯一。
     */
    private String allocateBorrowNo() {
        String day = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String seqKey = "borrow:" + day;
        if (borrowMapper.bumpSequence(seqKey) == 0) {
            try {
                borrowMapper.createSequence(seqKey);
            } catch (DuplicateKeyException e) {
                // 并发首单：其他事务已创建当天序列行，回到 UPDATE 自增路径
                if (borrowMapper.bumpSequence(seqKey) == 0) {
                    throw new BusinessException(409, "借阅码分配冲突，请重试");
                }
            }
        }
        Long seq = borrowMapper.lastSequence();
        return "BR" + day + String.format("%04d", seq == null ? 1L : seq);
    }
}
