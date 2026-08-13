package com.minispread.recommend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.recommend.entity.Video;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 视频 Mapper — 只用于步骤②按 ID 补全信息（召回禁止走 MySQL）
 */
@Mapper
public interface VideoMapper extends BaseMapper<Video> {

    /**
     * 按 ID 列表查询上架视频
     *
     * @param ids 召回切片后的视频 ID（Java 侧按此顺序重排）
     * @return 视频列表
     */
    @Select("<script>" +
            "SELECT * FROM t_video WHERE status = 1 AND id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</script>")
    List<Video> selectByIdsIn(@Param("ids") List<Long> ids);
}
