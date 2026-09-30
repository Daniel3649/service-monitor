package com.example.servicemonitor.service

import com.example.servicemonitor.dto.response.ServiceListItem
import com.example.servicemonitor.repository.MonitoredServiceRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class MonitoredServiceService(
    private val repository: MonitoredServiceRepository
) {
    @Transactional(readOnly = true)
    fun findAllByOrderByNameAsc(): List<ServiceListItem> {
        return repository
            .findAllByOrderByNameAsc()
            .map { service ->
                ServiceListItem (
                    name = service.name,
                    url = service.url,
                    status = service.status,
                    lastCheckedAt = service.lastCheckedAt
                    )
            }
    }
}
