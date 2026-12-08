package com.fsp.plugin.kyc.service;

import com.fsp.plugin.kyc.api.ApiProblemException;
import com.fsp.plugin.kyc.api.KycDtos;
import com.fsp.plugin.kyc.domain.IdempotencyRecord;
import com.fsp.plugin.kyc.domain.KycCase;
import com.fsp.plugin.kyc.repository.IdempotencyRecordRepository;
import com.fsp.plugin.kyc.repository.KycCaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KycCustomerOnboardingTest {

    private static final KycDtos.AddressRequest HOME =
        new KycDtos.AddressRequest("12 Main Street", "Windhoek", "KHOMAS", "10001");

    @Test
    void persistsAndReturnsCustomerIdDetailsWithoutRewritingThem() {
        UUID owner = UUID.randomUUID();
        UUID maker = UUID.randomUUID();
        UUID person = UUID.randomUUID();
        UUID approval = UUID.randomUUID();
        KycCaseRepository cases = mock(KycCaseRepository.class);
        KycCaseService caseService = mock(KycCaseService.class);
        IdempotencyRecordRepository idempotency = mock(IdempotencyRecordRepository.class);
        ScreeningService screening = mock(ScreeningService.class);
        CoreClient core = mock(CoreClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
            .thenAnswer(invocation -> new SimpleTransactionStatus());
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        AtomicReference<KycCase> saved = new AtomicReference<>();
        when(cases.saveAndFlush(any(KycCase.class))).thenAnswer(invocation -> {
            KycCase value = invocation.getArgument(0);
            saved.set(value);
            return value;
        });
        when(cases.findById(any(UUID.class))).thenAnswer(invocation -> Optional.ofNullable(saved.get()));
        when(cases.save(any(KycCase.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(idempotency.findByPersonIdAndRequestKey(maker, "customer-1")).thenReturn(Optional.empty());
        when(jdbc.queryForObject(any(String.class), eq(Boolean.class), eq(owner), eq("john@example.com")))
            .thenReturn(false);
        when(jdbc.queryForObject("SELECT nextval('kyc_case_no_seq')", Long.class)).thenReturn(1L);
        when(core.createCustomer(eq(owner), any(Map.class), eq("actor-assertion"), any(String.class)))
            .thenReturn(Map.of("personId", person.toString()));
        when(core.openApproval(any(Map.class), eq("actor-assertion"), any(String.class)))
            .thenReturn(Map.of("id", approval.toString()));

        KycCustomerService service = new KycCustomerService(cases, caseService, idempotency, screening, core, jdbc, tx);
        KycDtos.CreateCustomerRequest request = new KycDtos.CreateCustomerRequest(
            "John", "Doe", "MALE", LocalDate.of(1990, 1, 1), null, "john@example.com", "EMAIL",
            HOME, true, null, "NATIONAL_ID", " ID-123456 ", LocalDate.of(2030, 1, 1));

        KycCase completed = service.onboard(owner, maker, "maker", request, "actor-assertion", "customer-1");

        assertThat(saved.get().customerIdType).isEqualTo("NATIONAL_ID");
        assertThat(saved.get().customerIdNumber).isEqualTo(" ID-123456 ");
        assertThat(saved.get().customerIdExpiryDate).isEqualTo(LocalDate.of(2030, 1, 1));
        assertThat(completed.customerIdNumber).isEqualTo(" ID-123456 ");
        assertThat(KycCaseService.customerView(completed).idNumber()).isEqualTo(" ID-123456 ");
    }

    @Test
    void definitiveCoreContactValidationRejectionRemovesProvisionalCaseAndIdempotencyRecord() {
        UUID owner = UUID.randomUUID();
        UUID maker = UUID.randomUUID();
        KycCaseRepository cases = mock(KycCaseRepository.class);
        KycCaseService caseService = mock(KycCaseService.class);
        IdempotencyRecordRepository idempotency = mock(IdempotencyRecordRepository.class);
        ScreeningService screening = mock(ScreeningService.class);
        CoreClient core = mock(CoreClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
            .thenAnswer(invocation -> new SimpleTransactionStatus());
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        IdempotencyRecord record = new IdempotencyRecord();
        when(idempotency.findByPersonIdAndRequestKey(maker, "customer-2"))
            .thenReturn(Optional.empty(), Optional.of(record));
        when(jdbc.queryForObject(any(String.class), eq(Boolean.class), eq(owner), eq("john@example.com")))
            .thenReturn(false);
        when(jdbc.queryForObject("SELECT nextval('kyc_case_no_seq')", Long.class)).thenReturn(2L);
        when(cases.saveAndFlush(any(KycCase.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(core.createCustomer(eq(owner), any(Map.class), eq("actor-assertion"), any(String.class)))
            .thenThrow(new ApiProblemException("CUSTOMER_EMAIL_TAKEN", "Email is already registered.", 409));
        KycCustomerService service = new KycCustomerService(cases, caseService, idempotency, screening, core, jdbc, tx);
        KycDtos.CreateCustomerRequest request = new KycDtos.CreateCustomerRequest(
            "John", "Doe", "MALE", LocalDate.of(1990, 1, 1), null, "john@example.com", "EMAIL",
            HOME, true, null, "NATIONAL_ID", "ID-123456", LocalDate.of(2030, 1, 1));

        assertThatThrownBy(() -> service.onboard(owner, maker, "maker", request, "actor-assertion", "customer-2"))
            .isInstanceOfSatisfying(ApiProblemException.class,
                error -> assertThat(error.getCode()).isEqualTo("CUSTOMER_EMAIL_TAKEN"));

        var provisional = org.mockito.ArgumentCaptor.forClass(KycCase.class);
        verify(cases).saveAndFlush(provisional.capture());
        verify(cases).deleteById(provisional.getValue().id);
        verify(idempotency).delete(record);
        verify(screening, never()).runSanctions(any(), any(), any(), any());
    }
}