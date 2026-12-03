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

    Integer selectMaxSeqOfDay(@Param("prefix") String prefix);

    void insert(Borrow borrow);

    void updateStatusAndTimes(Borrow borrow);

    void updateStatus(@Param("id") Long id, @Param("status") Integer status, @Param("remark") String remark);

    void updateReturn(@Param("id") Long id, @Param("returnTime") LocalDateTime returnTime,
                      @Param("status") Integer status, @Param("remark") String remark,
                      @Param("confirmAdminId") Long confirmAdminId);

    void updateReturnRequest(@Param("id") Long id, @Param("returnRequestTime") LocalDateTime returnRequestTime,
                             @Param("remark") String remark);

    void updateReturnReject(@Param("id") Long id, @Param("status") Integer status, @Param("remark") String remark);

    List<Borrow> selectOverduePending(@Param("userId") Long userId);

    Borrow selectActiveByUserAndBook(@Param("userId") Long userId, @Param("bookId") Long bookId);

    void updateRenew(@Param("id") Long id, @Param("dueTime") LocalDateTime dueTime,
                     @Param("renewCount") Integer renewCount);

    void updatePickup(@Param("id") Long id, @Param("status") Integer status,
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
