package com.fsp.core.identity;

import com.fsp.core.approval.ApprovalPeople;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Engagement answer to the approval framework's questions about people: the persons table. */
@Component
public class PersonApprovalPeople implements ApprovalPeople {

    private final PersonRepository persons;

    public PersonApprovalPeople(PersonRepository persons) {
        this.persons = persons;
    }

    @Override
    public boolean isChecker(UUID personId) {
        return personId != null && persons.findById(personId).map(p -> p.isChecker).orElse(false);
    }

    @Override
    public String username(UUID personId) {
        return personId == null ? null : persons.findById(personId).map(p -> p.username).orElse(null);
    }
}
