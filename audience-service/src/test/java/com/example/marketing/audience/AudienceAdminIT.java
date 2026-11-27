package com.example.marketing.audience;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.audience.support.Api;
import com.example.marketing.audience.support.Api.Response;
import com.example.marketing.audience.support.IntegrationTestBase;
import com.example.marketing.audience.support.TestUsers;
import com.example.marketing.audience.support.TestUsers.Profile;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * Tags, custom values, audience CRUD, versioning, references and import (PRD AUD-001, 004~006, 010, 011, 6.9.4).
 */
class AudienceAdminIT extends IntegrationTestBase {

    private static final String AUDIENCES = "/api/v1/admin/audiences";

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;

    private Api api;

    @BeforeEach
    void setUp() {
        api = new Api(rest);
    }

    private static String unique(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static Map<String, Object> cityRule(String city) {
        return Map.of("type", "ATTRIBUTE", "tag", "city", "operator", "EQ", "value", city);
    }

    private Response createAudience(String type, Map<String, Object> ruleTree) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", unique("aud"));
        body.put("type", type);
        body.put("ruleTree", ruleTree);
        return api.operator(HttpMethod.POST, AUDIENCES, body);
    }

    @Test
    void builtinTagsAreSeededWithTheirOperators() {
        Response tags = api.operator(HttpMethod.GET, "/api/v1/admin/tags?category=ATTRIBUTE", null);
        List<String> codes = tags.read("$.data[*].code");
        assertThat(codes).contains("member_level", "gender", "age", "city", "register_date", "is_new_customer",
                "total_order_count");
        Response behavior = api.operator(HttpMethod.GET, "/api/v1/admin/tags?category=BEHAVIOR", null);
        assertThat(behavior.<List<String>>read("$.data[*].code")).containsExactlyInAnyOrder("page_view", "cart_add",
                "order_paid", "login", "campaign_participated");

        Response level = api.operator(HttpMethod.GET, "/api/v1/admin/tags/member_level", null);
        assertThat(level.<List<String>>read("$.data.operators")).contains("GTE", "IN");
        assertThat(level.<List<String>>read("$.data.enumValues")).containsExactly("NORMAL", "SILVER", "GOLD",
                "PLATINUM");
        assertThat(api.operator(HttpMethod.GET, "/api/v1/admin/tags/no_such_tag", null).code()).isEqualTo(20001);
    }

    @Test
    void customTagsAndTheirValues() {
        String code = unique("segment");
        Map<String, Object> create = Map.of("code", code, "name", "分群", "dataType", "ENUM",
                "enumValues", List.of("A", "B"));
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/tags", create).status())
                .as("creating tags needs ADMIN").isEqualTo(403);
        assertThat(api.admin(HttpMethod.POST, "/api/v1/admin/tags", "ADMIN", create).status()).isEqualTo(200);
        assertThat(api.admin(HttpMethod.POST, "/api/v1/admin/tags", "ADMIN", create).code()).isEqualTo(20002);

        // options can only be appended
        Response reordered = api.admin(HttpMethod.PUT, "/api/v1/admin/tags/" + code, "ADMIN",
                Map.of("name", "分群", "enumValues", List.of("B", "A")));
        assertThat(reordered.code()).isEqualTo(90000);
        Response appended = api.admin(HttpMethod.PUT, "/api/v1/admin/tags/" + code, "ADMIN",
                Map.of("name", "分群 v2", "enumValues", List.of("A", "B", "C")));
        assertThat(appended.<List<String>>read("$.data.enumValues")).containsExactly("A", "B", "C");

        // built-in tags: name and description only
        assertThat(api.admin(HttpMethod.PUT, "/api/v1/admin/tags/member_level", "ADMIN",
                Map.of("name", "等級", "status", "DISABLED")).code()).isEqualTo(20004);
        assertThat(api.admin(HttpMethod.PUT, "/api/v1/admin/tags/member_level", "ADMIN",
                Map.of("name", "會員等級")).status()).isEqualTo(200);

        long userId = TestUsers.newRange();
        TestUsers.insertProfiles(jdbc, List.of(new Profile(userId, "GOLD", "台中市", null,
                Instant.now().minus(Duration.ofDays(3)), 0)));
        List<Map<String, Object>> bad = List.of(Map.of("userId", Long.toString(userId), "value", "Z"));
        Response invalid = api.admin(HttpMethod.PUT, "/api/v1/admin/tags/" + code + "/values", "ADMIN", bad);
        assertThat(invalid.code()).isEqualTo(20005);
        assertThat(invalid.<String>read("$.data[0].field")).isEqualTo("values[0].value");

        List<Map<String, Object>> tooMany = new ArrayList<>();
        for (int i = 0; i < 1001; i++) {
            tooMany.add(Map.of("userId", Long.toString(userId + i), "value", "A"));
        }
        assertThat(api.admin(HttpMethod.PUT, "/api/v1/admin/tags/" + code + "/values", "ADMIN", tooMany).code())
                .isEqualTo(20031);

        assertThat(api.admin(HttpMethod.PUT, "/api/v1/admin/tags/" + code + "/values", "ADMIN",
                List.of(Map.of("userId", Long.toString(userId), "value", "C"))).<Integer>read("$.data.written"))
                .isEqualTo(1);
        Response tags = api.operator(HttpMethod.GET, "/api/v1/admin/users/" + userId + "/tags", null);
        assertThat(tags.<String>read("$.data.tags." + code)).isEqualTo("C");
        assertThat(tags.<String>read("$.data.tags.member_level")).isEqualTo("GOLD");
        assertThat(tags.<Boolean>read("$.data.tags.is_new_customer")).isTrue();
        assertThat(tags.<List<String>>read("$.data.behavior[*].eventType")).hasSize(5);

        // null removes the value
        Map<String, Object> remove = new LinkedHashMap<>();
        remove.put("userId", Long.toString(userId));
        remove.put("value", null);
        api.admin(HttpMethod.PUT, "/api/v1/admin/tags/" + code + "/values", "ADMIN", List.of(remove));
        assertThat(api.operator(HttpMethod.GET, "/api/v1/admin/users/" + userId + "/tags", null)
                .<Map<String, Object>>read("$.data.tags")).doesNotContainKey(code);
    }

