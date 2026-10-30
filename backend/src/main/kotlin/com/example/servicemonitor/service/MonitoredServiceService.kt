package com.example.servicemonitor.service

import com.example.servicemonitor.dto.request.CreateMonitoredServiceRequest
import com.example.servicemonitor.dto.request.UpdateMonitoredServiceRequest
import com.example.servicemonitor.dto.response.ServiceDetails
import com.example.servicemonitor.dto.response.ServiceListItem
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.exception.DuplicateMonitoredServiceException
import com.example.servicemonitor.exception.MonitoredServiceNotFoundException
import com.example.servicemonitor.metrics.ServiceOperation
import com.example.servicemonitor.metrics.ServiceOperationAttempted
import com.example.servicemonitor.metrics.ServiceOperationCompleted
import com.example.servicemonitor.metrics.ServiceOperationFailed
import com.example.servicemonitor.metrics.ServiceOperationRejected
import com.example.servicemonitor.repository.MonitoredServicePersistenceErrors
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.validation.Valid
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.validation.annotation.Validated
import java.time.Instant

@Service
@Validated
class MonitoredServiceService(
    private val repository: MonitoredServiceRepository,
    private val objectMapper: ObjectMapper,
    private val events: ApplicationEventPublisher
) {
    @Transactional(readOnly = true)
    fun findAllByOrderByNameAsc(): List<ServiceListItem> {
        return repository
            .findAllByOrderByNameAsc()
            .map { service ->
                objectMapper.convertValue(service, ServiceListItem::class.java)
            }
    }

    @Transactional(readOnly = true)
    fun findById(id: Long): ServiceDetails {
        return objectMapper.convertValue(findEntityById(id), ServiceDetails::class.java)
    }

    @Transactional
    fun create(@Valid request: CreateMonitoredServiceRequest): ServiceDetails = measure(ServiceOperation.CREATE) {
        val normalizedRequest = request.copy(
            name = request.name.trim(),
            url = request.url.trim()
        )
        val conflictingFields = findConflictingFieldsForCreating(normalizedRequest)
        if (conflictingFields.isNotEmpty()) {
            throw DuplicateMonitoredServiceException(conflictingFields)
        }

        val service = objectMapper.convertValue(normalizedRequest, MonitoredServiceEntity::class.java)

        val saved = save(service)
        events.publishEvent(
            ServiceOperationCompleted(ServiceOperation.CREATE))
        saved
    }

    @Transactional
    fun update(id: Long, @Valid request: UpdateMonitoredServiceRequest): ServiceDetails = measure(ServiceOperation.UPDATE) {
        val service = repository.findByIdForUpdate(id) ?: throw MonitoredServiceNotFoundException(id)
        val normalizedRequest = request.copy(
            name = request.name.trim(),
            url = request.url.trim()
        )
        val conflictingFields = findConflictingFieldsForEditing(normalizedRequest, id)
        if (conflictingFields.isNotEmpty()) {
            throw DuplicateMonitoredServiceException(conflictingFields)
        }

        objectMapper.updateValue(service, normalizedRequest)
        service.updatedAt = Instant.now()
        val saved = save(service)
        events.publishEvent(
            ServiceOperationCompleted(ServiceOperation.UPDATE)
        )
        saved
    }

    @Transactional
    fun delete(id: Long): Unit = measure(ServiceOperation.DELETE) {
        val service = findEntityById(id)
        repository.delete(service)

        events.publishEvent(
            ServiceOperationCompleted(ServiceOperation.DELETE)
        )
    }

    private fun <T> measure(operation: ServiceOperation, action: () -> T): T {
        try {
            events.publishEvent(ServiceOperationAttempted(operation))
            return action()
        } catch (exception: RuntimeException) {
            if (exception is DuplicateMonitoredServiceException || exception is MonitoredServiceNotFoundException) {
                events.publishEvent(ServiceOperationRejected(operation))
            } else {
                events.publishEvent(ServiceOperationFailed(operation))
            }
            throw exception
        }
    }

    private fun save(service: MonitoredServiceEntity): ServiceDetails {
        val saved = try {
            repository.saveAndFlush(service)
        } catch (exception: DataIntegrityViolationException) {
            throw MonitoredServicePersistenceErrors.translate(exception)
        }
        return objectMapper.convertValue(saved, ServiceDetails::class.java)
    }

    private fun findConflictingFieldsForCreating(request: CreateMonitoredServiceRequest): List<String> = buildList {
        if (repository.existsByName(request.name)) add(CreateMonitoredServiceRequest::name.name)
        if (repository.existsByUrl(request.url)) add(CreateMonitoredServiceRequest::url.name)
    }

    private fun findConflictingFieldsForEditing(request: UpdateMonitoredServiceRequest, id: Long): List<String> = buildList {
        if (repository.existsByNameAndIdNot(request.name, id)) add(UpdateMonitoredServiceRequest::name.name)
        if (repository.existsByUrlAndIdNot(request.url, id)) add(UpdateMonitoredServiceRequest::url.name)
    }

    private fun findEntityById(id: Long): MonitoredServiceEntity =
        repository.findById(id).orElseThrow { MonitoredServiceNotFoundException(id) }
}
