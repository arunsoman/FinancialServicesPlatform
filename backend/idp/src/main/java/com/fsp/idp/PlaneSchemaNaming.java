package com.fsp.idp;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl;

/**
 * Maps the entities' customer-IdP schemas onto the staff IdP's own schema (#21 Phase 4).
 *
 * <p>The IdP entities name the customer IdP's schemas ({@code idp_customer}, and {@code engagement}
 * for persons and tenants). The staff build ({@link IdpPlane#WORKFORCE}) keeps its own copy of every
 * table in {@code idp_workforce}. Its role cannot even see the customer schemas, so a staff
 * password hash never sits where the customer IdP or Engagement can read it.
 */
public class PlaneSchemaNaming extends PhysicalNamingStrategySnakeCaseImpl {

    @Override
    public Identifier toPhysicalSchemaName(Identifier name, JdbcEnvironment env) {
        if (name != null && IdpPlane.current().workforce()) {
            return Identifier.toIdentifier("idp_workforce");
        }
        return super.toPhysicalSchemaName(name, env);
    }
}
