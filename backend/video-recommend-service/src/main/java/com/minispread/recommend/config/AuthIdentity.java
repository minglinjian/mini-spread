package com.minispread.recommend.config;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 解析后的请求身份（来自 JWT claims）
 * user 模式: type=user、userId 有值、visitorId 为 null
 * visitor 模式: type=visitor、visitorId 有值、userId 为 null
 */
@Data
@AllArgsConstructor
public class AuthIdentity {

    private String type;

    private Long userId;

    private String visitorId;
}
