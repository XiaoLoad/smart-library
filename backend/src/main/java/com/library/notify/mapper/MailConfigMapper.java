package com.library.notify.mapper;

import com.library.notify.entity.MailConfig;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface MailConfigMapper {
    MailConfig selectOne();

    int update(MailConfig config);
}
