package com.example.servicemonitor.repository

import com.example.servicemonitor.entity.CheckResultEntity
import org.springframework.data.jpa.repository.JpaRepository

interface CheckResultRepository : JpaRepository<CheckResultEntity, Long> {
    fun findTop50ByServiceIdOrderByCheckedAtDesc(serviceId: Long): List<CheckResultEntity>
}
