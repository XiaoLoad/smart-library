package com.library.ai.chat.support;

import com.library.ai.chat.support.AnswerLayout.Card;
import com.library.ai.chat.support.AnswerLayout.PartSanitizer;
import com.library.ai.chat.support.AnswerLayout.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 回答版面计算单测：卡片排在什么位置、正文怎么切段拼回，并换算卡片在最终正文里的偏移。
 * <p>
 * 用例对应四条规则——模型写了引用标记 [卡片 cN] 的排在标记处；整轮一个标记都没写的，全部退回调用工具时的位置；
 * 模型点了名别的卡片却没点它的不出卡片；授权卡没被点名时排到末尾。位置都做句末吸附，卡片不把句子切开。
 * 最后四组用真实对话的原文回放：模型没写标记、写了标记、只点名了其中几张、带授权卡，直接看版面是不是要的效果。
 * 前端 utils/messageSegments.js 的流式版只认引用标记，标记写法与吸附规则与此一致。
 */
class AnswerLayoutTest {

    /** 不做任何改动的消毒函数：只观察切段与拼接 */
    private static final PartSanitizer KEEP = (part, leading) -> part.trim();

    private static Card card(String id, int anchor) {
        return new Card(id, anchor);
    }

    /** 模型没点名就不出卡片的卡片（会出卡片的查询结果都是这样，见 AiService） */
    private static Card strict(String id, int anchor) {
        return new Card(id, anchor, false);
    }

    private static Result build(String raw, List<Card> cards) {
        return AnswerLayout.build(raw, cards, KEEP);
    }

    /* ---------- 引用标记：模型决定卡片位置 ---------- */

    @Test
    @DisplayName("标记单独占一行：卡片排在这一行，标记从正文里去掉")
    void markerOnItsOwnLine() {
        Result r = build("历史类图书如下：\n[卡片 c1]\n以上都可以借。", List.of(card("c1", 0)));

        assertThat(r.content()).isEqualTo("历史类图书如下：\n\n以上都可以借。");
        assertThat(r.anchors()).containsExactly(8);
        assertThat(r.referenced()).containsExactly(true);
        assertThat(r.order()).containsExactly(0);
    }

    @Test
    @DisplayName("标记写在句子中间：卡片吸附到这句句末，句子保持完整")
    void markerMidSentenceMovesToSentenceEnd() {
        Result r = build("为你找到[卡片 c1]以下图书：推荐理由略。", List.of(card("c1", 0)));

        assertThat(r.content()).isEqualTo("为你找到以下图书：\n\n推荐理由略。");
        assertThat(r.anchors()).containsExactly(9);
    }

    @Test
    @DisplayName("流式期间判断「模型是否点名要展示某张卡片」：只认编号对得上的完整标记")
    void referencesDetectsMarkerForCard() {
        assertThat(AnswerLayout.references("馆藏分类如下：\n[卡片 c1]", "c1")).isTrue();
        assertThat(AnswerLayout.references("…【卡片：C1】…", "c1")).isTrue();
        // 编号对不上、标记没写完、卡片没有编号，都不算
        assertThat(AnswerLayout.references("…[卡片 c12]…", "c1")).isFalse();
        assertThat(AnswerLayout.references("…[卡片 c", "c1")).isFalse();
        assertThat(AnswerLayout.references("…[卡片 c1]", null)).isFalse();
    }

    @Test
    @DisplayName("引用优先于调用时机：工具虽在正文之前调用，卡片排在写标记的地方")
    void referenceWinsOverCallPosition() {
        Result r = build("先查一下。[卡片 c2]结果如下。", List.of(card("c2", 0)));

        assertThat(r.content()).isEqualTo("先查一下。\n\n结果如下。");
        assertThat(r.anchors()).containsExactly(5);
    }

    @Test
    @DisplayName("整轮没写标记：模型没按约定写，卡片退回调用工具时的位置，同样吸附到句末")
    void unreferencedCardFallsBackToCallPosition() {
        Result r = build("先为您按历史类分类检索馆藏图书。历史类图书如下", List.of(card("c1", 5)));

        assertThat(r.content()).isEqualTo("先为您按历史类分类检索馆藏图书。\n\n历史类图书如下");
        assertThat(r.anchors()).containsExactly(16);
        assertThat(r.referenced()).containsExactly(false);
    }

