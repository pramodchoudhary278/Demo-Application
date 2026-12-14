package com.pio.iamonitor.repository;

import com.pio.iamonitor.entity.HubUserEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface HubUserRepository extends JpaRepository<HubUserEntity, UUID> {

    // Same condition as the unique index uk_hub_user_email, so at most one row matches
    @Query("""
        select u from HubUserEntity u
        where lower(u.email) = lower(:email)
          and u.status <> com.pio.iamonitor.entity.UserStatus.removed
        """)
    Optional<HubUserEntity> findSignInCandidate(String email);
}
