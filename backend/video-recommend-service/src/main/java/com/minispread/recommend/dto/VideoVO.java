package com.minispread.recommend.dto;

import com.minispread.recommend.entity.Video;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 视频视图对象 — 返回给前端的视频数据
 * 本地路径转为完整 URL
 */
@Data
@AllArgsConstructor
public class VideoVO {

    private Long id;
    private String title;
    private String coverUrl;       // 完整封面 URL
    private String videoUrl;       // 完整视频 URL
    private Integer duration;
    private Integer likeCount;
    private Integer shareCount;
    private Integer favCount;
    private Integer playCount;

    /**
     * 从 Video 实体转换，拼接管理服务地址
     */
    public static VideoVO from(Video video, String adminBaseUrl) {
        return new VideoVO(
                video.getId(),
                video.getTitle(),
                adminBaseUrl + "/uploads/" + video.getCoverPath(),
                adminBaseUrl + "/uploads/" + video.getFilePath(),
                video.getDuration(),
                video.getLikeCount(),
                video.getShareCount(),
                video.getFavCount(),
                video.getPlayCount()
        );
    }
}
