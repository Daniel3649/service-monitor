package com.example.servicemonitor.repository

import com.example.servicemonitor.entity.IncidentEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository

@Repository
interface IncidentRepository :
    JpaRepository<IncidentEntity, Long> {

    fun findByServiceIdAndResolvedAtIsNull(serviceId: Long): IncidentEntity?

    @Query(
        """
        SELECT i
        FROM IncidentEntity i
        JOIN FETCH i.service
        ORDER BY i.startedAt DESC
        """
    )
    fun findAllWithServiceOrderByStartedAtDesc() : List<IncidentEntity>

    @Query(
        """
        SELECT i
        FROM IncidentEntity i
        JOIN FETCH i.service
        WHERE i.service.id = :serviceId
        ORDER BY i.startedAt DESC
        """
    )
    fun findAllByServiceIdOrderByStartedAtDesc(@Param("serviceId") serviceId: Long): List<IncidentEntity>
}
