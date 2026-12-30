package com.guide.common.config;

import com.guide.common.entity.BaseEntity;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class MybatisMetaHandlerTest {

    @Test
    void refreshesLoadedTimestampWithoutChangingCreationTime() {
        BaseEntity row = new BaseEntity() {};
        LocalDateTime old = LocalDateTime.of(2020, 1, 1, 0, 0);
        row.setCreatedAt(old);
        row.setUpdatedAt(old);

        LocalDateTime before = LocalDateTime.now();
        new MybatisMetaHandler().updateFill(SystemMetaObject.forObject(row));

        assertThat(row.getUpdatedAt()).isBetween(before, LocalDateTime.now());
        assertThat(row.getCreatedAt()).isEqualTo(old);
    }
}
