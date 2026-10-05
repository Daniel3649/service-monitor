package com.example.servicemonitor.controller

import org.slf4j.LoggerFactory
import org.springframework.beans.TypeMismatchException
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.http.HttpStatus
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.servlet.ModelAndView

@ControllerAdvice(assignableTypes = [HomeController::class, MonitoredServiceController::class, IncidentController::class])
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ExceptionController {
    private val logger = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(Exception::class)
    fun handleException(exception: Exception): ModelAndView {
        logger.error("Failed to handle request", exception)
        val status = (exception as? ErrorResponse)?.statusCode
            ?: AnnotatedElementUtils.findMergedAnnotation(exception.javaClass, ResponseStatus::class.java)?.code
            ?: if (exception is TypeMismatchException) HttpStatus.BAD_REQUEST else HttpStatus.INTERNAL_SERVER_ERROR

        return ModelAndView("error").apply {
            this.status = status
            addObject("status", status.value())
        }
    }
}
