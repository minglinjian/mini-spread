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
     * 支持按 ID 精确匹配、标题模糊搜索、分类精确匹配、状态过滤，
     * 按 created_at 倒序，同秒并列时按 id 倒序（保证 LIMIT 翻页稳定不重不漏）
     */
    @Select("<script>" +
        "SELECT * FROM t_video_info " +
        "<where>" +
        "  <if test='id != null'>" +
        "    AND id = #{id}" +
        "  </if>" +
        "  <if test='title != null and title != \"\"'>" +
        "    AND title LIKE CONCAT('%', #{title}, '%')" +
        "  </if>" +
        "  <if test='cate != null and cate != \"\"'>" +
        "    AND cate = #{cate}" +
        "  </if>" +
        "  <if test='status != null'>" +
        "    AND status = #{status}" +
        "  </if>" +
        "</where>" +
        "ORDER BY created_at DESC, id DESC " +
        "LIMIT #{offset}, #{size}" +
        "</script>")
    List<Video> selectPageWithSearch(
            @Param("id") Long id,
            @Param("title") String title,
            @Param("cate") String cate,
            @Param("status") Integer status,
            @Param("offset") long offset,
            @Param("size") long size);

    /**
     * 搜索条件下的总数
     */
    @Select("<script>" +
        "SELECT COUNT(*) FROM t_video_info " +
        "<where>" +
        "  <if test='id != null'>" +
        "    AND id = #{id}" +
        "  </if>" +
        "  <if test='title != null and title != \"\"'>" +
        "    AND title LIKE CONCAT('%', #{title}, '%')" +
        "  </if>" +
        "  <if test='cate != null and cate != \"\"'>" +
        "    AND cate = #{cate}" +
        "  </if>" +
        "  <if test='status != null'>" +
        "    AND status = #{status}" +
        "  </if>" +
        "</where>" +
        "</script>")
    long countWithSearch(
            @Param("id") Long id,
            @Param("title") String title,
            @Param("cate") String cate,
            @Param("status") Integer status);
}
