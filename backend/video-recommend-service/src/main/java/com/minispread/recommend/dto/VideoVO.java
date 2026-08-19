package com.minispread.recommend.dto;

import com.minispread.recommend.entity.Video;
import com.minispread.recommend.util.CdnUrlSigner;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 视频视图对象 — 返回给前端的视频数据
 * COS Key 经 CdnUrlSigner 拼接 CDN 域名并加 TypeD 鉴权签名转为完整 URL；
 * 响应含播放计数，不含 cate/keyword/tags
 * （分享次数不再统计，分享归因见 t_share_log）
 */
@Data
@AllArgsConstructor
public class VideoVO {

    private Long id;
    private String title;
    private String coverUrl;       // 完整封面 URL（带 TypeD 鉴权参数）
    private String videoUrl;       // 完整视频 URL（带 TypeD 鉴权参数）
    private Integer duration;
    private Integer playCount;

    /**
     * 从 Video 实体转换，CDN URL 带 TypeD 鉴权签名
     */
    public static VideoVO from(Video video, CdnUrlSigner signer) {
        return new VideoVO(
                video.getId(),
                video.getTitle(),
                signer.sign(video.getCoverPath()),
                signer.sign(video.getVideoPath()),
                video.getDuration(),
                video.getPlayCount()
        );
    }
}
