package com.example.marketing.common.es;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class EsIndexNamesTest {

    @Test
    void namesFollowTheConvention() {
        assertThat(EsIndexNames.physical("mkt_user_profile", 1)).isEqualTo("mkt_user_profile_v1");
        assertThat(EsIndexNames.rebuild("mkt_user_profile", 2, Instant.parse("2026-11-28T09:30:05Z")))
                .isEqualTo("mkt_user_profile_v2_20261128093005");
        assertThat(EsIndexNames.rebuildAlias("mkt_user_profile")).isEqualTo("mkt_user_profile_rebuild");
    }

    @Test
    void versionIsReadOnlyFromIndicesOfTheAlias() {
        assertThat(EsIndexNames.versionOf("mkt_user_profile", "mkt_user_profile_v3")).hasValue(3);
        assertThat(EsIndexNames.versionOf("mkt_user_profile", "mkt_user_profile_v12_20261128093005")).hasValue(12);
        assertThat(EsIndexNames.versionOf("mkt_user_profile", "mkt_user_profile_rebuild")).isEmpty();
        assertThat(EsIndexNames.versionOf("mkt_user", "mkt_user_profile_v1")).isEmpty();
        assertThat(EsIndexNames.versionOf("mkt_user_profile", "mkt_user_profile_v1_2026")).isEmpty();
    }

    @Test
    void definitionLoadsTheMappingVersionAndRequiresStrictMappings() {
        EsIndexDefinition definition = EsIndexDefinition.load("mkt_test_doc");
        assertThat(definition.version()).isEqualTo(1);
        assertThat(definition.physicalIndex()).isEqualTo("mkt_test_doc_v1");
        assertThat(definition.refreshInterval()).isEqualTo("1s");

        assertThatThrownBy(() -> new EsIndexDefinition("Bad-Alias", 1, "{}", "1s"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EsIndexDefinition("mkt_test_doc", 0, "{}", "1s"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
