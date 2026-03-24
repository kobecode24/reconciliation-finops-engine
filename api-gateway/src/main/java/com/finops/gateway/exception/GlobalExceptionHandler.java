package com.finops.gateway.exception;

import com.finops.gateway.dto.ErrorResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Global reactive exception handler — maps domain exceptions to RFC 7807 error responses.
 * In WebFlux, we implement ErrorWebExceptionHandler instead of @RestControllerAdvice
 * for comprehensive error handling including filter-level errors.
 *
 * Note: @RestControllerAdvice with @ExceptionHandler also works in WebFlux for
 * controller-level exceptions. This handler catches everything else.
 */
@Slf4j
@Component
@Order(-2) // Before the default Spring Boot error handler
public class GlobalExceptionHandler implements ErrorWebExceptionHandler {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        HttpStatus status;
        String error;
        String message;

        if (ex instanceof FileValidationException) {
            status = HttpStatus.BAD_REQUEST;
            error = "Bad Request";
            message = ex.getMessage();
            log.warn("File validation failed: {}", ex.getMessage());

        } else if (ex instanceof StorageException) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            error = "Service Unavailable";
            message = "File storage is temporarily unavailable";
            log.error("Storage operation failed: {}", ex.getMessage(), ex);

        } else if (ex instanceof org.springframework.web.server.ServerWebInputException) {
            status = HttpStatus.BAD_REQUEST;
            error = "Bad Request";
            message = "Invalid request: " + ex.getMessage();
            log.warn("Input validation failed: {}", ex.getMessage());

        } else {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
            error = "Internal Server Error";
            message = "An unexpected error occurred";
            log.error("Unexpected error: {}", ex.getMessage(), ex);
        }

        String path = exchange.getRequest().getPath().value();
        ErrorResponse errorResponse = ErrorResponse.of(status.value(), error, message, path);

        exchange.getResponse().setStatusCode(status);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);

        try {
            byte[] bytes = objectMapper.writeValueAsBytes(errorResponse);
            var buffer = exchange.getResponse().bufferFactory().wrap(bytes);
            return exchange.getResponse().writeWith(Mono.just(buffer));
        } catch (JsonProcessingException e) {
            return exchange.getResponse().setComplete();
        }
    }
}
