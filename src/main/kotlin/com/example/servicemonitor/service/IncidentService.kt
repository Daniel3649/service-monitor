package com.example.servicemonitor.service

import com.example.servicemonitor.dto.response.IncidentListItem
import com.example.servicemonitor.repository.IncidentRepository

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class IncidentService(
    private val incidentRepository: IncidentRepository
) {

    @Transactional(readOnly = true)
    fun findAllSortedByStartedAt() : List<IncidentListItem> {
        return incidentRepository
            .findAllWithServiceOrderByStartedAtDesc()
            .map { incident ->
                IncidentListItem(
                    id = requireNotNull(incident.id),
                    serviceId = requireNotNull(incident.service.id),
                    serviceName = incident.service.name,
                    startedAt = incident.startedAt,
                    resolvedAt = incident.resolvedAt,
                )
            }
    }
}
