package com.example.servicemonitor.repository

import com.example.servicemonitor.entity.MonitoredServiceEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

interface MonitoredServiceRepository : JpaRepository<MonitoredServiceEntity, Long> {
    fun findAllByOrderByNameAsc(): List<MonitoredServiceEntity>

    @Transactional
    @Query(value = """
        WITH candidate AS (
            SELECT id FROM monitored_services
            WHERE next_check_at <= :dueBefore
              AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
              AND (:hasExcludedIds = false OR id NOT IN (:excludedIds))
            ORDER BY next_check_at, id
            LIMIT 1
            FOR UPDATE SKIP LOCKED
        )
        UPDATE monitored_services AS service
        SET claim_token = :token,
            claimed_until = CURRENT_TIMESTAMP
                + (CAST(service.timeout_ms AS bigint) + :claimGraceMs) * INTERVAL '1 millisecond'
        FROM candidate
        WHERE service.id = candidate.id
        RETURNING service.*
    """, nativeQuery = true)
    fun claimNextDueService(
        @Param("dueBefore") dueBefore: Instant,
        @Param("token") token: UUID,
        @Param("claimGraceMs") claimGraceMs: Long,
        @Param("excludedIds") excludedIds: Collection<Long>,
        @Param("hasExcludedIds") hasExcludedIds: Boolean
    ): MonitoredServiceEntity?

    @Transactional
    @Modifying
    @Query("""
        UPDATE MonitoredServiceEntity s SET s.claimToken = null, s.claimedUntil = null
        WHERE s.id = :id AND s.claimToken = :token
    """)
    fun releaseClaim(@Param("id") id: Long, @Param("token") token: UUID): Int

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM MonitoredServiceEntity s WHERE s.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long): MonitoredServiceEntity?

    fun existsByName(name: String): Boolean

    fun existsByUrl(url: String): Boolean

    fun existsByNameAndIdNot(name: String, id: Long): Boolean

    fun existsByUrlAndIdNot(url: String, id: Long): Boolean
}
