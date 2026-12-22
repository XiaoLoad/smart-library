package com.library.booklist.mapper;

import com.library.booklist.entity.BookListDraft;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 书单草稿 Mapper：只操作 booklist_drafts 表。
 * <p>
 * 写操作全部使用带前置状态/版本的条件更新，影响行数为 0 由 Service 区分 404 与 409。
 */
@Mapper
public interface BookListDraftMapper {

    BookListDraft selectById(@Param("id") Long id);

    BookListDraft selectByIdAndUser(@Param("id") Long id, @Param("userId") Long userId);

    /** 查询本人指定状态的最新一份草稿（按更新时间倒序） */
    BookListDraft selectLatestByUserAndStatus(@Param("userId") Long userId, @Param("status") int status);

    void insert(BookListDraft draft);

    /** 条件更新内容并递增版本：仅草稿且版本匹配时生效 */
    int updatePayload(@Param("id") Long id, @Param("userId") Long userId,
                      @Param("expectedRevision") int expectedRevision, @Param("payload") String payload);

    /** 条件标记已保存：仅草稿状态可转为已保存 */
    int markSaved(@Param("id") Long id, @Param("userId") Long userId, @Param("listId") Long listId);

    /** 条件作废草稿：仅草稿状态可作废，已保存/已作废不受影响 */
    int markSuperseded(@Param("id") Long id, @Param("userId") Long userId);

    /** 清理过期且未保存的草稿 */
    int deleteStale(@Param("cutoff") LocalDateTime cutoff);
}
