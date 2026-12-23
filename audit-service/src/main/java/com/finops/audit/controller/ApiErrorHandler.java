package com.finops.audit.controller;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiErrorHandler {

    /** PostgreSQL refuses a search with characters it cannot store, like a zero byte. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail invalidValue() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The search contains characters that are not allowed");
    }
}
