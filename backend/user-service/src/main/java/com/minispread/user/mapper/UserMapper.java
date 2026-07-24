package com.minispread.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minispread.user.entity.User;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户 Mapper — MyBatis-Plus BaseMapper 提供通用 CRUD
 */
@Mapper
public interface UserMapper extends BaseMapper<User> {
}
