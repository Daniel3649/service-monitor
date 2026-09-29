package com.example.servicemonitor.service

import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.repository.MonitoredServiceRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class MonitoredServiceService(
    private val repository: MonitoredServiceRepository
) {
    @Transactional(readOnly = true)
    fun findAll(): List<MonitoredServiceEntity> =
        repository.findAllByOrderByNameAsc()
}
