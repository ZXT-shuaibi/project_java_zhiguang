package com.tongji.auth.api.dto;

import java.time.Instant;

/**
 * 被盗号上报完成后的安全响应。
 *
 * @param securityTimestamp 本次事件最终生效的 epoch 秒时间戳。
 * @param token 新的令牌对；客户端必须立即替换原令牌。
 */
public record SecurityEventResponse(long securityTimestamp, TokenResponse token) {
}
