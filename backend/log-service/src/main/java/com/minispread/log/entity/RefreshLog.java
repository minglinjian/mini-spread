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

    private LocalDateTime createdAt;

    public RefreshLog(Long userId) {
        this.userId = userId;
    }
}
