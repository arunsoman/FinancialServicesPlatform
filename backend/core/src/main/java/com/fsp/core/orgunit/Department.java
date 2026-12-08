package com.fsp.core.orgunit;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "departments", schema = "engagement")
public class Department extends OrgUnit {
}
