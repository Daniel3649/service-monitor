package com.example.servicemonitor.service

import com.example.servicemonitor.dto.response.ServiceListItem
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class MonitoredServiceService(
    private val repository: MonitoredServiceRepository,
    private val objectMapper: ObjectMapper
) {
    @Transactional(readOnly = true)
    fun findAllByOrderByNameAsc(): List<ServiceListItem> {
        return repository
            .findAllByOrderByNameAsc()
            .map { service ->
                objectMapper.convertValue(service, ServiceListItem::class.java)
            }
    }
}
