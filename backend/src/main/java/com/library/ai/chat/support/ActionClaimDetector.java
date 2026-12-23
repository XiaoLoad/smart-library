package com.library.ai.chat.support;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 识别回复中「声称已发起授权 / 已生成授权卡 / 已办理」的承诺性表述。
 * <p>
 * 用于输出前校验：确认档下本轮未调用任何写工具、也未发出授权卡时，这类表述属于
 * 模型漏调写工具（Tool-Skip）造成的虚假承诺，不能直接展示/落库。
 * 只匹配明确的授权卡或第一人称办理承诺，避免误伤正常问答（如「需要我办理吗？」）。
 */
public final class ActionClaimDetector {

    private static final List<Pattern> AUTHORIZATION_CLAIMS = List.of(
            // “请在授权卡上确认办理”“请在下方的授权卡上确认”
            Pattern.compile("请[^。\\n]{0,12}授权卡[^。\\n]{0,10}确认"),
            // “授权卡上确认”“授权卡点击确认”等直接指向卡片的确认要求
            Pattern.compile("授权卡(?:上|中|内|里)?的?(?:点击)?确认"),
            // “已发起取书确认”“已重新发起办理”“已发起授权”
            Pattern.compile("已(?:经)?(?:重新)?发起[^。\\n]{0,14}(?:确认|办理|授权|取书|归还|取消|催还)"),
            // “已生成/已推送授权卡/授权请求”
            Pattern.compile("已(?:经)?(?:生成|创建|推送|发出|弹出)[^。\\n]{0,8}(?:授权卡|授权请求)"),
            // “授权卡/授权请求/卡片已生成/已发出/已弹出”
            Pattern.compile("(?:授权卡|授权请求|卡片)已(?:经)?(?:生成|创建|发出|发起|推送|弹出)"),
            // “请在卡片上确认”“请确认后我再继续下一本”
            Pattern.compile("请(?:在)?(?:卡片|授权卡)[^。\\n]{0,8}确认"),
            Pattern.compile("请[^。\\n]{0,6}确认后[^。\\n]{0,8}(?:继续|办理|执行)"),
            // 无“授权卡”字样的第一人称完成承诺
            Pattern.compile("已(?:经)?(?:为|替|帮)[^。\\n]{0,16}(?:办理|取消|归还|取书|催还)[^。\\n]{0,8}(?:成功|完成)"),
            Pattern.compile("已(?:经)?成功办理[^。\\n]{0,10}(?:取书|归还|取消|续借|办理)")
    );

    private ActionClaimDetector() {
    }

    public static boolean looksLikeAuthorizationClaim(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (Pattern pattern : AUTHORIZATION_CLAIMS) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}