    @Test
    void invalidRuleTreesAreRejectedWithNodePaths() {
        Map<String, Object> tree = Map.of("type", "AND", "children", List.of(
                Map.of("type", "ATTRIBUTE", "tag", "city", "operator", "GT", "value", "x"),
                Map.of("type", "OR", "children", List.of(
                        Map.of("type", "BEHAVIOR", "eventType", "LOGIN", "windowDays", 0, "aggregation", "COUNT",
                                "operator", "GTE", "value", 1)))));
        Response invalid = createAudience("DYNAMIC", tree);
        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.code()).isEqualTo(20003);
        assertThat(invalid.<List<String>>read("$.data[*].path")).containsExactly("children[0]",
                "children[1].children[0]");
        assertThat(invalid.<String>read("$.data[0].message")).isEqualTo("operator GT not allowed for STRING");
    }

    @Test
    void ruleChangesCreateImmutableVersions() {
        Response created = createAudience("DYNAMIC", cityRule("台北市"));
        assertThat(created.status()).as(created.toString()).isEqualTo(200);
        String id = created.id();
        assertThat(created.<Integer>read("$.data.audience.currentVersion")).isEqualTo(1);
        assertThat(created.<String>read("$.data.ruleTree.value")).isEqualTo("台北市");
        assertThat(created.<Map<String, Object>>read("$.data.ruleTree")).as("absent fields are left out")
                .doesNotContainKeys("children", "values", "eventType");

        api.operator(HttpMethod.PUT, AUDIENCES + "/" + id, Map.of("name", "改名", "ruleTree", cityRule("新北市")));
        Response renamedOnly = api.operator(HttpMethod.PUT, AUDIENCES + "/" + id, Map.of("name", "再改名"));
        assertThat(renamedOnly.<Integer>read("$.data.audience.currentVersion")).as("no rule, no new version")
                .isEqualTo(2);

        Response versions = api.operator(HttpMethod.GET, AUDIENCES + "/" + id + "/versions", null);
        assertThat(versions.<List<Integer>>read("$.data[*].versionNo")).containsExactly(2, 1);
        assertThat(api.operator(HttpMethod.GET, AUDIENCES + "/" + id + "/versions/1", null)
                .<String>read("$.data.ruleTree.value")).isEqualTo("台北市");
        assertThat(api.operator(HttpMethod.GET, AUDIENCES + "/" + id + "/versions/9", null).code()).isEqualTo(20013);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audience_version WHERE audience_id = ?", Integer.class,
                Long.parseLong(id))).isEqualTo(2);

        Response list = api.operator(HttpMethod.GET, AUDIENCES + "?type=DYNAMIC&keyword=再改名", null);
        assertThat(list.<List<String>>read("$.data.items[*].id")).contains(id);
    }

    @Test
    void referencesLockVersionsAndBlockDeletion() {
        String dynamic = createAudience("DYNAMIC", cityRule("嘉義市")).id();
        Response lock = api.internal(HttpMethod.POST, "/internal/v1/audiences/" + dynamic + "/references",
                Map.of("refType", "CAMPAIGN", "refId", "1855000000000000101"));
        assertThat(lock.<String>read("$.data.audienceType")).isEqualTo("DYNAMIC");
        assertThat(lock.<Integer>read("$.data.versionNo")).isEqualTo(1);

        // new versions do not move existing references
        api.operator(HttpMethod.PUT, AUDIENCES + "/" + dynamic, Map.of("name", "x", "ruleTree", cityRule("台南市")));
        Response refs = api.operator(HttpMethod.GET, AUDIENCES + "/" + dynamic + "/references", null);
        assertThat(refs.<Integer>read("$.data[0].versionNo")).isEqualTo(1);
        assertThat(api.operator(HttpMethod.GET, AUDIENCES + "/" + dynamic, null)
                .<Integer>read("$.data.activeReferences")).isEqualTo(1);

        assertThat(api.operator(HttpMethod.DELETE, AUDIENCES + "/" + dynamic, null).code()).isEqualTo(20012);

        // disabled: existing references stay, new ones are refused
        api.operator(HttpMethod.POST, AUDIENCES + "/" + dynamic + "/disable", null);
        assertThat(api.internal(HttpMethod.POST, "/internal/v1/audiences/" + dynamic + "/references",
                Map.of("refType", "REACH_TASK", "refId", "1858000000000000001")).code()).isEqualTo(20011);
        api.operator(HttpMethod.POST, AUDIENCES + "/" + dynamic + "/enable", null);

        assertThat(api.internal(HttpMethod.DELETE, "/internal/v1/audiences/" + dynamic
                + "/references/CAMPAIGN/1855000000000000101", null).status()).isEqualTo(200);
        assertThat(api.internal(HttpMethod.DELETE, "/internal/v1/audiences/" + dynamic
                + "/references/CAMPAIGN/1855000000000000101", null).status()).as("idempotent").isEqualTo(200);
        assertThat(api.operator(HttpMethod.DELETE, AUDIENCES + "/" + dynamic, null).status()).isEqualTo(200);
        assertThat(api.operator(HttpMethod.GET, AUDIENCES + "/" + dynamic, null).code()).isEqualTo(20010);

        // STATIC audiences need a completed snapshot before they can be referenced
        String staticId = createAudience("STATIC", cityRule("嘉義市")).id();
        assertThat(api.internal(HttpMethod.POST, "/internal/v1/audiences/" + staticId + "/references",
                Map.of("refType", "CAMPAIGN", "refId", "1855000000000000102")).code()).isEqualTo(20021);
    }

    @Test
    void createWithIdempotencyKeyRunsOnce() {
        Map<String, String> key = Map.of("Idempotency-Key", "aud-" + UUID.randomUUID());
        Map<String, Object> body = Map.of("name", unique("idem"), "type", "DYNAMIC", "ruleTree", cityRule("基隆市"));
        Response first = api.admin(HttpMethod.POST, AUDIENCES, "OPERATOR", body, key);
        Response second = api.admin(HttpMethod.POST, AUDIENCES, "OPERATOR", body, key);
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audience WHERE name = ?", Integer.class,
                body.get("name"))).isEqualTo(1);
    }

    @Test
    void importCreatesAStaticAudienceWithACompletedSnapshot() {
        long base = TestUsers.newRange();
        String csv = "userId\n" + base + "\n" + (base + 1) + "\n\n" + (base + 2) + "\n" + base + "\n";
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("name", unique("import"));
        form.add("file", new ByteArrayResource(csv.getBytes()) {
            @Override
            public String getFilename() {
                return "ids.csv";
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.set("X-Admin-Id", "op-1");
        headers.set("X-Admin-Role", "OPERATOR");
        Response imported = api.exchange(HttpMethod.POST, AUDIENCES + "/import", new HttpEntity<>(form, headers));

        assertThat(imported.status()).as(imported.toString()).isEqualTo(200);
        assertThat(imported.<String>read("$.data.audience.origin")).isEqualTo("IMPORT");
        assertThat(imported.<String>read("$.data.latestSnapshot.status")).isEqualTo("COMPLETED");
        assertThat(imported.<Integer>read("$.data.latestSnapshot.totalCount")).isEqualTo(3);
        String id = imported.id();

        Response match = api.operator(HttpMethod.POST, AUDIENCES + "/" + id + "/match",
                Map.of("userIds", List.of(Long.toString(base), Long.toString(base + 3))));
        assertThat(match.<List<String>>read("$.data.matchedUserIds")).containsExactly(Long.toString(base));
        assertThat(api.operator(HttpMethod.PUT, AUDIENCES + "/" + id, Map.of("name", "x", "ruleTree",
                cityRule("x"))).code()).as("imported audiences have no rules").isEqualTo(20014);

        MultiValueMap<String, Object> badForm = new LinkedMultiValueMap<>();
        badForm.add("name", unique("bad"));
        badForm.add("file", new ByteArrayResource("1\nabc\n".getBytes()) {
            @Override
            public String getFilename() {
                return "bad.csv";
            }
        });
        Response bad = api.exchange(HttpMethod.POST, AUDIENCES + "/import", new HttpEntity<>(badForm, headers));
        assertThat(bad.code()).isEqualTo(20030);
        assertThat(bad.<String>read("$.data[0].field")).isEqualTo("line 2");
    }
}
