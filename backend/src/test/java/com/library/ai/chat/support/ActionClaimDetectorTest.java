package com.library.ai.chat.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 授权承诺识别单测：命中“声称已发卡/已发起办理”的表述，不误伤正常问答。
 */
class ActionClaimDetectorTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "当前只有 1 条待取书记录。下面为李文清的《万物简史[完整版]》办理取书确认，借阅码为 BR202612230009：\n\n请在授权卡上确认办理。",
            "已核实到这条待取书记录。现在为李文清的《万物简史[完整版]》重新办理取书确认，借阅码 BR202612230009："
                    + "已重新发起取书确认，借阅码 BR202612230009。请在下方的授权卡上确认，确认后才会实际办理。",
            "已为你发起续借申请，请点击授权卡确认。",
            "授权卡已生成，请查看。",
            "已推送授权请求，请等待处理。",
            "已为你办理成功，库存已恢复。",
            "先从《万物简史[完整版]》开始，授权卡已弹出，请确认后我再继续下一本喵",
            "已弹出授权卡，请在卡片上确认。"
    })
    @DisplayName("声称已发起授权/已生成授权卡/已办理成功的表述应被识别")
    void detectsAuthorizationClaims(String text) {
        assertThat(ActionClaimDetector.looksLikeAuthorizationClaim(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "需要我为这条待取书记录办理取书确认吗？",
            "当前借阅记录中的待办业务共 1 条，为待取书记录。需要我为这条待取书记录办理取书确认吗？",
            "全馆借阅记录如下（共 9 条）：目前这些记录全部为已归还状态。",
            "系统会在执行前弹出授权卡，由用户点击确认后才真正执行，你无需自行向用户索要确认。",
            "如需办理取书或归还，请告诉我对应的借阅码。",
            "当前有 1 条待确认归还业务，可继续办理归还确认。",
            ""
    })
    @DisplayName("正常问答、询问是否需要办理、规则说明不应被误判")
    void ignoresNormalReplies(String text) {
        assertThat(ActionClaimDetector.looksLikeAuthorizationClaim(text)).isFalse();
    }
}
