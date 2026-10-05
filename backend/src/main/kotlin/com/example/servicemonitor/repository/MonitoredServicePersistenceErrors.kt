package com.example.servicemonitor.repository

import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.exception.DuplicateMonitoredServiceException
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException

internal object MonitoredServicePersistenceErrors {
    private const val UNIQUE_VIOLATION_SQL_STATE = "23505"

    fun translate(exception: DataIntegrityViolationException): RuntimeException {
        val constraint = generateSequence<Throwable>(exception) { it.cause }
            .filterIsInstance<ConstraintViolationException>()
            .firstOrNull { it.sqlState == UNIQUE_VIOLATION_SQL_STATE }
        val field = when (constraint?.constraintName) {
            "monitored_services_name_key" -> MonitoredServiceEntity::name.name
            "monitored_services_url_key" -> MonitoredServiceEntity::url.name
            else -> return exception
        }
        return DuplicateMonitoredServiceException(listOf(field), exception)
    }
}
