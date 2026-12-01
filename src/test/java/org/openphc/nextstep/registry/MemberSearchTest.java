package org.openphc.nextstep.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.nimbusds.jose.util.JSONObjectUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Search and open on PostgreSQL 18 with the real nextstep-database v0.5 schema. The service
 * connects as a login role inside nextstep_app, so row-level security and the grants apply.
 *
 * Fixture: district D1 has villages V1 (covered by PHC P1) and V2 (covered by PHC P2); district
 * D2 has village V3 (PHC P3). The ANM works at P1. The ASHA is mapped to Pooja Devi only.
 */
@SpringBootTest
@AutoConfigureMockMvc
class MemberSearchTest {

    static final Path SCHEMA = Path.of(System.getenv().getOrDefault("NEXTSTEP_DATABASE_DIR", "../nextstep-database/v0.5"));

    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

    static {
        for (String file : new String[] {"001_schema.sql", "002_scope_and_rls.sql", "003_reference_data.sql"}) {
            Path sql = SCHEMA.resolve(file);
            if (!Files.exists(sql)) throw new IllegalStateException("Schema not found: " + sql.toAbsolutePath()
                    + ". Clone openphc/nextstep-database next to this repo or set NEXTSTEP_DATABASE_DIR.");
            postgres.withCopyFileToContainer(MountableFile.forHostPath(sql), "/docker-entrypoint-initdb.d/" + file);
        }
        postgres.start();
        admin().sql("CREATE ROLE registry_app LOGIN PASSWORD 'test' IN ROLE nextstep_app").update();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "registry_app");
        registry.add("spring.datasource.password", () -> "test");
    }

    /** Superuser connection for seeding only; the service never uses it. */
    static JdbcClient admin() {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(postgres.getJdbcUrl());
        ds.setUser(postgres.getUsername());
        ds.setPassword(postgres.getPassword());
        return JdbcClient.create((DataSource) ds);
    }

    static UUID anm;
    static UUID asha;
    static UUID poojaDevi;   // V1, mapped to the ASHA
    static UUID pujaKumari;  // V2, same district
    static UUID poojaRani;   // V3, other district

    @BeforeAll
    static void seed() {
        JdbcClient db = admin();
        UUID state = location(db, "STATE", null, "State");
        UUID d1 = location(db, "DISTRICT", state, "District One");
        UUID d2 = location(db, "DISTRICT", state, "District Two");
        UUID v1 = location(db, "VILLAGE", d1, "Village One");
        UUID v2 = location(db, "VILLAGE", d1, "Village Two");
        UUID v3 = location(db, "VILLAGE", d2, "Village Three");
        UUID p1 = facility(db, "PHC One", v1);
        UUID p2 = facility(db, "PHC Two", v2);
        UUID p3 = facility(db, "PHC Three", v3);

        anm = user(db, "+919800000001", "ANM", p1);
        asha = user(db, "+919800000002", "ASHA", p1);
        poojaDevi = member(db, "Pooja Devi", "+919811100001", v1, p1);
        pujaKumari = member(db, "Puja Kumari", "+919811100002", v2, p2);
        poojaRani = member(db, "Pooja Rani", "+919811100003", v3, p3);
        db.sql("INSERT INTO member.member_user (member_id, user_id) VALUES (?, ?)").params(poojaDevi, asha).update();
    }

    @Autowired MockMvcTester mvc;

    @BeforeEach
    void clearAudit() {
        admin().sql("TRUNCATE audit.member_access").update();
    }

    @Test
    void facilityStaffFindMembersAnywhereInTheirDistrictButNotBeyond() throws Exception {
        assertThat(ids(search(anm, Map.of("name", "poo")))).contains(poojaDevi).doesNotContain(poojaRani);
        assertThat(ids(search(anm, Map.of("name", "puja")))).contains(pujaKumari);
    }

    @Test
    void anAshaFindsOnlyTheMembersMappedToHer() throws Exception {
        assertThat(ids(search(asha, Map.of("name", "poo")))).containsExactly(poojaDevi);
        assertThat(ids(search(asha, Map.of("name", "puja")))).doesNotContain(pujaKumari);
    }

    @Test
    void phoneSearchMatchesADigitPrefix() throws Exception {
        assertThat(ids(search(anm, Map.of("phone", "98111000")))).containsExactlyInAnyOrder(poojaDevi, pujaKumari);
    }

    @Test
    void openingAMemberInReachGivesHerDetailsAndOutsideReachIsNotFound() throws Exception {
        MvcTestResult inReach = mvc.get().uri("/api/members/{id}?foundBy=name", pujaKumari).with(as(anm)).exchange();
        assertThat(inReach).hasStatusOk();
        assertThat(json(inReach)).containsEntry("name", "Puja Kumari").containsEntry("village", "Village Two");

        assertError(mvc.get().uri("/api/members/{id}", poojaRani).with(as(anm)).exchange(), 404, "MEMBER_NOT_FOUND");
        assertError(mvc.get().uri("/api/members/{id}", pujaKumari).with(as(asha)).exchange(), 404, "MEMBER_NOT_FOUND");
    }

    @Test
    void everySearchAndOpenIsAuditedWithHowSheWasFound() throws Exception {
        search(anm, Map.of("name", "poo"));
        search(anm, Map.of("phone", "981110"));
        mvc.get().uri("/api/members/{id}?foundBy=phone", poojaDevi).with(as(anm)).exchange();

        List<String> audit = admin().sql("SELECT action || ':' || found_by FROM audit.member_access ORDER BY id")
                .query(String.class).list();
        assertThat(audit).containsExactly("search:name", "search:phone", "read:phone");
    }

    @Test
    void badQueriesAreValidationErrors() throws Exception {
        for (Map<String, Object> q : List.<Map<String, Object>>of(Map.of("name", "po"), Map.of("name", "123"), Map.of("phone", "98"),
                Map.of("phone", "98a"), Map.of("name", "poo", "phone", "981"), Map.of(), Map.of("name", "poo", "limit", 51))) {
            assertError(search(anm, q), 400, "VALIDATION_FAILED");
        }
        for (String foundBy : List.of("guess", "qr")) {
            assertError(mvc.get().uri("/api/members/{id}?foundBy=" + foundBy, poojaDevi).with(as(anm)).exchange(), 400, "VALIDATION_FAILED");
        }
    }

    @Test
    void noTokenMeansUnauthenticatedAndHealthStaysOpen() throws Exception {
        assertError(mvc.post().uri("/api/members/search").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"poo\"}").exchange(), 401, "UNAUTHENTICATED");
        assertThat(mvc.get().uri("/actuator/health/readiness").exchange()).hasStatusOk();
    }

    // --- helpers ---

    private MvcTestResult search(UUID user, Map<String, Object> body) {
        return mvc.post().uri("/api/members/search").with(as(user)).contentType(MediaType.APPLICATION_JSON)
                .content(JSONObjectUtils.toJSONString(body)).exchange();
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor as(UUID user) {
        return jwt().jwt(j -> j.subject(user.toString()));
    }

    @SuppressWarnings("unchecked")
    private static List<UUID> ids(MvcTestResult result) throws Exception {
        assertThat(result).hasStatusOk();
        List<Object> members = (List<Object>) json(result).get("members");
        return members.stream().map(m -> UUID.fromString((String) ((Map<String, Object>) m).get("id"))).toList();
    }

    private static Map<String, Object> json(MvcTestResult result) throws Exception {
        return JSONObjectUtils.parse(result.getResponse().getContentAsString());
    }

    private static void assertError(MvcTestResult result, int status, String exception) throws Exception {
        assertThat(result).hasStatus(status);
        assertThat(json(result)).containsEntry("exception", exception);
    }

    private static UUID location(JdbcClient db, String type, UUID parent, String name) {
        return db.sql("""
                INSERT INTO masterdata.location (location_type_id, parent_id, name)
                SELECT id, ?, ? FROM masterdata.location_type WHERE code = ? RETURNING id""")
                .params(parent, name, type).query(UUID.class).single();
    }

    private static UUID facility(JdbcClient db, String name, UUID covers) {
        UUID id = db.sql("""
                INSERT INTO masterdata.facility (facility_type_id, name)
                SELECT id, ? FROM masterdata.facility_type WHERE code = 'PHC' RETURNING id""")
                .param(name).query(UUID.class).single();
        db.sql("INSERT INTO masterdata.location_facility (location_id, facility_id) VALUES (?, ?)").params(covers, id).update();
        return id;
    }

    private static UUID user(JdbcClient db, String phone, String role, UUID facility) {
        UUID id = db.sql("INSERT INTO masterdata.app_user (name, phone) VALUES (?, ?) RETURNING id")
                .params(role + " test", phone).query(UUID.class).single();
        db.sql("INSERT INTO masterdata.user_role (user_id, role_id) SELECT ?, id FROM masterdata.role WHERE code = ?")
                .params(id, role).update();
        db.sql("INSERT INTO masterdata.user_facility (user_id, facility_id) VALUES (?, ?)").params(id, facility).update();
        return id;
    }

    private static UUID member(JdbcClient db, String name, String mobile, UUID village, UUID facility) {
        return db.sql("""
                INSERT INTO member.member (name, sex, age_years, age_recorded_on, mobile, location_id,
                                           registered_facility_id, source)
                VALUES (?, 'F', 25, current_date, ?, ?, ?, 'synthetic') RETURNING id""")
                .params(name, mobile, village, facility).query(UUID.class).single();
    }
}
