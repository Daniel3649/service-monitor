package com.example.servicemonitor.repository

import com.example.servicemonitor.entity.MonitoredServiceEntity
import org.springframework.data.jpa.repository.JpaRepository

interface MonitoredServiceRepository : JpaRepository<MonitoredServiceEntity, Long> {
    fun findAllByOrderByNameAsc(): List<MonitoredServiceEntity>

    fun existsByName(name: String): Boolean

    fun existsByUrl(url: String): Boolean

    fun existsByNameAndIdNot(name: String, id: Long): Boolean

    fun existsByUrlAndIdNot(url: String, id: Long): Boolean
}
