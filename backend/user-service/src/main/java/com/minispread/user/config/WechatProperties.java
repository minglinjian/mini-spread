package com.minispread.user.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 微信小程序配置
 * appid 默认值与 frontends/wechat-app/project.config.json 保持一致
 * secret 必须通过环境变量提供，严禁写入代码仓库
 */
@Data
@Component
@ConfigurationProperties(prefix = "wechat")
public class WechatProperties {

    /** 小程序 appid */
    private String appid = "wx39b3ab77d63e9dee";

    /** 小程序 secret（微信公众平台 → 开发管理 → 开发设置 获取，只放服务端） */
    private String secret;

    /** 调用微信接口连接超时（毫秒） */
    private int connectTimeout = 3000;

    /** 调用微信接口读取超时（毫秒） */
    private int readTimeout = 5000;
}
