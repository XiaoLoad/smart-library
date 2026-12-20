package com.library.book.mapper;

import com.library.book.entity.Book;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

@Mapper
public interface BookMapper {

    /** 读者可见的图书列表（恒为在架 status=1） */
    List<Book> selectList(@Param("keyword") String keyword, @Param("categoryIds") List<Long> categoryIds);

    /**
     * 管理端图书列表：可按上架状态过滤，能看到已下架图书（否则下架后无法重新上架）。
     *
     * @param status 1=仅在架 0=仅下架 null=全部
     */
    List<Book> selectForAdmin(@Param("keyword") String keyword, @Param("categoryIds") List<Long> categoryIds,
                              @Param("status") Integer status);

    Book selectById(@Param("id") Long id);

    Book selectByIsbn(@Param("isbn") String isbn);

    /** 按 ID 批量查询（含已下架图书，供书单等需要保留历史条目的场景展示） */
    List<Book> selectByIds(@Param("ids") List<Long> ids);

    /**
     * 按书名模糊匹配在架图书（仅 status=1）。
     * 用于 AI 借阅按书名定位书目：命中多本时由调用方返回候选让用户消歧，不自行选取。
     */
    List<Book> selectByTitleLike(@Param("title") String title);

    void insert(Book book);

    void update(Book book);

    /** 更新上架状态（1上架 0下架），供管理端上下架使用 */
    void updateStatus(@Param("id") Long id, @Param("status") Integer status);

    /** 原子扣减库存，仅当图书在架（status=1）且 available_count >= count 时生效；返回影响行数（0 表示库存不足或已下架） */
    int decreaseAvailable(@Param("id") Long id, @Param("count") int count);

    /**
     * 原子回增库存，仅当 available_count + count <= total_count 时生效。
     * 返回影响行数（0 表示已到馆藏上限，通常意味着数据异常，调用方记录告警）。
     */
    int increaseAvailable(@Param("id") Long id, @Param("count") int count);

    /** 统计指定分类集合下的图书数量（用于删除分类前校验） */
    int countByCategoryIds(@Param("categoryIds") List<Long> categoryIds);

    /**
     * 按分类分组统计图书数量。
     * 返回每行 Map：{ categoryId: 分类ID, cnt: 图书数量 }（仅含有图书的分类）
     */
    List<Map<String, Object>> countGroupByCategory();
}
