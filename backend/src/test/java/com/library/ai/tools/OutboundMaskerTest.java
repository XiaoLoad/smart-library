package com.library.ai.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 出站编号掩码单测：保留末 4 位，短值整体打码，空值不动 */
class OutboundMaskerTest {

    @Test
    @DisplayName("学号：只保留末 4 位")
    void keepsLastFour() {
        assertThat(OutboundMasker.maskTail("2023010101")).isEqualTo("******0101");
    }

    @Test
    @DisplayName("登录账号：末 4 位之外的字符逐位打码")
    void masksEachLeadingChar() {
        assertThat(OutboundMasker.maskTail("teacher01")).isEqualTo("*****er01");
    }

    @Test
    @DisplayName("长度不超过 4 位：整体打码，不因值短而原样放行")
    void shortValueFullyMasked() {
        assertThat(OutboundMasker.maskTail("ab")).isEqualTo("**");
        assertThat(OutboundMasker.maskTail("1234")).isEqualTo("****");
    }

    @Test
    @DisplayName("恰好 5 位：只留最后 1 位明文")
    void boundaryLength() {
        assertThat(OutboundMasker.maskTail("12345")).isEqualTo("*2345");
    }

    @Test
    @DisplayName("空值原样返回：不把 null 变成星号串，也不吞掉空串")
    void blankPassThrough() {
        assertThat(OutboundMasker.maskTail(null)).isNull();
        assertThat(OutboundMasker.maskTail("")).isEmpty();
        assertThat(OutboundMasker.maskTail("   ")).isEqualTo("   ");
    }
}