    /* ---------- 出哪些卡片：按整轮判断 ---------- */

    @Test
    @DisplayName("模型点了名别的卡片，却没点它的：不出卡片，版面里没有它的位置")
    void unreferencedCardIsDroppedWhenModelPlacesOthers() {
        // 三次查询都在动笔之前做完：都按调用时机排的话，三张卡会全堆在开头
        Result r = build("中国历史类图书如下：\n[卡片 c3]\n以上均可借。",
                List.of(strict("c1", 0), strict("c2", 0), strict("c3", 0)));

        assertThat(r.content()).isEqualTo("中国历史类图书如下：\n\n以上均可借。");
        assertThat(r.anchors()).containsExactly(-1, -1, 10);
        assertThat(r.referenced()).containsExactly(false, false, true);
        assertThat(r.order()).containsExactly(2);
    }

    @Test
    @DisplayName("整轮一个标记都没写：全部按调用时机兜底，一张不少")
    void noMarkerAtAllKeepsEveryCard() {
        // 两次查询都在「为您查到：」之后完成
        Result r = build("为您查到：\n以上均可借。", List.of(strict("c1", 5), strict("c2", 5)));

        assertThat(r.content()).isEqualTo("为您查到：\n\n以上均可借。");
        assertThat(r.anchors()).containsExactly(5, 5);
        assertThat(r.order()).containsExactly(0, 1);
    }

    @Test
    @DisplayName("标记编号对不上任何卡片：等于没点名，同样全部兜底")
    void markerWithUnknownIdCountsAsNoMarker() {
        Result r = build("为您查到：\n[卡片 c9]\n以上均可借。", List.of(strict("c1", 0)));

        assertThat(r.content()).isEqualTo("为您查到：\n\n以上均可借。");
        assertThat(r.anchors()).containsExactly(0);
        assertThat(r.referenced()).containsExactly(false);
    }

    @Test
    @DisplayName("兜底的卡片（分类卡）不受影响：模型没点它，仍按调用时机出卡片")
    void fallbackCardStaysWithoutMarker() {
        // 分类卡 c1 在动笔前查询，图书卡 c2 被点名
        Result r = build("分类如下：\n[卡片 c2]\n以上均可借。", List.of(card("c1", 0), strict("c2", 0)));

        assertThat(r.content()).isEqualTo("分类如下：\n\n以上均可借。");
        assertThat(r.anchors()).containsExactly(0, 5);
        assertThat(r.order()).containsExactly(0, 1);
    }

    @Test
    @DisplayName("不出的卡片原位置不切段：正文不会在它原来的调用位置多出空行")
    void droppedCardDoesNotSplitText() {
        // c1 在「甲。」之后调用，但模型只点了 c2
        Result r = build("[卡片 c2]甲。乙。", List.of(strict("c1", "[卡片 c2]甲。".length()), strict("c2", 0)));

        assertThat(r.content()).isEqualTo("甲。乙。");
        assertThat(r.anchors()).containsExactly(-1, 0);
        assertThat(r.order()).containsExactly(1);
    }

    /* ---------- 授权卡：用户必须看到，没被点名也不隐藏 ---------- */

    @Test
    @DisplayName("授权卡没被点名：不隐藏，排到回答末尾；同样没被点名的数据卡照常不出")
    void authCardWithoutMarkerGoesLast() {
        Result r = build("借阅记录如下：\n[卡片 c1]\n\n已为您发起催还，请确认。",
                List.of(strict("c1", 0), strict("c2", 0), Card.trailing("c3")));

        assertThat(r.content()).isEqualTo("借阅记录如下：\n\n已为您发起催还，请确认。");
        assertThat(r.anchors()).containsExactly(7, -1, r.content().length());
        assertThat(r.referenced()).containsExactly(true, false, false);
        assertThat(r.order()).containsExactly(0, 2);
    }

    @Test
    @DisplayName("授权卡被点名：排在标记处")
    void authCardWithMarkerStaysAtLeadIn() {
        Result r = build("已为您发起借阅申请：\n[卡片 c1]\n授权卡已弹出，请确认。", List.of(Card.trailing("c1")));

        assertThat(r.content()).isEqualTo("已为您发起借阅申请：\n\n授权卡已弹出，请确认。");
        assertThat(r.anchors()).containsExactly(10);
        assertThat(r.referenced()).containsExactly(true);
    }

