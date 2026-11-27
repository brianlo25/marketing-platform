package com.example.marketing.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MaskUtilsTest {

    @Test
    void masksPhone() {
        assertThat(MaskUtils.phone("0912345678")).isEqualTo("0912***678");
        assertThat(MaskUtils.phone("12345")).isEqualTo("***");
        assertThat(MaskUtils.phone(null)).isNull();
    }

    @Test
    void masksEmail() {
        assertThat(MaskUtils.email("alice@example.com")).isEqualTo("a***@example.com");
        assertThat(MaskUtils.email("@example.com")).isEqualTo("***");
        assertThat(MaskUtils.email("no-at-sign")).isEqualTo("***");
        assertThat(MaskUtils.email("")).isEmpty();
    }
}
