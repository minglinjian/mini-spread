package com.minispread.user.exception;

/**
 * 凭证签发失败（user 与 visitor 均不可用时抛出）
 * Controller 捕获后返回 HTTP 401
 */
public class TokenIssueException extends RuntimeException {

    public TokenIssueException(String message) {
        super(message);
    }
}
