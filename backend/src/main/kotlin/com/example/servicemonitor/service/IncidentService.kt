package com.example.servicemonitor.service

import com.example.servicemonitor.dto.response.IncidentListItem
import com.example.servicemonitor.entity.IncidentEntity
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.metrics.IncidentOpened
import com.example.servicemonitor.metrics.IncidentOperation
import com.example.servicemonitor.metrics.IncidentOperationAttempted
import com.example.servicemonitor.metrics.IncidentOperationNotRequired
import com.example.servicemonitor.metrics.IncidentResolved
import com.example.servicemonitor.repository.IncidentRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class IncidentService(
    private val incidentRepository: IncidentRepository,
    private val objectMapper: ObjectMapper,
    private val events: ApplicationEventPublisher
) {

    @Transactional
    fun open(service: MonitoredServiceEntity, startedAt: Instant) {
        events.publishEvent(IncidentOperationAttempted(IncidentOperation.OPEN))
        val serviceId = requireNotNull(service.id)
        if (incidentRepository.findByServiceIdAndResolvedAtIsNull(serviceId) != null) {
            events.publishEvent(IncidentOperationNotRequired(IncidentOperation.OPEN))
            return
        }
        incidentRepository.save(IncidentEntity(service = service, startedAt = startedAt))
        events.publishEvent(IncidentOpened(service.firstFailureAt))
    }

    @Transactional
    fun resolve(serviceId: Long, resolvedAt: Instant) {
        events.publishEvent(IncidentOperationAttempted(IncidentOperation.RESOLVE))
        val incident = incidentRepository.findByServiceIdAndResolvedAtIsNull(serviceId)
        if (incident == null) {
            events.publishEvent(IncidentOperationNotRequired(IncidentOperation.RESOLVE))
            return
        }
        incident.resolvedAt = resolvedAt
        incidentRepository.save(incident)
        events.publishEvent(IncidentResolved(incident.service.firstRecoveryAt))
    }

    @Transactional(readOnly = true)
    fun findByServiceId(serviceId: Long): List<IncidentListItem> {
        return incidentRepository.findAllByServiceIdOrderByStartedAtDesc(serviceId)
            .map { objectMapper.convertValue(it, IncidentListItem::class.java) }
    }

    @Transactional(readOnly = true)
    fun findAllSortedByStartedAt() : List<IncidentListItem> {
        return incidentRepository
            .findAllWithServiceOrderByStartedAtDesc()
            .map { incident ->
                objectMapper.convertValue(incident, IncidentListItem::class.java)
            }
    }
}
