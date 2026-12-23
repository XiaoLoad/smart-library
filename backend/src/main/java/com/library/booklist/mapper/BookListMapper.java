package com.library.booklist.mapper;

import com.library.booklist.entity.BookList;
import com.library.booklist.entity.BookListItem;
import com.library.booklist.entity.BookListStage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 书单模块 Mapper：只操作 booklists / booklist_stages / booklist_items 三张表。
 * <p>
 * 跨模块取图书与借阅数据一律走 BookService / BorrowService，不在此做跨表 JOIN。
 */
@Mapper
public interface BookListMapper {

    List<BookList> selectByUserId(@Param("userId") Long userId);

    BookList selectById(@Param("id") Long id);

    int countByUserId(@Param("userId") Long userId);

    void insert(BookList bookList);

    int updateInfo(BookList bookList);

    int touchUpdateTime(@Param("id") Long id);

    int deleteByIdAndUser(@Param("id") Long id, @Param("userId") Long userId);

    List<BookListStage> selectStagesByListIds(@Param("listIds") List<Long> listIds);

    List<BookListStage> selectStagesByListId(@Param("listId") Long listId);

    BookListStage selectStageById(@Param("id") Long id);

    void insertStage(BookListStage stage);

    int updateStage(BookListStage stage);

    List<BookListItem> selectItemsByListIds(@Param("listIds") List<Long> listIds);

    List<BookListItem> selectItemsByListId(@Param("listId") Long listId);

    BookListItem selectItemById(@Param("id") Long id);

    /** 幂等插入：唯一键冲突时返回 0，不抛异常 */
    int insertItemIgnore(BookListItem item);

    int updateItemStageAndOrder(@Param("id") Long id, @Param("booklistId") Long booklistId,
                                @Param("stageId") Long stageId, @Param("sortOrder") int sortOrder);

    int updateItemReason(@Param("id") Long id, @Param("booklistId") Long booklistId,
                         @Param("reason") String reason);

    int deleteItem(@Param("id") Long id, @Param("booklistId") Long booklistId);

    int countByListId(@Param("listId") Long listId);
}
