package com.minispread.user.service;

import com.minispread.user.dto.LoginResponse;

/**
 * 用户服务接口
 */
public interface UserService {

    /**
     * 登录/注册（一次请求，服务端内部决策）:
     * ① code 非空 → 微信 jscode2session → user token（微信接口失败回落 visitor）
     * ② code 为空 → 生成新 visitorId → visitor token
     * ③ visitorId 生成失败 → 抛 TokenIssueException（Controller 返回 401）
     *
     * @param code 微信 login code（可为空）
     * @return LoginResponse (token, isNew)
     */
    LoginResponse loginOrVisitor(String code);
}
