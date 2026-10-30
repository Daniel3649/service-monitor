package com.example.servicemonitor.entity

import com.fasterxml.jackson.annotation.JsonIgnore
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "monitored_services")
class MonitoredServiceEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(nullable = false, unique = true, length = 100)
    var name: String = "",

    @Column(nullable = false, length = 2048)
    var url: String = "",

    @Column(name = "expected_status_code", nullable = false)
    var expectedStatusCode: Short = 200,

    @Column(name = "check_interval_seconds", nullable = false)
    var checkIntervalSeconds: Int = 30,

    @Column(name = "timeout_ms", nullable = false)
    var timeoutMs: Int = 5000,

    @Column(name = "max_response_time_ms", nullable = false)
    var maxResponseTimeMs: Int = 1000,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: ServiceStatus = ServiceStatus.UNKNOWN,

    @Column(name = "consecutive_failures", nullable = false)
    var consecutiveFailures: Int = 0,

    @Column(name = "consecutive_successes", nullable = false)
    var consecutiveSuccesses: Int = 0,

    @Column(name = "last_checked_at")
    var lastCheckedAt: Instant? = null,

    @Column(name = "next_check_at", nullable = false)
    var nextCheckAt: Instant = Instant.now(),

    @Column(name = "created_at", nullable = false)
    var createdAt: Instant = Instant.now(),

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now(),

    @get:JsonIgnore
    @Column(name = "claim_token")
    var claimToken: UUID? = null,

    @get:JsonIgnore
    @Column(name = "claimed_until")
    var claimedUntil: Instant? = null,

    @field:JsonIgnore
    @Column(name = "first_failure_at")
    var firstFailureAt: Instant? = null,

    @field:JsonIgnore
    @Column(name = "first_recovery_at")
    var firstRecoveryAt: Instant? = null
)
