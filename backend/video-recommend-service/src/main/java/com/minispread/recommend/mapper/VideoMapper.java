package com.minispread.recommend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.recommend.entity.Video;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 视频 Mapper — 只用于步骤②按 ID 补全信息（召回禁止走 MySQL）
 * 补全时 LEFT JOIN t_video_stat 取计数，无统计行的视频计数为 0
 */
@Mapper
public interface VideoMapper extends BaseMapper<Video> {

    /**
     * 按 ID 列表查询上架视频及其计数
     *
     * @param ids 召回切片后的视频 ID（Java 侧按此顺序重排）
     * @return 视频列表（含计数，无统计行时计数为 0）
     */
    @Select("<script>" +
            "SELECT v.*, " +
            "  COALESCE(s.like_count, 0)  AS like_count, " +
            "  COALESCE(s.share_count, 0) AS share_count, " +
            "  COALESCE(s.fav_count, 0)   AS fav_count, " +
            "  COALESCE(s.play_count, 0)  AS play_count " +
            "FROM t_video_info v " +
            "LEFT JOIN t_video_stat s ON v.id = s.id " +
            "WHERE v.status = 1 AND v.id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</script>")
    List<Video> selectByIdsIn(@Param("ids") List<Long> ids);
}
