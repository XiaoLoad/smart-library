package com.library.borrow.mapper;

import com.library.borrow.entity.Fine;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface FineMapper {
    List<Fine> selectList(@Param("userId") Long userId, @Param("isAdmin") boolean isAdmin);
    Fine selectById(@Param("id") Long id);
    void insert(Fine fine);

    /**
     * 缴纳罚款：仅未缴状态可迁移，防止并发重复缴费。
     *
     * @return 影响行数；0 表示已缴纳或状态已变化
     */
    int updatePaid(@Param("id") Long id, @Param("paidTime") LocalDateTime paidTime,
                   @Param("status") Integer status, @Param("expectedStatus") Integer expectedStatus);
}
