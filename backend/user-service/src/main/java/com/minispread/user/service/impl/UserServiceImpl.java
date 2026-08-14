package com.minispread.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.minispread.user.dto.LoginResponse;
import com.minispread.user.entity.User;
import com.minispread.user.mapper.UserMapper;
import com.minispread.user.service.UserService;
import com.minispread.user.service.WechatService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 用户服务实现
 * 登录逻辑：code 换真实 openId → 查库 → 新用户自动注册
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;
    private final WechatService wechatService;

    /**
     * 登录/注册
     * 微信官方时序: 小程序 wx.login() 的 code → 服务端 jscode2session → openId
     */
    @Override
    public LoginResponse login(String code) {
        // 1. 调用微信接口用 code 换取真实 openId
        String openId = wechatService.getOpenId(code);

        log.info("用户登录: openId={}", openId);

        // 2. 查库判断是否为新用户
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(User::getOpenId, openId);
        User user = userMapper.selectOne(wrapper);

        boolean isNew = false;
        if (user == null) {
            // 3. 新用户 → 自动注册
            user = new User();
            user.setOpenId(openId);
            userMapper.insert(user);
            isNew = true;
            log.info("新用户注册成功: userId={}, openId={}", user.getId(), openId);
        }

        // 4. 返回结果
        return new LoginResponse(user.getId(), openId, isNew);
    }
}
