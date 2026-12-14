package com.pio.iamonitor.repository;

import com.pio.iamonitor.entity.InviteEntity;
import com.pio.iamonitor.entity.InviteStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InviteRepository extends JpaRepository<InviteEntity, UUID> {

    Optional<InviteEntity> findByTokenHash(byte[] tokenHash);

    /** At most one row for {@code pending} (uk_invite_pending_user); any number for the other statuses. */
    List<InviteEntity> findByUserIdAndStatus(UUID userId, InviteStatus status);
}
