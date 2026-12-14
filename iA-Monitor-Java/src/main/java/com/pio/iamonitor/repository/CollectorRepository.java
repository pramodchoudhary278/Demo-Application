package com.pio.iamonitor.repository;

import com.pio.iamonitor.entity.CollectorEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

public interface CollectorRepository extends JpaRepository<CollectorEntity, UUID> {

    // Goes through the SECURITY DEFINER function, so ia_ingest never reads core.collector directly.
    // Quoted aliases keep the projection property names; enums are cast to text for the String-to-enum conversion.
    @Query(value = """
        select collector_id         as "collectorId",
               server_id            as "serverId",
               tenant_id            as "tenantId",
               server_status::text  as "serverStatus",
               tenant_status::text  as "tenantStatus"
        from core.collector_for_token(:tokenHash)
        """, nativeQuery = true)
    Optional<CollectorTokenView> findByToken(byte[] tokenHash);

    Optional<CollectorEntity> findByRegistrationCodeHash(byte[] registrationCodeHash);

    /**
     * Records that the collector was seen, through {@code core.touch_collector}. Only updates an active
     * collector on the server and client in {@code app.ingest_server_id} / {@code app.ingest_tenant_id};
     * returns the number of rows updated (0 or 1).
     */
    // A SELECT that returns a value, so not @Modifying (executeUpdate rejects a result set). Repository query
    // methods default to read-only transactions, and the function writes, so this one needs a read-write one.
    @Transactional
    @Query(value = "select core.touch_collector(:collectorId, cast(:collectorVersion as varchar))", nativeQuery = true)
    int touch(UUID collectorId, String collectorVersion);
}
