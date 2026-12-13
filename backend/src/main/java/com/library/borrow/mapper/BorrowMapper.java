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
}
