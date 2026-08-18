package com.minispread.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户实体 — 映射 t_user 表
 */
@Data
@TableName("t_user")
public class User {

    /**
     * 用户ID，自增主键
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 微信 openId（服务端 jscode2session 换取的真实 openId）
     */
    private String openId;

    /**
     * 昵称
     */
    private String nickName;

    /**
     * 头像URL
     */
    private String avatarUrl;

    /**
     * 注册时间
     */
    private LocalDateTime createdAt;
}
