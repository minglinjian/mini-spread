package com.minispread.user.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minispread.user.config.WechatProperties;
import com.minispread.user.exception.WechatApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 微信服务 — 调用 jscode2session 用 code 换取 openId
 *
 * 登录时序（微信官方）:
 *   小程序 wx.login() → code → 本服务 jscode2session → openid/session_key
 * openId 只能由服务端换取（需要 appsecret，严禁下发到小程序端）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WechatService {

    private static final String JSCODE2SESSION_URL =
            "https://api.weixin.qq.com/sns/jscode2session"
            + "?appid={appid}&secret={secret}&js_code={code}&grant_type=authorization_code";

    private final WechatProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 用 wx.login 的 code 换取真实 openId
     *
     * @param code 小程序端 wx.login() 返回的临时凭证（一次性，5 分钟有效）
     * @return openId（形如 oXXXX...）
     * @throws WechatApiException code 无效(40029)/secret 错误(40125)/超时等
     */
    public String getOpenId(String code) {
        Map<String, String> params = new HashMap<>();
        params.put("appid", properties.getAppid());
        params.put("secret", properties.getSecret());
        params.put("code", code);

        String body;
        try {
            ResponseEntity<String> resp = buildRestTemplate()
                    .getForEntity(JSCODE2SESSION_URL, String.class, params);
            body = resp.getBody();
        } catch (RestClientException e) {
            // 连接超时/读取超时/网络异常统一归为此类
            log.error("调用微信 jscode2session 失败: {}", e.getMessage());
            throw new WechatApiException("微信服务连接失败，请稍后重试");
        }

        if (body == null) {
            throw new WechatApiException("微信服务返回空响应");
        }

        return parseOpenId(body);
    }

    /**
     * 解析 jscode2session 响应
     * 成功: {"openid":"oXXX...","session_key":"..."}（session_key 不落日志、不落库、不回传）
     * 失败: {"errcode":40029,"errmsg":"invalid code"}
     */
    private String parseOpenId(String body) {
        JsonNode json;
        try {
            json = objectMapper.readTree(body);
        } catch (Exception e) {
            log.error("解析 jscode2session 响应失败: body={}", body, e);
            throw new WechatApiException("微信服务响应异常");
        }

        if (json.hasNonNull("openid")) {
            return json.get("openid").asText();
        }

        int errcode = json.path("errcode").asInt(-1);
        String errmsg = json.path("errmsg").asText("未知错误");
        log.warn("jscode2session 返回错误: errcode={}, errmsg={}", errcode, errmsg);
        throw new WechatApiException("微信登录失败: " + errmsg + "(" + errcode + ")");
    }

    /**
     * 构建 RestTemplate（超时可配置，调用频率低，无需复用实例）
     */
    private RestTemplate buildRestTemplate() {
        return new RestTemplateBuilder()
                .setConnectTimeout(Duration.ofMillis(properties.getConnectTimeout()))
                .setReadTimeout(Duration.ofMillis(properties.getReadTimeout()))
                .build();
    }
}