    @Test
    @DisplayName("多张授权卡都没被点名：按发出的先后排在末尾")
    void unreferencedAuthCardsKeepIssueOrder() {
        Result r = build("三本书的归还申请都已发起，请逐张确认。", List.of(Card.trailing("c1"), Card.trailing("c2")));

        assertThat(r.anchors()).containsExactly(r.content().length(), r.content().length());
        assertThat(r.order()).containsExactly(0, 1);
    }

    @Test
    @DisplayName("编号对不上的标记与重复的标记一并去掉，只有首次出现的算数")
    void unknownAndDuplicateMarkersAreRemoved() {
        Result r = build("甲。[卡片 c9]乙。[卡片 c1]丙。[卡片 c1]丁。", List.of(card("c1", 0)));

        assertThat(r.content()).isEqualTo("甲。乙。\n\n丙。丁。");
        assertThat(r.anchors()).containsExactly(4);
        assertThat(r.referenced()).containsExactly(true);
    }

    @Test
    @DisplayName("标记写法容错：全角括号、冒号、省略 c")
    void markerVariantsAccepted() {
        Result r = build("甲。【卡片：c2】乙。[卡片 2]丙", List.of(card("c2", 0)));

        assertThat(r.content()).isEqualTo("甲。\n\n乙。丙");
        assertThat(r.anchors()).containsExactly(2);
    }

    @Test
    @DisplayName("标记写在相邻两行：按模型写下的先后展示，即使与调用顺序相反")
    void adjacentMarkersKeepWrittenOrder() {
        Result r = build("两组数据如下：\n[卡片 c2]\n[卡片 c1]\n说明。", List.of(card("c1", 0), card("c2", 0)));

        assertThat(r.content()).isEqualTo("两组数据如下：\n\n说明。");
        assertThat(r.anchors()).containsExactly(7, 7);
        assertThat(r.order()).containsExactly(1, 0);
    }

    @Test
    @DisplayName("前面有标记时，后面卡片的调用位置按去掉标记后的正文换算")
    void callPositionMappedAfterEarlierMarker() {
        // 「[卡片 c1]」占 7 个字符；c2 在原文下标 15（正文末尾）处被调用
        Result r = build("开头。[卡片 c1]中间。结尾", List.of(card("c1", 0), card("c2", 15)));

        assertThat(r.content()).isEqualTo("开头。\n\n中间。结尾");
        assertThat(r.anchors()).containsExactly(3, 10);
        assertThat(r.referenced()).containsExactly(true, false);
    }

    /* ---------- 句末吸附 ---------- */

    @Test
    @DisplayName("已在句子分界上的位置不动：正文开头、句末标点之后")
    void anchorsOnSentenceBoundaryStay() {
        Result r = build("AAA。BBB", List.of(card(null, 0), card(null, 4), card(null, 7)));

        // 偏移以最终正文为准：卡片前后的文字各成一段，用空行隔开
        assertThat(r.content()).isEqualTo("AAA。\n\nBBB");
        assertThat(r.anchors()).containsExactly(0, 4, 9);
    }

    @Test
    @DisplayName("落在句子中间：挪到这句句末")
    void midSentenceAnchorMovesToEndOfThatSentence() {
        Result r = build("AAA。BBBCCC。", List.of(card(null, 6)));

        assertThat(r.content()).isEqualTo("AAA。BBBCCC。");
        assertThat(r.anchors()).containsExactly(11);
    }

    @Test
    @DisplayName("后面再没有句末标点：贴到正文末尾")
    void noSentenceEndAfterAnchorGoesToEnd() {
        Result r = build("ABCDEF", List.of(card(null, 2)));

        assertThat(r.content()).isEqualTo("ABCDEF");
        assertThat(r.anchors()).containsExactly(6);
    }

    @Test
    @DisplayName("句末标点后的收尾引号跟着这句话，不算下一句的开头")
    void closingQuoteAfterSentenceEndIsSkipped() {
        Result r = build("他说：“好的。”然后继续", List.of(card(null, 4)));

        assertThat(r.content()).isEqualTo("他说：“好的。”\n\n然后继续");
        assertThat(r.anchors()).containsExactly(8);
    }

