package com.library.borrow.mapper;

import com.library.borrow.entity.Borrow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface BorrowMapper {

    List<Borrow> selectList(@Param("userId") Long userId,
                            @Param("isAdmin") boolean isAdmin,
                            @Param("status") Integer status,
                            @Param("search") String search);

    Borrow selectById(@Param("id") Long id);

    /**
     * 数据维护：按 id 查询并加行锁（SELECT ... FOR UPDATE），
     * 供删除/清理演示或业务记录前使用，避免与并发归还/取书交错造成库存重复回增。
     */
    Borrow selectByIdForUpdate(@Param("id") Long id);

    Borrow selectByBorrowNo(@Param("borrowNo") String borrowNo);

    int countByUserAndStatuses(@Param("userId") Long userId, @Param("statuses") List<Integer> statuses);

    /**
     * 统计某本书当前尚未归还的在借记录数（0待取书 1借阅中 3已逾期 5待确认归还）。
     * 图书下架前据此校验：仍有书在读者手上时不允许下架。
     */
    int countActiveByBook(@Param("bookId") Long bookId);

    /**
     * 借阅码序列自增（行级排他锁，直接 UPDATE 避免锁升级死锁）。
     *
     * @return 影响行数；0 表示当天序列行尚未创建，调用方需先 createSequence
     */
    int bumpSequence(@Param("bizKey") String bizKey);

    /** 创建当天借阅码序列行，初始值 1（LAST_INSERT_ID 同步写入会话值） */
    void createSequence(@Param("bizKey") String bizKey);

    /** 取当前连接最后一次分配的序列号 */
    Long lastSequence();

    void insert(Borrow borrow);

    void updateStatusAndTimes(Borrow borrow);

    /**
     * 取消待取书（定时任务的超期取消、读者与管理员的主动取消共用）：仅当记录仍为待取书时生效。
     *
     * @return 影响行数；0 表示已被取书/取消，调用方不得再恢复库存
     */
    int cancelPendingPickup(@Param("id") Long id, @Param("remark") String remark);

    /**
     * 归还（管理员直接归还 / 确认归还申请）：仅当记录仍处于可归还状态时生效。
     *
     * @return 影响行数；0 表示已被其他请求处理
     */
    int updateReturn(@Param("id") Long id, @Param("returnTime") LocalDateTime returnTime,
                     @Param("status") Integer status, @Param("remark") String remark,
                     @Param("confirmAdminId") Long confirmAdminId);

    /**
     * 用户发起归还申请：仅借阅中/已逾期可迁移到待确认归还。
     *
     * @return 影响行数；0 表示状态已变化
     */
    int updateReturnRequest(@Param("id") Long id, @Param("returnRequestTime") LocalDateTime returnRequestTime,
                            @Param("remark") String remark);

    /**
     * 驳回归还申请：仅待确认归还可驳回。
     *
     * @return 影响行数；0 表示状态已变化
     */
    int updateReturnReject(@Param("id") Long id, @Param("status") Integer status, @Param("remark") String remark);

    List<Borrow> selectOverduePending(@Param("userId") Long userId);

    Borrow selectActiveByUserAndBook(@Param("userId") Long userId, @Param("bookId") Long bookId);

    /**
     * 续借：以 renew_count 作为乐观锁版本，避免并发重复续借。
     *
     * @return 影响行数；0 表示状态或续借次数已变化
     */
    int updateRenew(@Param("id") Long id, @Param("dueTime") LocalDateTime dueTime,
                    @Param("renewCount") Integer renewCount,
                    @Param("expectedRenewCount") Integer expectedRenewCount);

    /**
     * 取书确认：仅待取书状态可迁移。
     *
     * @return 影响行数；0 表示已被其他请求取书/取消
     */
    int updatePickup(@Param("id") Long id, @Param("status") Integer status,
                     @Param("borrowTime") LocalDateTime borrowTime,
                     @Param("dueTime") LocalDateTime dueTime, @Param("remark") String remark,
                     @Param("pickupAdminId") Long pickupAdminId);

    List<Borrow> selectDueOn(@Param("status") Integer status,
                             @Param("start") LocalDateTime start,
                             @Param("end") LocalDateTime end);

    /**
     * 待取书超期批量取消（定时任务）：返回被更新的记录，供逐条恢复库存。
     * 条件更新而非全表加载到 Java 后过滤，数据量增长时开销稳定。
     */
    List<Borrow> cancelExpiredPickups();

    /** 借阅中超期批量标记逾期（定时任务）：返回受影响行数 */
    int markOverdueBorrows();

    /**
     * 演示数据清理：按 id 删除演示借阅记录，仅 is_demo=1 可删。
     *
     * @return 影响行数；0 表示不存在或非演示记录
     */
    int deleteDemoById(@Param("id") Long id);

    /** 演示数据清理：列出全部演示借阅记录（供逐条恢复库存后删除） */
    List<Borrow> selectDemoList();

    /** 演示数据清理：列出全部演示借阅记录并加行锁（SELECT ... FOR UPDATE） */
    List<Borrow> selectDemoListForUpdate();

    /** 演示数据清理：删除全部未缴的演示罚款（按关联借阅单号定位） */
    int deleteDemoFines(@Param("borrowNos") List<String> borrowNos);

    /**
     * 数据维护：删除借阅记录关联的罚款（未缴与已缴一并），供删除借阅记录前调用，
     * fines.borrow_record_id 外键引用 borrows，必须先删罚款才能删记录。
     *
     * @return 影响行数
     */
    int deleteFinesByBorrowIds(@Param("borrowIds") List<Long> borrowIds);

    /**
     * 数据维护：按 id 物理删除借阅记录（无 is_demo 条件，仅超管数据维护接口使用）。
     *
     * @return 影响行数；0 表示记录不存在
     */
    int deleteById(@Param("id") Long id);

    /** 数据维护：列出全部借阅记录并加行锁（供清空时逐条恢复库存后删除） */
    List<Borrow> selectAllForMaintain();
}
