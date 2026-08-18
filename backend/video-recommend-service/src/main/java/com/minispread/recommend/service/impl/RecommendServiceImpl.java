package com.minispread.recommend.service.impl;

import com.minispread.recommend.cache.VideoCache;
import com.minispread.recommend.cache.VideoFeature;
import com.minispread.recommend.config.RecallProperties;
import com.minispread.recommend.dto.VideoVO;
import com.minispread.recommend.entity.Video;
import com.minispread.recommend.mapper.VideoMapper;
import com.minispread.recommend.recall.RecallManager;
import com.minispread.recommend.service.RecommendService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * 视频推荐服务实现
 *
 * 三步流水线:
 * 步骤①   召回（只读 Redis）: 召回策略 → 合并去重 → 并发读取 4 份去重数据
 *          （user/visitor × exposure/history）过滤
 * 步骤①.5 特征过滤（只读 Redis）: 分批 MGET video:feature:{id}，
 *          cate ∈ valid-cates 白名单过滤（fail-closed），取前 2*size 个
 * 步骤②   补全（读 MySQL）: 按 ID 查 t_video_info（JOIN t_video_stat 取计数，
 *          status=1 复核）→ 按召回顺序重排 → 取前 size → 拼 CDN URL
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendServiceImpl implements RecommendService {

    private final VideoMapper videoMapper;
    private final VideoCache videoCache;
    private final RecallManager recallManager;
    private final RecallProperties props;

    @Value("${mini-spread.cdn-domain}")
    private String cdnDomain;

    /**
     * 获取个性化推荐
     */
    @Override
    public Map<String, Object> getRecommend(Long userId, int page, int size, String visitorId, String shareId) {
        // ============ 步骤① 召回：只读 Redis ============
        // 1. 召回策略获取候选 ID（去重保序）
        List<Long> candidateIds = recallManager.recall();

        // 2. 并发读取 4 份去重数据（user/visitor × exposure/history），合并去重后过滤
        Set<Long> seenIds = buildHistory(userId, visitorId);
        List<Long> freshIds = candidateIds.stream()
                .filter(id -> !seenIds.contains(id))
                .collect(Collectors.toList());

        // ============ 步骤①.5 特征过滤：只读 Redis ============
        // 3. cate 白名单过滤（valid-cates 为空 = fail-closed 拦截全部）
        List<Long> eligibleIds = filterByFeature(freshIds);

        // 4. 取前 2*size 个（余量: 特征缓存最迟 10 分钟陈旧，刚下架的视频
        //    会被步骤②的 MySQL status=1 拦截，多取一倍保证尽量填满 size）
        int fetchCount = Math.min(2 * size, eligibleIds.size());
        List<Long> fetchIds = new ArrayList<>(eligibleIds.subList(0, fetchCount));

        // ============ 步骤② 补全：读 MySQL ============
        // 5. 按 ID 查询视频信息，按召回顺序重排（SQL IN 不保序）
        Map<Long, Video> videoMap = fetchIds.isEmpty()
                ? Collections.emptyMap()
                : videoMapper.selectByIdsIn(fetchIds).stream()
                        .collect(Collectors.toMap(Video::getId, v -> v));
        List<VideoVO> voList = fetchIds.stream()
                .map(videoMap::get)
                .filter(Objects::nonNull)   // MySQL 中不存在/已下架的丢弃（status 复核）
                .limit(size)                // 从剩余的视频中选取 size 个
                .map(v -> VideoVO.from(v, cdnDomain))
                .collect(Collectors.toList());

        // 6. 下发记录只写最终下发的 id（被特征/MySQL 过滤掉的不能记入，
        //    否则用户会错过仍可推荐的候选）
        List<Long> servedIds = voList.stream()
                .map(VideoVO::getId)
                .collect(Collectors.toList());
        if (!servedIds.isEmpty()) {
            addHistory(userId, visitorId, servedIds);
        }

        // 7. hasMore: 本页填满 size 且特征过滤后仍有剩余才算有更多。
        //    前置条件防死循环: 当 MySQL 大量拦截导致本页未填满时，
        //    剩余 eligible 大概率同样被拦，返回 false 让客户端停止翻页
        boolean hasMore = voList.size() == size && eligibleIds.size() > size;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("list", voList);
        result.put("page", page);
        result.put("size", size);
        result.put("hasMore", hasMore);

        // shareId 备用参数: 仅回显（非空时），不参与任何过滤/切片
        if (shareId != null && !shareId.isEmpty()) {
            result.put("shareId", shareId);
        }

        log.info("推荐视频: userId={}, visitorId={}, shareId={}, page={}, 候选 {} 条, 去重 {} 条, 特征过滤后 {} 条, 返回 {} 条",
                userId, visitorId, shareId, page, candidateIds.size(), seenIds.size(), eligibleIds.size(), voList.size());
        return result;
    }

    /**
     * 特征过滤（只读 Redis）: 分批 MGET video:feature:{id}，
     * 保留 cate ∈ valid-cates 的候选；key 缺失/解析失败/Redis 故障一律淘汰。
     * valid-cates 为空 = fail-closed 拦截全部（配置必填）。
     */
    private List<Long> filterByFeature(List<Long> freshIds) {
        if (freshIds.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> validCates = props.getValidCates() == null
                ? Collections.emptySet()
                : new HashSet<>(props.getValidCates());

        Map<Long, VideoFeature> features = videoCache.getVideoFeatures(freshIds);
        return freshIds.stream()
                .filter(id -> {
                    VideoFeature feature = features.get(id);
                    return feature != null && validCates.contains(feature.getCate());
                })
                .collect(Collectors.toList());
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
     * 写入下发记录到 Redis
     * 保持同步执行是有意为之：响应返回前下发记录必须已落 Redis，
     * 否则并发请求可能读到未记录的下发数据而重复下发。
     * 注意：不能加 @Async —— Spring 代理不拦截 this 自调用，加了也不生效。
     */
    void addHistory(Long userId, String visitorId, List<Long> videoIds) {
        videoCache.addSeenVideoIds(userId, visitorId, videoIds);
    }

    /**
     * 按 ID 获取单个上架视频信息
     * 复用步骤②补全查询（自带 WHERE status=1，下架/不存在均查不到）
     *
     * @return 视频 VO；不存在或已下架返回 null
     */
    @Override
    public VideoVO getVideoInfo(Long videoId) {
        List<Video> videos = videoMapper.selectByIdsIn(Collections.singletonList(videoId));
        if (videos.isEmpty()) {
            return null;
        }
        return VideoVO.from(videos.get(0), cdnDomain);
    }
}
