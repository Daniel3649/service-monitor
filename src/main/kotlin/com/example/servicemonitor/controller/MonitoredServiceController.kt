package com.example.servicemonitor.controller

import com.example.servicemonitor.dto.request.CreateMonitoredServiceForm
import com.example.servicemonitor.dto.request.UpdateMonitoredServiceForm
import com.example.servicemonitor.exception.DuplicateMonitoredServiceException
import com.example.servicemonitor.service.MonitoredServiceService
import jakarta.validation.Valid
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.validation.BindingResult
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping

@Controller
class MonitoredServiceController(
    private val monitoredServiceService: MonitoredServiceService
) {
    @GetMapping("/service")
    fun list(model: Model): String {
        val services = monitoredServiceService.findAllByOrderByNameAsc()

        model.addAttribute("services", services)

        return "service/list"
    }

    @GetMapping("/service/new")
    fun createForm(model: Model): String {
        model.addAttribute("form", CreateMonitoredServiceForm())
        return "service/create"
    }

    @PostMapping("/service")
    fun create(
        @Valid @ModelAttribute("form") form: CreateMonitoredServiceForm,
        bindingResult: BindingResult
    ): String {
        if (bindingResult.hasErrors()) return "service/create"

        try {
            monitoredServiceService.create(form)
        } catch (exception: DuplicateMonitoredServiceException) {
            rejectDuplicates(bindingResult, exception.fields)
            return "service/create"
        }

        return "redirect:/service"
    }

    @GetMapping("/service/{id}/edit")
    fun editForm(@PathVariable id: Long, model: Model): String {
        model.addAttribute("form", monitoredServiceService.findUpdateFormById(id))
        model.addAttribute("serviceId", id)
        return "service/edit"
    }

    @PostMapping("/service/{id}")
    fun update(
        @PathVariable id: Long,
        @Valid @ModelAttribute("form") form: UpdateMonitoredServiceForm,
        bindingResult: BindingResult,
        model: Model
    ): String {
        model.addAttribute("serviceId", id)
        if (bindingResult.hasErrors()) return "service/edit"

        try {
            monitoredServiceService.update(id, form)
        } catch (exception: DuplicateMonitoredServiceException) {
            rejectDuplicates(bindingResult, exception.fields)
            return "service/edit"
        }

        return "redirect:/service"
    }

    private fun rejectDuplicates(bindingResult: BindingResult, fields: List<String>) {
        fields.forEach { field ->
            bindingResult.rejectValue(field, "duplicate")
        }
    }
}
