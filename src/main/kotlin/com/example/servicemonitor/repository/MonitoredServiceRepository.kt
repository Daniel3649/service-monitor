package com.example.servicemonitor.repository

import com.example.servicemonitor.entity.MonitoredServiceEntity
import org.springframework.data.jpa.repository.JpaRepository

interface MonitoredServiceRepository : JpaRepository<MonitoredServiceEntity, Long> {
    fun findAllByOrderByNameAsc(): List<MonitoredServiceEntity>
}
