package com.flowgo.module.ticket.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 建单请求。
 *
 * <p>用 record 而不是可变的 POJO：请求体在业务语义上是「一次性输入」，
 * 不应该在处理过程中被改写。不可变对象同时也免掉了一整类并发问题。
 */
public record CreateTicketRequest(
        @NotBlank(message = "工单标题不能为空")
        @Size(max = 120, message = "标题不能超过 120 字")
        String title,

        @NotBlank(message = "问题描述不能为空")
        @Size(max = 4000, message = "描述不能超过 4000 字")
        String content,

        /** 所属工单池。为 null 表示进默认池。 */
        Long poolId,

        /** 优先级 1~4，1 最高。不传默认 3。 */
        @Min(1) @Max(4) Integer priority,

        /** SLA 时限（分钟）。不传按池配置或默认 120 分钟。 */
        @Min(1) @Max(10080) Integer slaMinutes
) {
}