-- Customer identity details stay in the KYC plugin database; existing customer cases remain readable.
ALTER TABLE kyc_cases
    ADD COLUMN customer_id_type TEXT,
    ADD COLUMN customer_id_number TEXT,
    ADD COLUMN customer_id_expiry_date DATE;

-- NOT VALID preserves older cases that predate ID capture while enforcing the rule for new writes.
ALTER TABLE kyc_cases ADD CONSTRAINT kyc_cases_customer_id_details CHECK (
    case_kind <> 'CUSTOMER'
    OR (customer_id_type IS NOT NULL AND btrim(customer_id_type) <> ''
        AND customer_id_number IS NOT NULL AND btrim(customer_id_number) <> ''
        AND customer_id_expiry_date IS NOT NULL)
) NOT VALID;