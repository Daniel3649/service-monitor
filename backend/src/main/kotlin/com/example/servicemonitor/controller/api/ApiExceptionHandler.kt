package com.example.servicemonitor.controller.api

import com.example.servicemonitor.dto.response.ApiError
import com.example.servicemonitor.exception.DuplicateMonitoredServiceException
import com.example.servicemonitor.exception.MonitoredServiceNotFoundException
import jakarta.validation.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.context.MessageSource
import org.springframework.context.i18n.LocaleContextHolder
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestControllerAdvice(basePackageClasses = [MonitoredServiceApiController::class])
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ApiExceptionHandler(private val messageSource: MessageSource) {

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun invalidRequest(exception: MethodArgumentNotValidException): ResponseEntity<ApiError> {
        val errors = exception.bindingResult.fieldErrors.map { fieldName(it.field) to (it.defaultMessage ?: "Invalid value.") } +
            exception.bindingResult.globalErrors.map { "_global" to (it.defaultMessage ?: "Invalid request.") }
        return validationError(errors)
    }

    @ExceptionHandler(ConstraintViolationException::class)
    fun invalidServiceRequest(exception: ConstraintViolationException): ResponseEntity<ApiError> =
        validationError(exception.constraintViolations.map { fieldName(it.propertyPath.last().name) to it.message })

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadableRequest(): ResponseEntity<ApiError> = error(
        HttpStatus.BAD_REQUEST, "INVALID_JSON", "Request body must be valid JSON with correctly typed fields."
    )

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun invalidParameter(exception: MethodArgumentTypeMismatchException): ResponseEntity<ApiError> = error(
        HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Invalid request parameter.",
        mapOf(exception.name to listOf("Must be a valid whole number."))
    )

    @ExceptionHandler(MonitoredServiceNotFoundException::class)
    fun missingService(): ResponseEntity<ApiError> =
        error(HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Service was not found.")

    @ExceptionHandler(DuplicateMonitoredServiceException::class)
    fun duplicateService(exception: DuplicateMonitoredServiceException): ResponseEntity<ApiError> = duplicateError(exception.fields)

    @ExceptionHandler(Exception::class)
    fun unexpectedError(exception: Exception): ResponseEntity<ApiError> {
        val response = exception as? ErrorResponse
            ?: return internalError(exception)

        if (response.statusCode.is5xxServerError) {
            return internalError(exception)
        }

        val status = HttpStatus.resolve(response.statusCode.value())

        return error(
            response.statusCode,
            status?.name ?: "REQUEST_ERROR",
            status?.reasonPhrase ?: "Request failed.",
            headers = response.headers
        )
    }

    private fun validationError(errors: List<Pair<String, String>>): ResponseEntity<ApiError> = error(
        HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Please correct the request fields.",
        errors.groupBy({ it.first }, { it.second }).mapValues { (_, messages) -> messages.distinct().sorted() }
    )

    private fun fieldName(field: String): String = when (field) {
        "httpUrlValid", "isHttpUrlValid" -> "url"
        "responseTimeWithinTimeout", "isResponseTimeWithinTimeout" -> "maxResponseTimeMs"
        else -> field
    }

    private fun duplicateError(fields: List<String>): ResponseEntity<ApiError> = error(
        HttpStatus.CONFLICT, "DUPLICATE_SERVICE", "A service with this name or URL already exists.",
        fields.distinct().associateWith { field ->
            listOf(messageSource.getMessage("service.$field.duplicate", null, LocaleContextHolder.getLocale()))
        }
    )

    private fun internalError(exception: Exception): ResponseEntity<ApiError> {
        val status = HttpStatus.INTERNAL_SERVER_ERROR

        logger.atError()
            .setCause(exception)
            .addKeyValue("http.status_code", status.value())
            .log("Failed to handle API request")

        return error(
            status,
            "INTERNAL_ERROR",
            "We could not complete your request. Please try again later."
        )
    }

    private fun error(
        status: HttpStatusCode,
        code: String,
        message: String,
        fieldErrors: Map<String, List<String>> = emptyMap(),
        headers: HttpHeaders = HttpHeaders.EMPTY
    ): ResponseEntity<ApiError> {
        if (status.is4xxClientError) {
            logger.atInfo()
                .addKeyValue("http.status_code", status.value())
                .addKeyValue("error.code", code)
                .log("API request rejected")
        }

        return ResponseEntity.status(status).headers(headers).body(ApiError(status.value(), code, message, fieldErrors))
    }

    companion object {
        private val logger = LoggerFactory.getLogger(ApiExceptionHandler::class.java)
    }
}
