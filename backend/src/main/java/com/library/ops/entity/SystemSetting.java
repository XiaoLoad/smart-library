package com.library.ops.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 系统设置实体
 */
@Data
@Schema(description = "系统设置（键值对配置）")
public class SystemSetting {
    @Schema(description = "设置项 ID")
    private Long id;
    @Schema(description = "设置键")
    private String settingKey;
    @Schema(description = "设置值")
    private String settingValue;
    @Schema(description = "最后更新时间")
    private LocalDateTime updateTime;
}
