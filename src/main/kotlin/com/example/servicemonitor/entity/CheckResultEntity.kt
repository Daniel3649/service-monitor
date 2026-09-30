package com.example.servicemonitor.entity

import com.fasterxml.jackson.annotation.JsonIgnore
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "check_results")
class CheckResultEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @get:JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "service_id", nullable = false)
    var service: MonitoredServiceEntity,

    @Column(name = "checked_at", nullable = false)
    var checkedAt: Instant = Instant.now(),

    @Column(name = "http_status_code")
    var httpStatusCode: Short? = null,

    @Column(name = "response_time_ms")
    var responseTimeMs: Int? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var result: CheckResultStatus,

    @Column(name = "error_message", columnDefinition = "text")
    var errorMessage: String? = null
)