    @Test
    @DisplayName("换行也算句子分界：卡片排在换行处，段尾的换行被裁掉")
    void lineBreakCountsAsBoundary() {
        assertThat(build("AAA\nBBB", List.of(card(null, 4))).anchors()).containsExactly(3);
        assertThat(build("AAA\nBBB", List.of(card(null, 1))).anchors()).containsExactly(3);
    }

    @Test
    @DisplayName("冒号结尾的引导语：卡片排在冒号之后")
    void colonEndsTheSentence() {
        Result r = build("先看当前逾期未还的：再按照借阅中", List.of(card(null, 2)));

        assertThat(r.anchors()).containsExactly(10);
    }

    @Test
    @DisplayName("英文句点：后面跟空格才算句末，小数点不算")
    void englishSentenceEndNeedsSpaceAfter() {
        Result english = build("Let me check. Then", List.of(card(null, 4)));
        assertThat(english.content()).isEqualTo("Let me check.\n\nThen");
        assertThat(english.anchors()).containsExactly(13);
        // 「共 3.5 万册」：句点在数字中间，不是句末
        assertThat(build("共 3.5 万册", List.of(card(null, 4))).anchors()).containsExactly(8);
    }

    @Test
    @DisplayName("链接里的冒号、句点、问号不是句末：卡片不会被插进链接中间")
    void urlPunctuationIsNotSentenceEnd() {
        String raw = "详见 http://a.io/x?q=1，另见。";

        Result r = build(raw, List.of(card(null, 2)));

        assertThat(r.content()).isEqualTo(raw);
        assertThat(r.anchors()).containsExactly(raw.length());
    }

    /* ---------- 切段与拼接 ---------- */

    @Test
    @DisplayName("同一轮并行调用的卡片位置相同，保持到达先后")
    void parallelCallsSharePosition() {
        Result r = build("AAA。BBB", List.of(card(null, 3), card(null, 3)));

        assertThat(r.content()).isEqualTo("AAA。\n\nBBB");
        assertThat(r.anchors()).containsExactly(4, 4);
        assertThat(r.order()).containsExactly(0, 1);
    }

    @Test
    @DisplayName("卡片到达晚于其后的文字：结果仍按各自位置排，下标对应入参顺序")
    void outOfOrderAnchorsSortedByPosition() {
        Result r = build("AAA。BBB。CCC。", List.of(card(null, 8), card(null, 4)));

        assertThat(r.content()).isEqualTo("AAA。\n\nBBB。\n\nCCC。");
        assertThat(r.anchors()).containsExactly(10, 4);
        assertThat(r.order()).containsExactly(1, 0);
    }

    @Test
    @DisplayName("没有卡片：整篇按一段消毒")
    void noCards() {
        Result r = build("  AAA  ", List.of());

        assertThat(r.content()).isEqualTo("AAA");
        assertThat(r.anchors()).isEmpty();
    }

    @Test
    @DisplayName("各段之间只补必要的空行：前一段原文已有空行结尾时不重复追加")
    void noDuplicateParagraphBreak() {
        Result r = AnswerLayout.build("AAA\n\nBBB", List.of(card(null, 5)), (part, leading) -> part);

        assertThat(r.content()).isEqualTo("AAA\n\nBBB");
        assertThat(r.anchors()).containsExactly(5);
    }

    /* ---------- 真实消毒器 ---------- */

    @Test
    @DisplayName("真实消毒器：某一段被整段删净（工具调用代码块）时跳过，后面的卡片偏移不受影响")
    void sanitizedAwayPartIsSkipped() {
        String code = "```\nqueryBooks(k=1)\n```\n";
        Result r = AnswerLayout.build(code + "结果如下：", List.of(card(null, code.length())),
                ModelOutputSanitizer::stripToolCallArtifacts);

        assertThat(r.content()).isEqualTo("结果如下：");
        assertThat(r.anchors()).containsExactly(0);
    }

