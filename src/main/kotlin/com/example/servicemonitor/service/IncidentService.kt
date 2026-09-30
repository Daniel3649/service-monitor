package com.example.servicemonitor.service

import com.example.servicemonitor.dto.response.IncidentListItem
import com.example.servicemonitor.repository.IncidentRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class IncidentService(
    private val incidentRepository: IncidentRepository,
    private val objectMapper: ObjectMapper
) {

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
