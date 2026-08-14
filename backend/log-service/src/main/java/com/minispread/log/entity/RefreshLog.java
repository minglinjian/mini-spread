package com.minispread.log.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户下拉刷新日志 — 映射 t_refresh_log
 * 与视频无关，仅记录用户下拉刷新时间
 */
@Data
@NoArgsConstructor
@TableName("t_refresh_log")
public class RefreshLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /**
     * 访客ID（小程序端首次启动生成并持久化，BASE62 随机串）
     */
    private String visitorId;

    /**
     * 客户端IP（服务端从请求头解析）
     */
    private String ip;

    private LocalDateTime createdAt;

    public RefreshLog(Long userId, String visitorId, String ip) {
        this.userId = userId;
        this.visitorId = visitorId;
        this.ip = ip;
    }
}
