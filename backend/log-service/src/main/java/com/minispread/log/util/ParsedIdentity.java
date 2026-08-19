package com.minispread.log.util;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 从 token payload 解析出的身份（已映射为日志表写库形态）
 * user 模式: userId=sub、visitorId=''（user 没有 visitorId）
 * visitor 模式: userId=0、visitorId=sub
 */
@Data
@AllArgsConstructor
public class ParsedIdentity {

    private Long userId;

    private String visitorId;
}
