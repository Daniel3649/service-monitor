package com.example.servicemonitor.repository

import com.example.servicemonitor.entity.MonitoredServiceEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

interface MonitoredServiceRepository : JpaRepository<MonitoredServiceEntity, Long> {
    fun findAllByOrderByNameAsc(): List<MonitoredServiceEntity>

    @Transactional(readOnly = true)
    fun findAllByNextCheckAtLessThanEqualOrderByNextCheckAtAsc(now: Instant): List<MonitoredServiceEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM MonitoredServiceEntity s WHERE s.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long): MonitoredServiceEntity?

    fun existsByName(name: String): Boolean

    fun existsByUrl(url: String): Boolean

    fun existsByNameAndIdNot(name: String, id: Long): Boolean

    fun existsByUrlAndIdNot(url: String, id: Long): Boolean
}
