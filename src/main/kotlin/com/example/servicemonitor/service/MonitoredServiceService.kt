package com.example.servicemonitor.service

import com.example.servicemonitor.dto.request.CreateMonitoredServiceForm
import com.example.servicemonitor.dto.response.ServiceListItem
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.exception.DuplicateMonitoredServiceException
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.validation.Valid
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.validation.annotation.Validated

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

    @Transactional
    fun create(@Valid form: CreateMonitoredServiceForm) {
        val normalizedForm = form.copy(
            name = form.name.trim(),
            url = form.url.trim()
        )
        val conflictingFields = findConflictingFields(normalizedForm)
        if (conflictingFields.isNotEmpty()) {
            throw DuplicateMonitoredServiceException(conflictingFields)
        }

        val service = objectMapper.convertValue(normalizedForm, MonitoredServiceEntity::class.java)

        repository.saveAndFlush(service)
    }

    private fun findConflictingFields(form: CreateMonitoredServiceForm): List<String> = buildList {
        if (repository.existsByName(form.name)) add(CreateMonitoredServiceForm::name.name)
        if (repository.existsByUrl(form.url)) add(CreateMonitoredServiceForm::url.name)
    }
}
