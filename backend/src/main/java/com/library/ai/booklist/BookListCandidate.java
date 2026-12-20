package com.library.ai.booklist;

import com.library.ai.dto.BookListDraftItemVo;

/**
 * AI 书单候选图书（只由馆藏在架图书构建，展示字段全部来自数据库）。
 *
 * @param bookId       馆藏图书 ID
 * @param title        书名
 * @param author       作者
 * @param coverUrl     封面
 * @param isbn         ISBN
 * @param location     馆藏位置
 * @param availableCount 当前可借册数
 * @param totalCount   馆藏总册数
 * @param status       图书状态（1 在架）
 * @param description  简介（给模型做主题判断，不直接下发前端）
 * @param reason       候选召回理由
 * @param alreadyRead  读者是否已读过（历史借阅已归还）
 */
public record BookListCandidate(Long bookId, String title, String author, String coverUrl, String isbn,
                                String location, Integer availableCount, Integer totalCount, Integer status,
                                String description, String reason, boolean alreadyRead) {

    /** 转成前端预览条目；理由由调用方给出（模型理由或兜底理由） */
    public BookListDraftItemVo toItemVo(String itemReason) {
        BookListDraftItemVo vo = new BookListDraftItemVo();
        vo.setBookId(bookId);
        vo.setTitle(title);
        vo.setAuthor(author);
        vo.setCoverUrl(coverUrl);
        vo.setIsbn(isbn);
        vo.setLocation(location);
        vo.setAvailableCount(availableCount);
        vo.setTotalCount(totalCount);
        vo.setBookStatus(status);
        vo.setReason(itemReason == null || itemReason.isBlank() ? reason : itemReason);
        vo.setAlreadyRead(alreadyRead);
        return vo;
    }
}
