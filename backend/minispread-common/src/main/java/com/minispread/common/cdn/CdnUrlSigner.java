package com.minispread.common.cdn;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 腾讯云 CDN URL 鉴权（TypeD）签名器（公共模块版）
 *
 * 算法（与 CDN 控制台「URL 鉴权 - 类型D」一致）:
 *   URL:  https://<cdn域名>/<文件路径>?sign=<md5>&t=<十进制Unix秒>
 *   签名: md5 = MD5(鉴权密钥 + 文件路径 + 时间戳)，参数间无分隔符，文件路径以 / 开头
 *   CDN 校验: t + 有效时长(控制台配置) >= 当前时间 且 md5 一致，否则 403
 */
// 宽扫描下仅在有 CDN 密钥配置的服务注册，避免 user/log/job 因占位符缺失启动失败
@Component
@ConditionalOnProperty(prefix = "mini-spread.cdn", name = "auth-key")
public class CdnUrlSigner {

    private final String authKey;
    private final String cdnDomain;

    public CdnUrlSigner(@Value("${mini-spread.cdn.auth-key}") String authKey,
                        @Value("${mini-spread.cdn.domain}") String cdnDomain) {
        // fail-fast: CDN 开启 TypeD 鉴权后，密钥缺失会让所有下发 URL 静默 403，
        // 宁可启动失败也不下发无鉴权的裸 URL
        if (authKey == null || authKey.trim().isEmpty()) {
            throw new IllegalStateException(
                    "mini-spread.cdn.auth-key 未配置（环境变量 MINI_SPREAD_CDN_AUTH_KEY）: "
                            + "CDN 已开启 TypeD 鉴权，密钥为空将导致所有下发 URL 403");
        }
        this.authKey = authKey.trim();
        this.cdnDomain = cdnDomain;
    }

    /**
     * 为 COS key 生成带 TypeD 鉴权参数的完整 CDN URL
     * @param path COS key，如 "videos/uuid.mp4"
     * @return 形如 https://cdn.example.com/videos/uuid.mp4?sign=xxx&t=1755650123
     */
    public String sign(String path) {
        String t = String.valueOf(System.currentTimeMillis() / 1000);
        String uri = "/" + path;
        String md5 = md5Hex(authKey + uri + t);
        return cdnDomain + uri + "?sign=" + md5 + "&t=" + t;
    }

    /**
     * MD5 十六进制小写摘要
     */
    private static String md5Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                // & 0xff: %x 会把负 byte 符号扩展成 8 位十六进制，必须先归一到 0~255
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 算法不可用", e);
        }
    }
}
