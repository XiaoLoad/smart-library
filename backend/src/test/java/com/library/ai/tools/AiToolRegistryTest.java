package com.library.ai.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 写工具注册表的单测：影响面大工具清单必须是写工具清单的子集——登记在外的工具名
 * 进不了写入口，放进去只会让人误以为它受门禁保护。
 */
class AiToolRegistryTest {

    @Test
    @DisplayName("影响面大工具（追踪用）都是登记在册的写工具")
    void alwaysConfirmToolsAreWriteTools() {
        assertThat(AiToolRegistry.WRITE_TOOLS).containsAll(AiToolRegistry.ALWAYS_CONFIRM_TOOLS);
    }

    @Test
    @DisplayName("影响面大清单只含批量催还与批量柜台办理；单笔柜台办理与读者侧写操作不在此列")
    void alwaysRequiresConfirmCoversHighImpactToolsOnly() {
        assertThat(AiToolRegistry.alwaysRequiresConfirm("adminUrgeOverdue")).isTrue();
        assertThat(AiToolRegistry.alwaysRequiresConfirm("adminCounterProcessBatch")).isTrue();
        assertThat(AiToolRegistry.alwaysRequiresConfirm("adminCounterProcess")).isFalse();
        assertThat(AiToolRegistry.alwaysRequiresConfirm("applyBorrow")).isFalse();
        assertThat(AiToolRegistry.alwaysRequiresConfirm(null)).isFalse();
        assertThat(AiToolRegistry.alwaysRequiresConfirm("queryBooks")).isFalse();
    }

    @Test
    @DisplayName("保存书单登记为写工具：走授权门禁；调整书单只改草稿不登记写工具")
    void saveBookListDraftRequiresConfirmAndAdjustDoesNot() {
        assertThat(AiToolRegistry.requiresConfirm("saveBookListDraft")).isTrue();
        assertThat(AiToolRegistry.alwaysRequiresConfirm("saveBookListDraft")).isFalse();
        assertThat(AiToolRegistry.requiresConfirm("adjustBookListDraft")).isFalse();
        assertThat(AiToolRegistry.requiresConfirm("generateBookList")).isFalse();
    }

    @Test
    @DisplayName("已保存书单写工具全部登记为写工具；书单查询工具不登记")
    void savedBookListToolsRegistration() {
        assertThat(AiToolRegistry.WRITE_TOOLS).contains(
                "updateBookListInfo", "updateBookListStage", "addBookListItems",
                "updateBookListItem", "removeBookListItem", "deleteBookList");
        assertThat(AiToolRegistry.requiresConfirm("updateBookListInfo")).isTrue();
        assertThat(AiToolRegistry.requiresConfirm("updateBookListStage")).isTrue();
        assertThat(AiToolRegistry.requiresConfirm("addBookListItems")).isTrue();
        assertThat(AiToolRegistry.requiresConfirm("updateBookListItem")).isTrue();
        assertThat(AiToolRegistry.requiresConfirm("removeBookListItem")).isTrue();
        assertThat(AiToolRegistry.requiresConfirm("deleteBookList")).isTrue();
        assertThat(AiToolRegistry.requiresConfirm("listMyBookLists")).isFalse();
        assertThat(AiToolRegistry.requiresConfirm("getMyBookListDetail")).isFalse();
    }
}
