package com.library.ai.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 写工具注册表的单测：保留确认的清单必须是写工具清单的子集——登记在外的工具名
 * 进不了写入口，放进去只会让人误以为它受门禁保护。
 */
class AiToolRegistryTest {

    @Test
    @DisplayName("任何档位都保留确认的工具都是登记在册的写工具")
    void alwaysConfirmToolsAreWriteTools() {
        assertThat(AiToolRegistry.WRITE_TOOLS).containsAll(AiToolRegistry.ALWAYS_CONFIRM_TOOLS);
    }

    @Test
    @DisplayName("批量催还与批量柜台办理保留确认；单笔柜台办理与读者侧写操作不在此列")
    void alwaysRequiresConfirmCoversHighImpactToolsOnly() {
        assertThat(AiToolRegistry.alwaysRequiresConfirm("adminUrgeOverdue")).isTrue();
        assertThat(AiToolRegistry.alwaysRequiresConfirm("adminCounterProcessBatch")).isTrue();
        assertThat(AiToolRegistry.alwaysRequiresConfirm("adminCounterProcess")).isFalse();
        assertThat(AiToolRegistry.alwaysRequiresConfirm("applyBorrow")).isFalse();
        assertThat(AiToolRegistry.alwaysRequiresConfirm(null)).isFalse();
        assertThat(AiToolRegistry.alwaysRequiresConfirm("queryBooks")).isFalse();
    }
}
