package com.example.servicemonitor.service

import com.example.servicemonitor.dto.request.CreateMonitoredServiceForm
import com.example.servicemonitor.dto.request.UpdateMonitoredServiceForm
import com.example.servicemonitor.dto.response.ServiceDetails
import com.example.servicemonitor.dto.response.ServiceListItem
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.exception.DuplicateMonitoredServiceException
import com.example.servicemonitor.exception.MonitoredServiceNotFoundException
import com.example.servicemonitor.repository.MonitoredServicePersistenceErrors
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.validation.Valid
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.validation.annotation.Validated
import java.time.Instant

@Service
@Validated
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

    @Transactional(readOnly = true)
    fun findById(id: Long): ServiceDetails {
        return objectMapper.convertValue(findEntityById(id), ServiceDetails::class.java)
    }

    @Transactional
    fun create(@Valid form: CreateMonitoredServiceForm): ServiceDetails {
        val normalizedForm = form.copy(
            name = form.name.trim(),
            url = form.url.trim()
        )
        val conflictingFields = findConflictingFieldsForCreating(normalizedForm)
        if (conflictingFields.isNotEmpty()) {
            throw DuplicateMonitoredServiceException(conflictingFields)
        }

        val service = objectMapper.convertValue(normalizedForm, MonitoredServiceEntity::class.java)

        return save(service)
    }

    @Transactional(readOnly = true)
    fun findUpdateFormById(id: Long): UpdateMonitoredServiceForm {
        return objectMapper.convertValue(findEntityById(id), UpdateMonitoredServiceForm::class.java)
    }

    @Transactional
    fun update(id: Long, @Valid form: UpdateMonitoredServiceForm): ServiceDetails {
        val service = repository.findByIdForUpdate(id) ?: throw MonitoredServiceNotFoundException(id)
        val normalizedForm = form.copy(
            name = form.name.trim(),
            url = form.url.trim()
        )
        val conflictingFields = findConflictingFieldsForEditing(normalizedForm, id)
        if (conflictingFields.isNotEmpty()) {
            throw DuplicateMonitoredServiceException(conflictingFields)
        }

        objectMapper.updateValue(service, normalizedForm)
        service.updatedAt = Instant.now()
        return save(service)
    }

    @Transactional
    fun delete(id: Long) {
        val service = findEntityById(id)
        repository.delete(service)
    }

    private fun save(service: MonitoredServiceEntity): ServiceDetails {
        val saved = try {
            repository.saveAndFlush(service)
        } catch (exception: DataIntegrityViolationException) {
            throw MonitoredServicePersistenceErrors.translate(exception)
        }
        return objectMapper.convertValue(saved, ServiceDetails::class.java)
    }

    private fun findConflictingFieldsForCreating(form: CreateMonitoredServiceForm): List<String> = buildList {
        if (repository.existsByName(form.name)) add(CreateMonitoredServiceForm::name.name)
        if (repository.existsByUrl(form.url)) add(CreateMonitoredServiceForm::url.name)
    }

    private fun findConflictingFieldsForEditing(form: UpdateMonitoredServiceForm, id: Long): List<String> = buildList {
        if (repository.existsByNameAndIdNot(form.name, id)) add(UpdateMonitoredServiceForm::name.name)
        if (repository.existsByUrlAndIdNot(form.url, id)) add(UpdateMonitoredServiceForm::url.name)
    }

    private fun findEntityById(id: Long): MonitoredServiceEntity =
        repository.findById(id).orElseThrow { MonitoredServiceNotFoundException(id) }
}
