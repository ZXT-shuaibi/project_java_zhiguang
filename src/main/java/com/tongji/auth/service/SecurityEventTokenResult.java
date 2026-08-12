package com.tongji.auth.service;

import com.tongji.auth.token.TokenPair;

/**
 * 安全事件写入结果与为用户签发的替换令牌。
 *
 * @param securityTimestamp Redis 中最终生效的安全时间戳。
 * @param tokenPair 新令牌对，其 access token 的 iat 严格大于安全时间戳。
 */
public record SecurityEventTokenResult(long securityTimestamp, TokenPair tokenPair) {
}
