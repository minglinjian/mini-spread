package com.minispread.user.service;

import com.minispread.user.dto.LoginResponse;

/**
 * 用户服务接口
 */
public interface UserService {

    /**
     * 用户登录/注册
     * 接收微信 code，模拟解析为 openId，判断新老用户
     *
     * @param code 微信 login code
     * @return LoginResponse (userId, openId, isNew)
     */
    LoginResponse login(String code);
}
