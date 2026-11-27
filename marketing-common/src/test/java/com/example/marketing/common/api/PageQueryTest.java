package com.example.marketing.common.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PageQueryTest {

    @Test
    void clampsPageAndSize() {
        assertThat(PageQuery.of(null, null)).isEqualTo(new PageQuery(1, PageQuery.DEFAULT_SIZE));
        assertThat(PageQuery.of(0, 1000)).isEqualTo(new PageQuery(1, PageQuery.MAX_SIZE));
        assertThat(PageQuery.of(3, 10).offset()).isEqualTo(20);
    }

    @Test
    void pageResultMapsItems() {
        PageResult<Integer> page = new PageResult<>(List.of(1, 2), 12, 2, 2);

        assertThat(page.map(String::valueOf)).isEqualTo(new PageResult<>(List.of("1", "2"), 12, 2, 2));
    }
}
