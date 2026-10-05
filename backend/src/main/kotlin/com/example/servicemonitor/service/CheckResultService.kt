package com.example.servicemonitor.service

import com.example.servicemonitor.dto.response.CheckResultListItem
import com.example.servicemonitor.repository.CheckResultRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CheckResultService(
    private val repository: CheckResultRepository,
    private val objectMapper: ObjectMapper
) {
    @Transactional(readOnly = true)
    fun findLatestByServiceId(serviceId: Long): List<CheckResultListItem> {
        return repository.findTop50ByServiceIdOrderByCheckedAtDesc(serviceId)
            .map { objectMapper.convertValue(it, CheckResultListItem::class.java) }
    }
}
