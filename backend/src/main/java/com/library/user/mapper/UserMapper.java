package com.library.user.mapper;

import com.library.user.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 用户 Mapper
 */
@Mapper
public interface UserMapper {

    User selectById(@Param("id") Long id);

    /**
     * 对用户行加排他锁（SELECT ... FOR UPDATE）。
     * 借阅申请用它串行化同一用户的额度计数与同书查重，防止并发穿透。
     *
     * @return 用户 ID；用户不存在时为 null
     */
    Long lockById(@Param("id") Long id);

    User selectByUsername(@Param("username") String username);

    List<User> selectList(@Param("keyword") String keyword);

    List<User> selectAll();

    void updatePassword(@Param("id") Long id, @Param("password") String password);

    /**
     * 自增 token 版本：改密后旧 JWT 立即失效（JwtInterceptor 比对 tv claim）。
     */
    void incrementTokenVersion(@Param("id") Long id);

    void insert(User user);

    void update(User user);
}
