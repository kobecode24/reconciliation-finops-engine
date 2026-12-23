package com.finops.gateway.exception;

import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.net.ConnectException;
import java.util.stream.Collectors;
import com.finops.gateway.dto.ErrorResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;


/**
 * Turns every exception, including those thrown by filters, into the same JSON error body.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Order(-2) // Before the default Spring Boot error handler
public class GlobalExceptionHandler implements ErrorWebExceptionHandler {

    private final JsonMapper jsonMapper;

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        HttpStatus status;
        String message;

        if (ex instanceof FileValidationException) {
            status = HttpStatus.BAD_REQUEST;
            message = ex.getMessage();
            log.warn("File validation failed: {}", ex.getMessage());

        } else if (ex instanceof StorageException) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            message = "File storage is temporarily unavailable";
            log.error("Storage operation failed: {}", ex.getMessage(), ex);

        } else if (ex instanceof WebExchangeBindException bind) {
            status = HttpStatus.BAD_REQUEST;
            message = bind.getAllErrors().stream()
                    .map(MessageSourceResolvable::getDefaultMessage)
                    .collect(Collectors.joining("; "));

        } else if (ex instanceof ResponseStatusException rse
                && HttpStatus.resolve(rse.getStatusCode().value()) != null) {
            status = HttpStatus.valueOf(rse.getStatusCode().value());
            message = rse.getReason() != null ? rse.getReason() : status.getReasonPhrase();

        } else if (ex instanceof ConnectException || ex.getCause() instanceof ConnectException) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            message = "A backend service is unavailable";
            log.error("Backend unreachable: {}", ex.getMessage());

        } else {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
            message = "An unexpected error occurred";
            log.error("Unexpected error: {}", ex.getMessage(), ex);
        }

        String path = exchange.getRequest().getPath().value();
        ErrorResponse errorResponse = ErrorResponse.of(status.value(), status.getReasonPhrase(), message, path);

        exchange.getResponse().setStatusCode(status);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);

        byte[] bytes = jsonMapper.writeValueAsBytes(errorResponse);
        return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(bytes)));
    }
}
