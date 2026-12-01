package org.openphc.nextstep.registry.member;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Search and open through member.search_members() and member.open_member() from nextstep-database.
 * Those functions enforce the reach (district for facility staff, mapped members for an ASHA) and
 * write the audit rows, so this class only sets the caller's scope first, in the same transaction.
 */
@Service
@Transactional
public class MemberService {

    public record SearchResult(UUID id, String name, String relativeName, String sex, Short ageYears,
                               String mobileLocal, String village, boolean isResident) {}

    public record Member(UUID id, String name, String nameLocal, String relativeName, String sex, LocalDate dob,
                         Short ageYears, LocalDate ageRecordedOn, String mobileLocal, String mobileRelation,
                         boolean isResident, UUID locationId, String village, UUID registeredFacilityId, String status) {}

    private final JdbcClient jdbc;

    MemberService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<SearchResult> search(UUID userId, String query, int limit) {
        applyScope(userId);
        return jdbc.sql("""
                SELECT id, name, relative_name, sex, age_years, mobile_local, village, is_resident
                FROM member.search_members(?, ?)""")
                .params(query, limit).query(SearchResult.class).list();
    }

    public Optional<Member> open(UUID userId, UUID memberId, String foundBy) {
        applyScope(userId);
        return jdbc.sql("""
                SELECT m.id, m.name, m.name_local, m.relative_name, m.sex, m.dob, m.age_years, m.age_recorded_on,
                       m.mobile_local, m.mobile_relation, m.is_resident, m.location_id, l.name AS village,
                       m.registered_facility_id, m.status
                FROM member.open_member(?, ?) m
                LEFT JOIN masterdata.location l ON l.id = m.location_id""")
                .params(memberId, foundBy).query(Member.class).optional();
    }

    // shortcut: works out the scope on every call; cache it per user (as the DB design suggests) if profiling shows it matters.
    private void applyScope(UUID userId) {
        jdbc.sql("""
                SELECT masterdata.apply_scope(s.location_ids, s.facility_ids, ?, s.search_location_ids, s.search_facility_ids)
                FROM masterdata.user_scope(?) s""")
                .params(userId, userId).query().singleRow();
    }
}
