package com.minispread.log.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.log.entity.LoginLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 登录日志 Mapper
 */
@Mapper
public interface LoginLogMapper extends BaseMapper<LoginLog> {

    /**
     * 批量插入登录日志（created_at 用消息上报时间，非 DB 默认值）
     */
    @Insert("<script>" +
            "INSERT INTO t_login_log (user_id, visitor_id, ip, created_at) VALUES " +
            "<foreach collection='list' item='e' separator=','>" +
            "(#{e.userId}, #{e.visitorId}, #{e.ip}, #{e.createdAt})" +
            "</foreach>" +
            "</script>")
    int batchInsert(@Param("list") List<LoginLog> list);
}
