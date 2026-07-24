package com.minispread.admin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.admin.entity.Video;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 视频 Mapper — MyBatis-Plus BaseMapper 提供通用 CRUD
 */
@Mapper
public interface VideoMapper extends BaseMapper<Video> {

    /**
     * 分页搜索视频
     * 关键词可匹配 ID（CAST 为字符串精确匹配）或标题模糊匹配
     * 按 created_at 倒序
     */
    @Select("<script>" +
        "SELECT * FROM t_video " +
        "<where>" +
        "  <if test='keyword != null and keyword != \"\"'>" +
        "    AND (CAST(id AS CHAR) = #{keyword} OR title LIKE CONCAT('%', #{keyword}, '%'))" +
        "  </if>" +
        "</where>" +
        "ORDER BY created_at DESC " +
        "LIMIT #{offset}, #{size}" +
        "</script>")
    List<Video> selectPageWithSearch(
            @Param("keyword") String keyword,
            @Param("offset") long offset,
            @Param("size") long size);

    /**
     * 搜索条件下的总数
     */
    @Select("<script>" +
        "SELECT COUNT(*) FROM t_video " +
        "<where>" +
        "  <if test='keyword != null and keyword != \"\"'>" +
        "    AND (CAST(id AS CHAR) = #{keyword} OR title LIKE CONCAT('%', #{keyword}, '%'))" +
        "  </if>" +
        "</where>" +
        "</script>")
    long countWithSearch(@Param("keyword") String keyword);
}
