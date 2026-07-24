package com.minispread.recommend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.recommend.entity.Video;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 视频 Mapper — 只读 t_video
 */
@Mapper
public interface VideoMapper extends BaseMapper<Video> {

    /**
     * 排除已下发视频，分页查询，按播放量降序
     *
     * @param excludeIds 已下发视频ID集合（可为空）
     * @param offset     分页偏移
     * @param limit      每页数量
     * @return 视频列表
     */
    @Select("<script>" +
            "SELECT * FROM t_video WHERE status = 1" +
            "<if test='excludeIds != null and excludeIds.size() > 0'>" +
            " AND id NOT IN <foreach collection='excludeIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</if>" +
            " ORDER BY play_count DESC LIMIT #{offset}, #{limit}" +
            "</script>")
    List<Video> selectExcluding(@Param("excludeIds") List<Long> excludeIds,
                                 @Param("offset") int offset,
                                 @Param("limit") int limit);

    /**
     * 按播放量降序获取热门视频（Redis 降级用）
     */
    @Select("SELECT * FROM t_video WHERE status = 1 ORDER BY play_count DESC LIMIT #{limit}")
    List<Video> selectByPlayCountDesc(@Param("limit") int limit);
}
