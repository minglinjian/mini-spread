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
import java.util.stream.Collectors;

/**
 * 视频推荐服务实现
 *
 * 两步流水线:
 * 步骤① 召回（只读 Redis）: 召回策略 → 合并去重 → 过滤下发历史 → 分页切片
 * 步骤② 补全（读 MySQL）:   按 ID 查 t_video → 按召回顺序重排 → 拼 CDN URL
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
    public Map<String, Object> getRecommend(Long userId, int page, int size) {
        // ============ 步骤① 召回：只读 Redis ============
        // 1. 召回策略获取候选 ID（去重保序）
        List<Long> candidateIds = recallManager.recall();

        // 2. 过滤已下发历史
        Set<Long> seenIds = videoCache.getSeenVideoIds(userId);
        List<Long> freshIds = candidateIds.stream()
                .filter(id -> !seenIds.contains(id))
                .collect(Collectors.toList());

        // 3. 分页切片
        int offset = (page - 1) * size;
        List<Long> pageIds;
        if (freshIds.size() > offset) {
            pageIds = new ArrayList<>(freshIds.subList(offset, Math.min(freshIds.size(), offset + size)));
        } else {
            pageIds = Collections.emptyList();
        }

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

        // 5. 异步写入下发历史（TTL 可配置）
        if (!pageIds.isEmpty()) {
            asyncAddHistory(userId, pageIds);
        }

        boolean hasMore = freshIds.size() > offset + size;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", voList);
        result.put("page", page);
        result.put("size", size);
        result.put("hasMore", hasMore);

        log.info("推荐视频: userId={}, page={}, 候选 {} 条, 返回 {} 条", userId, page, candidateIds.size(), voList.size());
        return result;
    }

    /**
     * 异步写入下发历史到 Redis
     */
    @Async
    void asyncAddHistory(Long userId, List<Long> videoIds) {
        videoCache.addSeenVideoIds(userId, videoIds);
    }
}
