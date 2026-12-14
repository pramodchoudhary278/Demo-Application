package com.pio.iamonitor.repository;

import com.pio.iamonitor.entity.EmailOtpEntity;
import com.pio.iamonitor.entity.OtpPurpose;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface EmailOtpRepository extends JpaRepository<EmailOtpEntity, UUID> {

    Optional<EmailOtpEntity> findByUserIdAndPurposeAndUsedAtIsNull(UUID userId, OtpPurpose purpose);

    long deleteByUserIdAndPurposeAndUsedAtIsNull(UUID userId, OtpPurpose purpose);
}
