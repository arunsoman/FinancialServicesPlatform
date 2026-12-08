package com.fsp.core.backoffice;

import com.fsp.core.approval.ApprovalPeople;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The Back Office's own record of people (#21 ADR-0001 §8.2 step 3): {@code back_office.person_directory},
 * fed by Engagement's {@code Person.StateChanged} events ({@link PersonDirectoryProjection}). The Back
 * Office cannot read {@code engagement.persons}; its database role has no access to that schema.
 *
 * <p>Phase 5 replaces the checker flag from Engagement with {@code money_actors} and passkey
 * signatures: a PDP "allow" plus this flag will then be necessary but not sufficient.
 */
@Component
public class PersonDirectory implements ApprovalPeople {

    private final JdbcTemplate jdbc;

    public PersonDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isChecker(UUID personId) {
        if (personId == null) return false;
        List<Boolean> r = jdbc.queryForList(
            "SELECT is_checker AND status = 'ACTIVE' FROM back_office.person_directory WHERE id = ?", Boolean.class, personId);
        return !r.isEmpty() && Boolean.TRUE.equals(r.getFirst());
    }

    @Override
    public String username(UUID personId) {
        return column("username", personId).orElse(null);
    }

    public Optional<String> fullName(UUID personId) {
        return column("full_name", personId);
    }

    private Optional<String> column(String column, UUID personId) {
        if (personId == null) return Optional.empty();
        return jdbc.queryForList("SELECT " + column + " FROM back_office.person_directory WHERE id = ?", String.class, personId)
            .stream().filter(java.util.Objects::nonNull).findFirst();
    }
}
