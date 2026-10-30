package com.example.servicemonitor.service

import com.example.servicemonitor.config.MonitoringProperties
import com.example.servicemonitor.dto.response.HttpCheckResult
import com.example.servicemonitor.entity.CheckResultEntity
import com.example.servicemonitor.entity.CheckResultStatus
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.entity.ServiceStatus
import com.example.servicemonitor.repository.CheckResultRepository
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.UUID

@Service
class MonitoringService(
    private val serviceRepository: MonitoredServiceRepository,
    private val checkResultRepository: CheckResultRepository,
    private val httpCheckService: HttpCheckService,
    private val incidentService: IncidentService,
    private val objectMapper: ObjectMapper,
    private val properties: MonitoringProperties,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager
) {
    private val transactionTemplate = TransactionTemplate(transactionManager)
    private val logger = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun checkDueServices() {
        val dueBefore = clock.instant()
        val checkedIds = mutableSetOf<Long>()
        while (!Thread.currentThread().isInterrupted) {
            val service = transactionTemplate.execute {
                serviceRepository.claimNextDueService(
                    dueBefore, UUID.randomUUID(), properties.claimGraceMs,
                    checkedIds, checkedIds.isNotEmpty()
                )
            } ?: return
            checkedIds.add(requireNotNull(service.id))
            try {
                val result = httpCheckService.check(service)
                saveResult(service, result)
            } catch (exception: InterruptedException) {
                Thread.interrupted()
                try {
                    releaseClaim(service)
                } finally {
                    Thread.currentThread().interrupt()
                }
                return
            } catch (exception: RuntimeException) {
                logger.error("Failed to check monitored service {}", service.id, exception)
                releaseClaim(service)
            }
        }
    }

    private fun saveResult(checkedService: MonitoredServiceEntity, result: HttpCheckResult) {
        val statusChange = transactionTemplate.execute {
            val service = serviceRepository.findByIdForUpdate(requireNotNull(checkedService.id))
                ?: return@execute null

            if (service.claimToken != checkedService.claimToken) return@execute null

            if (service.nextCheckAt != checkedService.nextCheckAt || !sameHttpSettings(service, checkedService)) {
                clearClaim(service)
                return@execute null
            }

            val checkResult = objectMapper.updateValue(
                CheckResultEntity(service = service, result = result.result), result
            )
            checkResultRepository.save(checkResult)
            val previousStatus = service.status
            updateState(service, result)

            val completedAt = clock.instant()
            service.lastCheckedAt = result.checkedAt
            service.nextCheckAt = completedAt.plusSeconds(service.checkIntervalSeconds.toLong())
            service.updatedAt = completedAt
            clearClaim(service)
            serviceRepository.save(service)

            if (previousStatus != service.status) previousStatus to service.status else null
        }

        if (statusChange != null) {
            val (previousStatus, newStatus) = statusChange
            val event = if (newStatus == ServiceStatus.UP) logger.atInfo() else logger.atWarn()
            event.addKeyValue("event", "service_status_changed")
                .addKeyValue("monitored_service_id", checkedService.id)
                .addKeyValue("previous_status", previousStatus.name)
                .addKeyValue("new_status", newStatus.name)
                .log(
                    "Monitored service status changed: id={}, {} -> {}",
                    checkedService.id,
                    previousStatus,
                    newStatus
                )
        }
    }

    private fun clearClaim(service: MonitoredServiceEntity) {
        service.claimToken = null
        service.claimedUntil = null
    }

    private fun releaseClaim(service: MonitoredServiceEntity) {
        try {
            transactionTemplate.executeWithoutResult {
                serviceRepository.releaseClaim(requireNotNull(service.id), requireNotNull(service.claimToken))
            }
        } catch (exception: RuntimeException) {
            logger.warn("Failed to release monitoring claim for service {}", service.id, exception)
        }
    }

    private fun updateState(service: MonitoredServiceEntity, result: HttpCheckResult) {
        when (result.result) {
            CheckResultStatus.SUCCESS -> {
                service.firstFailureAt = null
                if (service.consecutiveSuccesses == 0) {
                    service.firstRecoveryAt = result.checkedAt
                }
                service.consecutiveFailures = 0
                service.consecutiveSuccesses++
                if (service.consecutiveSuccesses >= properties.recoveryThreshold) {
                    service.status = ServiceStatus.UP
                    incidentService.resolve(requireNotNull(service.id), result.checkedAt)
                }
            }
            CheckResultStatus.FAILURE -> {
                service.firstRecoveryAt = null
                if (service.consecutiveFailures == 0) {
                    service.firstFailureAt = result.checkedAt
                }
                service.consecutiveSuccesses = 0
                service.consecutiveFailures++
                if (service.consecutiveFailures >= properties.failureThreshold) {
                    service.status = ServiceStatus.DOWN
                    incidentService.open(service, result.checkedAt)
                }
            }
            CheckResultStatus.DEGRADED -> {
                service.firstFailureAt = null
                service.firstRecoveryAt = null
                service.consecutiveFailures = 0
                service.consecutiveSuccesses = 0
                if (service.status != ServiceStatus.DOWN) service.status = ServiceStatus.DEGRADED
            }
        }
    }

    private fun sameHttpSettings(first: MonitoredServiceEntity, second: MonitoredServiceEntity): Boolean =
        first.url == second.url &&
            first.expectedStatusCode == second.expectedStatusCode &&
            first.timeoutMs == second.timeoutMs &&
            first.maxResponseTimeMs == second.maxResponseTimeMs
}
