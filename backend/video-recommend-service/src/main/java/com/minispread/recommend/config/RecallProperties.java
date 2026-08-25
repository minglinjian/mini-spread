package com.minispread.recommend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 推荐配置
 *
 * mini-spread.recommend.history-max-size     下发记录 ZSet 最大容量，默认 200
 * mini-spread.recommend.history-ttl-seconds  下发记录 ZSet TTL（秒），默认 1800（30 分钟）
 * mini-spread.recommend.history-timeout-ms   去重数据并发读取整体超时（毫秒），默认 300
 * mini-spread.recommend.valid-cates          分类白名单（数组）；空 = 拦截全部（fail-closed）
 * mini-spread.recommend.feature-batch-size   特征缓存 MGET 分批大小，默认 100
 * mini-spread.recommend.recall.timeout-ms    并发召回整体超时（毫秒），默认 400
 * mini-spread.recommend.recall.strategies[]  启用的召回策略列表（按配置顺序执行）
 *   - name: popular                          策略名（= RecallStrategy.name()）
 *     size: 20                               该策略召回数量
 */
@Data
@Component
@ConfigurationProperties(prefix = "mini-spread.recommend")
public class RecallProperties {

    /** 下发记录 ZSet 最大容量（超出按时间保留最新） */
    private int historyMaxSize = 200;

    /** 下发记录 ZSet TTL（秒） */
    private long historyTtlSeconds = 1800;

    /**
     * 去重数据（曝光 + 下发，user/visitor 共 4 份）并发读取的整体超时（毫秒）
     * 超时的那一份按空集处理 —— 后果是可能重复下发已看过的视频，
     * 与「Redis 读失败降级为空集」后果一致
     */
    private long historyTimeoutMs = 300;

    /**
     * 推荐分类白名单 — 空 = 拦截全部（fail-closed），生产必须配置
     * （与 t_video_info.cate 比对，cate 为离线映射的分类 ID）
     */
    private List<String> validCates = new ArrayList<>();

    /** 特征缓存 MGET 分批大小（防止单次 MGET key 过多） */
    private int featureBatchSize = 100;

    private Recall recall = new Recall();

    @Data
    public static class Recall {

        /**
         * 多路召回并发执行的整体超时（毫秒）
         * 超时的那一路按空列表处理，其余路结果照常合并
         */
        private long timeoutMs = 400;

        private List<Strategy> strategies = new ArrayList<>();
    }

    @Data
    public static class Strategy {
        private String name;
        private int size = 20;
    }
}
