package com.tongji.auth.model;

/**
 * 会使用户全部 Access Token 立即失效的安全事件类型。
 */
public enum SecurityEventType {
    /** 用户主动上报账号可能被盗。 */
    COMPROMISED_REPORT,
    /** 用户主动登出所有设备。 */
    LOGOUT_ALL,
    /** 用户通过验证码重置密码。 */
    PASSWORD_RESET
}
