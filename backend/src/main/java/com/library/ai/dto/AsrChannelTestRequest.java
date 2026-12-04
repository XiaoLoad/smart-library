package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * ASR 渠道连通性测试请求。
 * <p>
 * 两种用法：
 * <ul>
 *   <li>传 id：测试已保存渠道（apiKey 用库中存储的，无需回显）</li>
 *   <li>传 endpoint/apiKey/model：测试表单中尚未保存的配置</li>
 * </ul>
 */
@Data
@Schema(description = "ASR 渠道连通性测试请求（管理员，传 id 或表单参数二选一）")
public class AsrChannelTestRequest {
    @Schema(description = "已保存渠道 ID（测试已保存渠道时传）")
    private Long id;
    @Schema(description = "转写接口地址（测试表单配置时传）")
    private String endpoint;
    @Schema(description = "API Key（测试表单配置时传，不落库）")
    private String apiKey;
    @Schema(description = "模型名（测试表单配置时传，可空）")
    private String model;
}