    @Test
    @DisplayName("真实消毒器：英文推理旁白只从整篇开头剔除")
    void leadingNarrationStrippedOnlyAtStart() {
        String first = "I'll check first.图书如下：";
        String second = "ISBN 978-7-111-12345-6 对应的书如下：";
        Result r = AnswerLayout.build(first + second, List.of(card(null, first.length())),
                ModelOutputSanitizer::stripToolCallArtifacts);

        assertThat(r.content()).isEqualTo("图书如下：\n\n" + second);
        assertThat(r.anchors()).containsExactly("图书如下：".length());
    }

    @Test
    @DisplayName("真实消毒器：开头一段是空白时，英文推理旁白从第一段有内容的文字开始剔除")
    void leadingNarrationAppliesToFirstNonBlankPart() {
        String blank = " \n";
        String second = "I'll check first.图书如下：";
        Result r = AnswerLayout.build(blank + second, List.of(card(null, blank.length())),
                ModelOutputSanitizer::stripToolCallArtifacts);

        assertThat(r.content()).isEqualTo("图书如下：");
        assertThat(r.anchors()).containsExactly(0);
    }

    /* ---------- 真实对话回放 ---------- */

    @Test
    @DisplayName("实测对话·模型没写标记：卡片各排在它那次调用所在句子的句末，不再把句子切开")
    void realTurnWithoutMarkers() {
        // 模型边说边调用工具，一句话被工具调用切成两半（「先为您按历史｜类分类检索馆藏图书。」）
        String head = "先为您按历史" + "类分类检索馆藏图书。历史类图书（含中国历史、世界历史）如下" + "，先看中国历史部分：";
        String mid = "以上两组是历史类可借图书的检索结果。从中挑几本推荐给您：" + "接下来为您查全馆借阅记录，先看当前“逾期未还”的：";
        String third = "再按照借阅中的状态查询在借记录：";
        String tail = "系统管理员，两件事都办好了。";
        String raw = head + mid + third + tail;
        // 调用时机：图书检索在「…如下」之后；两次借阅查询分别在「…先看」「…再按照借阅中」之后
        int booksAt = "先为您按历史类分类检索馆藏图书。历史类图书（含中国历史、世界历史）如下".length();
        int overdueAt = (head + "以上两组是历史类可借图书的检索结果。从中挑几本推荐给您：接下来为您查全馆借阅记录，先看").length();
        int borrowingAt = (head + mid + "再按照借阅中").length();

        Result r = build(raw, List.of(card("c2", booksAt), card("c3", overdueAt), card("c4", borrowingAt)));

        assertThat(r.content()).isEqualTo(String.join("\n\n", head, mid, third, tail));
        int a = head.length();
        int b = a + 2 + mid.length();
        assertThat(r.anchors()).containsExactly(a, b, b + 2 + third.length());
        assertThat(r.referenced()).containsExactly(false, false, false);
    }

    @Test
    @DisplayName("实测对话·模型写了标记：卡片排在引导语之后，标记不留在正文里")
    void realTurnWithMarkers() {
        String leadBooks = "为你整理好了两件事。\n\n一、历史书推荐\n\n历史类图书如下：";
        String leadOverdue = "其中《万历十五年》最适合入门。\n\n二、全馆借阅记录\n\n逾期未还的记录如下：";
        String leadBorrowing = "借阅中的记录如下：";
        String tail = "逾期图书须先归还。";
        String raw = leadBooks + "\n[卡片 c2]\n\n" + leadOverdue + "\n[卡片 c3]\n\n"
                + leadBorrowing + "\n[卡片 c4]\n\n" + tail;

        Result r = build(raw, List.of(card("c2", 0), card("c3", 0), card("c4", 0)));

        assertThat(r.content()).isEqualTo(String.join("\n\n", leadBooks, leadOverdue, leadBorrowing, tail));
        int a = leadBooks.length();
        int b = a + 2 + leadOverdue.length();
        assertThat(r.anchors()).containsExactly(a, b, b + 2 + leadBorrowing.length());
        assertThat(r.referenced()).containsExactly(true, true, true);
    }

