package com.minispread.common.cdn;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CdnUrlSigner 单元测试（全库首个测试）：
 * 直接构造实例验证 TypeD 签名形状与签名值（测试内独立重算 MD5 作 oracle）
 */
class CdnUrlSignerTest {

    @Test
    void signGeneratesUrlWithTypeDSignature() {
        CdnUrlSigner signer = new CdnUrlSigner("testKey123", "https://cdn.example.com");
        String url = signer.sign("videos/uuid.mp4");

        // 形状: <domain>/<path>?sign=<32位小写hex>&t=<10位Unix秒>
        String prefix = "https://cdn.example.com/videos/uuid.mp4?sign=";
        assertTrue(url.startsWith(prefix), "URL 前缀不符: " + url);

        int signStart = prefix.length();
        int tStart = url.indexOf("&t=");
        assertTrue(tStart > signStart, "缺少 &t= 参数: " + url);

        String sign = url.substring(signStart, tStart);
        String t = url.substring(tStart + 3);
        assertTrue(sign.matches("[0-9a-f]{32}"), "sign 非 32 位小写 hex: " + sign);
        assertTrue(t.matches("\\d{10}"), "t 非 10 位 Unix 秒: " + t);

        // 签名值 = MD5(key + "/" + path + t)，与腾讯云 TypeD 算法一致（测试内独立重算）
        assertEquals(md5Hex("testKey123/videos/uuid.mp4" + t), sign, "签名值与 TypeD 算法不符");
    }

    @Test
    void blankAuthKeyFailsFast() {
        assertThrows(IllegalStateException.class, () -> new CdnUrlSigner("", "https://cdn.example.com"));
        assertThrows(IllegalStateException.class, () -> new CdnUrlSigner("   ", "https://cdn.example.com"));
        assertThrows(IllegalStateException.class, () -> new CdnUrlSigner(null, "https://cdn.example.com"));
    }

    /** 测试内独立 MD5 实现（oracle），与生产实现刻意不共享代码 */
    private static String md5Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 算法不可用", e);
        }
    }
}
