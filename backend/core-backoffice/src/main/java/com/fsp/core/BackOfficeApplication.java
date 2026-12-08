package com.fsp.core;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * core-backoffice — the Back Office trust plane (#21 ADR-0001): ledger, journals, books, bank
 * accounts, invoices and SKU orders, with their own approvals, audit, outbox and idempotency in the
 * {@code back_office} schema. It reaches only its own schema, TigerBeetle, EMI, and core's PDP.
 */
@SpringBootApplication
@EnableScheduling
public class BackOfficeApplication {

    public static void main(String[] args) {
        SpringApplication.run(BackOfficeApplication.class, args);
    }
}