    @Test
    @DisplayName("实测对话·只点名了要展示的：探路查询的卡片不出，回答开头不再堆卡片")
    void realTurnWithPartialReferences() {
        // 问「查看历史类的图书有哪些？然后给出读者借阅记录中最常借的是哪本书」。7 次调用都在动笔之前完成：
        // 查分类（前置步骤，不在此列）、查借阅、宽泛检索、再查借阅、中国历史、世界历史、再查借阅。
        // 模型只为后三次的结果写了标记；落库的偏移正是 77 / 95 / 260
        String head = "系统管理员，历史类图书与借阅统计如下：\n\n**一、历史类图书**（历史·哲学大类下的中国历史与世界历史，共 50 种）\n\n"
                + "中国历史类图书（35 种）如下：";
        String world = "世界历史类图书（15 种）如下：";
        String middle = "两类书目当前均可借，其中《中国通史，吕思勉》《全球通史（全二册）彩插精装版》《欧洲之门：乌克兰2000年史》"
                + "等可借册数仅剩 2 册，想借请尽快办理。如果读者要借，需通过读者小程序提交；如果要由您代读者办理，"
                + "请告诉我读者姓名与书名，我先核实记录，再走柜台流程。\n\n**二、全馆借阅记录（共 32 条，此处展示最新 20 条）**";
        String tail = "**三、最常借的书**\n\n按本次查询到的借阅记录统计，最常借的是**《三体全集典藏版》**："
                + "共 3 次借阅记录（李文清、陈书韵、林知微各 1 次），全部已归还。其次是《三体·地球往事》《全频带阻塞干扰》，"
                + "各 2 次借阅。三体系列是本馆最受欢迎的书目。\n\n另提示一条待办：林知微的《黑暗的平方》已逾期"
                + "（应还 2026-11-29，记录号 BR202610300004），需要我发起催还吗？喵";
        String raw = head + "\n[卡片 c5]\n\n" + world + "\n[卡片 c6]\n\n" + middle + "\n[卡片 c7]\n\n" + tail;

        Result r = AnswerLayout.build(raw,
                List.of(strict("c2", 0), strict("c3", 0), strict("c4", 0), strict("c5", 0), strict("c6", 0), strict("c7", 0)),
                ModelOutputSanitizer::stripToolCallArtifacts);

        assertThat(r.content()).isEqualTo(String.join("\n\n", head, world, middle, tail));
        assertThat(r.anchors()).containsExactly(-1, -1, -1, 77, 95, 260);
        assertThat(r.referenced()).containsExactly(false, false, false, true, true, true);
        assertThat(r.order()).containsExactly(3, 4, 5);
    }

    @Test
    @DisplayName("实测对话·催还逾期：授权卡排在「现在发起催还：」之后，模型没点名时排在末尾")
    void realTurnWithAuthCard() {
        // 借阅记录卡在动笔前查询；催还是写操作，被门禁拦截后发出授权卡，模型随后才写说明。
        // 落库的借阅卡偏移正是 46，正文共 201 字
        String lead = "已为林知微的逾期记录 BR202610300004（《黑暗的平方》）发起催还，借阅信息如下：";
        String middle = "即将向该读者下发催还通知（站内信和邮件）。根据馆内规定，逾期图书不能续借，应按每册每日 0.5 元计收罚款，"
                + "逾期天数从应还日期的次日起算；建议尽早归还，以减少罚款累积（来源：《罚款与赔偿细则》）。现在发起催还：";
        String tail = "系统管理员，催还授权卡已弹出，等您在卡片上确认。确认后，会向林知微下发催还通知（站内信和邮件）喵";
        List<Card> cards = List.of(strict("c1", 0), Card.trailing("c2"));

        // 模型为两张卡都写了标记
        Result placed = AnswerLayout.build(lead + "\n[卡片 c1]\n\n" + middle + "\n[卡片 c2]\n\n" + tail, cards,
                ModelOutputSanitizer::stripToolCallArtifacts);
        assertThat(placed.content()).isEqualTo(String.join("\n\n", lead, middle, tail));
        assertThat(placed.anchors()).containsExactly(46, 46 + 2 + middle.length());

        // 模型只为借阅卡写了标记（当时实际发生的情形）：授权卡排在末尾，正文与落库的一致
        Result fallback = AnswerLayout.build(lead + "\n[卡片 c1]\n\n" + middle + tail, cards,
                ModelOutputSanitizer::stripToolCallArtifacts);
        assertThat(fallback.content()).isEqualTo(String.join("\n\n", lead, middle + tail));
        assertThat(fallback.content().length()).isEqualTo(201);
        assertThat(fallback.anchors()).containsExactly(46, 201);
    }
}
