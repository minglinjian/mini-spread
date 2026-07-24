package com.minispread.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.minispread.user.dto.LoginResponse;
import com.minispread.user.entity.User;
import com.minispread.user.mapper.UserMapper;
import com.minispread.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;

import java.nio.charset.StandardCharsets;

/**
 * 用户服务实现
 * 登录逻辑：模拟微信 openId → 查库 → 新用户自动注册
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;

    /**
     * 登录/注册
     * 学习项目中不真实调用微信接口，用 code 的 MD5 模拟 openId
     */
    @Override
    public LoginResponse login(String code) {
        // 1. 模拟解析微信 code → openId
        //    生产环境应调用微信接口:
        //    GET https://api.weixin.qq.com/sns/jscode2session?appid=xxx&secret=xxx&js_code=xxx&grant_type=authorization_code
        String openId = "mock_" + DigestUtils.md5DigestAsHex(code.getBytes(StandardCharsets.UTF_8));

        log.info("用户登录: code={}, openId={}", code, openId);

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
