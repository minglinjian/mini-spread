package com.minispread.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.minispread.user.config.AuthProperties;
import com.minispread.user.config.JwtUtil;
import com.minispread.user.dto.LoginResponse;
import com.minispread.user.entity.User;
import com.minispread.user.exception.TokenIssueException;
import com.minispread.user.exception.WechatApiException;
import com.minispread.user.mapper.UserMapper;
import com.minispread.user.service.UserService;
import com.minispread.user.service.WechatService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;

/**
 * 用户服务实现
 * 一次请求内部决策: 微信登录优先，失败回落 visitor（见接口注释）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    /** BASE62 字符集（visitorId） */
    private static final String BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    /** 拒绝采样阈值: 256 = 4×62 + 8，字节 ≥ 248 丢弃以消除模偏差 */
    private static final int REJECT_THRESHOLD = 248;

    private final UserMapper userMapper;
    private final WechatService wechatService;
    private final JwtUtil jwtUtil;
    private final AuthProperties authProperties;

    @Override
    public LoginResponse loginOrVisitor(String code) {
        // ① 优先 user: code 非空 → 微信换 openId → 签发 user token
        if (code != null && !code.trim().isEmpty()) {
            try {
                return loginWithWechat(code);
            } catch (WechatApiException e) {
                // 微信接口失败（code 无效/超时等）→ 回落 visitor，不回传错误
                log.warn("微信登录失败，回落 visitor: {}", e.getMessage());
            }
        }

        // ② 回落 visitor: 生成新 visitorId（临时身份，每次注册换新）→ 签发 visitor token
        String visitorId = generateVisitorId();
        log.info("签发 visitor token: visitorId={}", visitorId);
        return new LoginResponse(jwtUtil.issueToken(visitorId, JwtUtil.TYPE_VISITOR), null);
    }

    /**
     * 微信登录: jscode2session 换真实 openId → 查库 → 新用户自动注册 → 签发 user token
     */
    private LoginResponse loginWithWechat(String code) {
        String openId = wechatService.getOpenId(code);
        log.info("用户登录: openId={}", openId);

        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(User::getOpenId, openId);
        User user = userMapper.selectOne(wrapper);

        boolean isNew = false;
        if (user == null) {
            user = new User();
            user.setOpenId(openId);
            userMapper.insert(user);
            isNew = true;
            log.info("新用户注册成功: userId={}, openId={}", user.getId(), openId);
        }

        String token = jwtUtil.issueToken(String.valueOf(user.getId()), JwtUtil.TYPE_USER);
        log.info("签发 user token: userId={}, isNew={}", user.getId(), isNew);
        return new LoginResponse(token, isNew);
    }

    /**
     * 生成 visitorId（SecureRandom + 拒绝采样，BASE62 长度可配）
     */
    private String generateVisitorId() {
        int length = authProperties.getVisitorIdLength();
        if (length <= 0) {
            throw new TokenIssueException("visitorId 长度配置非法: " + length);
        }
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder(length);
        while (sb.length() < length) {
            int b = random.nextInt(256);
            if (b < REJECT_THRESHOLD) {
                sb.append(BASE62.charAt(b % 62));
            }
        }
        return sb.toString();
    }
}
