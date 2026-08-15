package com.minispread.recommend.service.impl;

import com.minispread.recommend.cache.VideoCache;
import com.minispread.recommend.dto.VideoVO;
import com.minispread.recommend.entity.Video;
import com.minispread.recommend.mapper.VideoMapper;
import com.minispread.recommend.recall.RecallManager;
import com.minispread.recommend.service.RecommendService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * 视频推荐服务实现
 *
 * 两步流水线:
 * 步骤① 召回（只读 Redis）: 召回策略 → 合并去重 → 并发读取 4 份去重数据
 *        （user/visitor × exposure/history）过滤 → 分页切片
 * 步骤② 补全（读 MySQL）:   按 ID 查 t_video_info（JOIN t_video_stat 取计数）→ 按召回顺序重排 → 拼 CDN URL
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendServiceImpl implements RecommendService {

    private final VideoMapper videoMapper;
    private final VideoCache videoCache;
    private final RecallManager recallManager;

    @Value("${mini-spread.cdn-domain}")
    private String cdnDomain;

    /**
     * 获取个性化推荐
     */
    @Override
    public Map<String, Object> getRecommend(Long userId, int page, int size, String visitorId) {
        // ============ 步骤① 召回：只读 Redis ============
        // 1. 召回策略获取候选 ID（去重保序）
        List<Long> candidateIds = recallManager.recall();

        // 2. 并发读取 4 份去重数据（user/visitor × exposure/history），合并去重后过滤
        Set<Long> seenIds = buildHistory(userId, visitorId);
        List<Long> freshIds = candidateIds.stream()
                .filter(id -> !seenIds.contains(id))
                .collect(Collectors.toList());

        // 3. 取前 size 个（feed 语义: 已下发的靠历史去重，
        //    不能按 page 偏移——历史过滤让 freshIds 每页缩短，偏移会错位）
        List<Long> pageIds = freshIds.size() > size
                ? new ArrayList<>(freshIds.subList(0, size))
                : new ArrayList<>(freshIds);

        // ============ 步骤② 补全：读 MySQL ============
        // 4. 按 ID 查询视频信息，按召回顺序重排（SQL IN 不保序）
        Map<Long, Video> videoMap = pageIds.isEmpty()
                ? Collections.emptyMap()
                : videoMapper.selectByIdsIn(pageIds).stream()
                        .collect(Collectors.toMap(Video::getId, v -> v));
        List<VideoVO> voList = pageIds.stream()
                .map(videoMap::get)
                .filter(Objects::nonNull)   // MySQL 中不存在/已下架的丢弃
                .map(v -> VideoVO.from(v, cdnDomain))
                .collect(Collectors.toList());

        // 5. 异步写入下发记录（key 选择: user 优先，无 user 用 visitor，只写一个）
        if (!pageIds.isEmpty()) {
            asyncAddHistory(userId, visitorId, pageIds);
        }

        boolean hasMore = freshIds.size() > size;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", voList);
        result.put("page", page);
        result.put("size", size);
        result.put("hasMore", hasMore);

        log.info("推荐视频: userId={}, visitorId={}, page={}, 候选 {} 条, 去重 {} 条, 返回 {} 条",
                userId, visitorId, page, candidateIds.size(), seenIds.size(), voList.size());
        return result;
    }

    /**
     * 并发读取 4 份去重数据:
     * user/visitor × exposure ZSet/history ZSet → 合并去重
     * 每份读取内部降级为空集，任一失败不影响整体
     */
    private Set<Long> buildHistory(Long userId, String visitorId) {
        List<CompletableFuture<Set<Long>>> futures = new ArrayList<>();

        if (userId != null && userId > 0) {
            futures.add(CompletableFuture.supplyAsync(() -> videoCache.getExposedVideoIds(userId)));
            futures.add(CompletableFuture.supplyAsync(() -> videoCache.getSeenVideoIds(userId)));
        }
        if (visitorId != null && !visitorId.isEmpty()) {
            futures.add(CompletableFuture.supplyAsync(() -> videoCache.getExposedVideoIdsByVisitor(visitorId)));
            futures.add(CompletableFuture.supplyAsync(() -> videoCache.getSeenVideoIdsByVisitor(visitorId)));
        }
        if (futures.isEmpty()) {
            return Collections.emptySet();
        }

        Set<Long> history = new HashSet<>();
        for (CompletableFuture<Set<Long>> future : futures) {
            try {
                history.addAll(future.join());
            } catch (Exception e) {
                log.warn("读取去重数据失败", e);
            }
        }
        return history;
    }

    /**
     * 异步写入下发记录到 Redis
     */
    @Async
    void asyncAddHistory(Long userId, String visitorId, List<Long> videoIds) {
        videoCache.addSeenVideoIds(userId, visitorId, videoIds);
    }
}
