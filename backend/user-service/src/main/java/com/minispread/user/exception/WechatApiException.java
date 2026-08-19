package com.minispread.user.exception;

/**
 * 微信接口调用异常
 * code 无效、secret 错误、调用超时等场景抛出，由 UserServiceImpl 捕获并回落 visitor 签发
 */
public class WechatApiException extends RuntimeException {

    public WechatApiException(String message) {
        super(message);
    }
}
