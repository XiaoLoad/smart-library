package com.library.common;

/**
 * 书单功能统一限额与参数上限（DTO 校验、Service、AI 生成共用，避免各处散落魔法数字）。
 */
public final class BookListLimits {

    /** 书单标题最大长度 */
    public static final int TITLE_MAX_LEN = 60;
    /** 书单简介最大长度 */
    public static final int DESCRIPTION_MAX_LEN = 200;
    /** 导读最大长度 */
    public static final int GUIDE_MAX_LEN = 4000;
    /** 阶段名称最大长度 */
    public static final int STAGE_NAME_MAX_LEN = 40;
    /** 阶段目标最大长度 */
    public static final int STAGE_GOAL_MAX_LEN = 200;
    /** 单条推荐理由最大长度 */
    public static final int REASON_MAX_LEN = 200;
    /** AI 生成元信息序列化后的最大长度 */
    public static final int META_MAX_LEN = 1000;
    /** 每个用户最多书单数 */
    public static final int MAX_LISTS_PER_USER = 50;
    /** 每个书单最多书目数 */
    public static final int MAX_ITEMS_PER_LIST = 50;
    /** 每个书单最多阶段数 */
    public static final int MAX_STAGES_PER_LIST = 6;
    /** 一次批量添加最多图书数 */
    public static final int MAX_ADD_BATCH = 20;

    /** AI 生成书单数量下限 */
    public static final int AI_MIN_COUNT = 4;
    /** AI 生成书单数量上限 */
    public static final int AI_MAX_COUNT = 12;
    /** AI 生成书单默认数量 */
    public static final int AI_DEFAULT_COUNT = 6;
    /** AI 生成主题输入最大长度 */
    public static final int AI_THEME_MAX_LEN = 50;
    /** 候选池上限 */
    public static final int AI_CANDIDATE_POOL = 24;
    /** AI 导读最大长度（服务端回填时的兜底限长） */
    public static final int AI_GUIDE_MAX_LEN = 1200;
    /** AI 书单标题最大长度 */
    public static final int AI_TITLE_MAX_LEN = 40;
    /** AI 书单简介最大长度 */
    public static final int AI_DESCRIPTION_MAX_LEN = 120;
    /** AI 书单阶段数上限 */
    public static final int AI_STAGE_MAX = 4;
    /** AI 单条理由最大长度 */
    public static final int AI_REASON_MAX_LEN = 120;
    /** AI 调用最多尝试的渠道数 */
    public static final int AI_MAX_ATTEMPTS = 2;
    /** AI 书单生成单渠道超时（秒） */
    public static final long AI_TIMEOUT_SECONDS = 30L;
    /** 书单模型关闭 LangChain4j 内置重试，由 BookListAiService 按渠道故障转移 */
    public static final int AI_MODEL_RETRIES = 0;
    /** AI 书单生成最大输出 token */
    public static final int AI_MAX_TOKENS = 1600;
    /** 借阅历史摘要送给模型的最大条数 */
    public static final int AI_HISTORY_SUMMARY_LIMIT = 10;
    /** 候选简介在提示词中的截断长度 */
    public static final int PROMPT_DESC_MAX_LEN = 90;
    /** 借阅历史简介在提示词中的截断长度 */
    public static final int PROMPT_HISTORY_DESC_MAX_LEN = 60;
    /** 兜底书单：1-2 本只分一个阶段 */
    public static final int FALLBACK_ONE_STAGE_MAX = 2;
    /** 兜底书单：3-5 本分两个阶段 */
    public static final int FALLBACK_TWO_STAGE_MAX = 5;
    /** 兜底书单最多阶段数 */
    public static final int FALLBACK_MAX_STAGES = 3;
    /** 对话调整书单的要求最大长度 */
    public static final int AI_INSTRUCTION_MAX_LEN = 200;
    /** 调整要求写入生成元信息时的摘要长度（控制 meta 体积不超过上限） */
    public static final int AI_INSTRUCTION_META_MAX_LEN = 100;
    /** 书单草稿内容 JSON 最大长度 */
    public static final int DRAFT_PAYLOAD_MAX_LEN = 65_536;
    /** 未保存/已作废草稿的保留天数，超期由定时任务清理 */
    public static final int DRAFT_RETENTION_DAYS = 7;

    private BookListLimits() {
    }
}
