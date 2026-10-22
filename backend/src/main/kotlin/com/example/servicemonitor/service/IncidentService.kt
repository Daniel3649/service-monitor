package com.example.servicemonitor.service

import com.example.servicemonitor.dto.response.IncidentListItem
import com.example.servicemonitor.entity.IncidentEntity
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.metrics.IncidentOpened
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
        val serviceId = requireNotNull(service.id)
        if (incidentRepository.findByServiceIdAndResolvedAtIsNull(serviceId) != null) return
        incidentRepository.save(IncidentEntity(service = service, startedAt = startedAt))
        events.publishEvent(IncidentOpened())
    }

    @Transactional
    fun resolve(serviceId: Long, resolvedAt: Instant) {
        val incident = incidentRepository.findByServiceIdAndResolvedAtIsNull(serviceId) ?: return
        incident.resolvedAt = resolvedAt
        incidentRepository.save(incident)
        events.publishEvent(IncidentResolved())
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
