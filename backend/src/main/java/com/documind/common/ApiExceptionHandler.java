package com.documind.common;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String,String>> tooLarge(Exception exception) {
        return ResponseEntity.status(413).body(Map.of("code","FILE_TOO_LARGE","message",UploadLimits.TOO_LARGE_MESSAGE));
    }

    @ExceptionHandler(java.io.IOException.class)
    ResponseEntity<Map<String,String>> fileUnavailable(Exception exception) {
        return ResponseEntity.status(503).body(Map.of("code","STORAGE_UNAVAILABLE","message","Document storage is unavailable."));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String,String>> applicationError(ApiException exception) {
        return ResponseEntity.status(exception.status()).headers(headers->{if(exception.status().value()==429)headers.set("Retry-After","60");}).body(Map.of("code",exception.code(),"message",exception.getMessage()));
    }

    @ExceptionHandler({org.springframework.web.bind.MethodArgumentNotValidException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class,
            jakarta.validation.ConstraintViolationException.class,
            org.springframework.web.multipart.support.MissingServletRequestPartException.class,
            org.springframework.web.method.annotation.HandlerMethodValidationException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    ResponseEntity<Map<String,String>> invalidRequest(Exception exception) {
        return ResponseEntity.badRequest().body(Map.of("code","VALIDATION_ERROR","message","Check the supplied fields and try again."));
    }

    @ExceptionHandler({org.springframework.web.servlet.resource.NoResourceFoundException.class,org.springframework.web.servlet.NoHandlerFoundException.class})
    ResponseEntity<Map<String,String>> missingRoute(Exception exception) {return ResponseEntity.status(404).body(Map.of("code","NOT_FOUND","message","Resource not found."));}

    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Map<String,String>> wrongMethod(Exception exception) {return ResponseEntity.status(405).body(Map.of("code","METHOD_NOT_ALLOWED","message","Request method is not supported."));}

    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    ResponseEntity<Map<String,String>> wrongContentType(Exception exception) {return ResponseEntity.status(415).body(Map.of("code","UNSUPPORTED_MEDIA_TYPE","message","Request content type is not supported."));}

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    ResponseEntity<Map<String,String>> denied(Exception exception) {return ResponseEntity.status(403).body(Map.of("code","FORBIDDEN","message","Request is not permitted."));}

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> unexpected(Exception exception) {
        LOG.warn("unexpected_request_error category={}",exception.getClass().getSimpleName());
        return ResponseEntity.status(500).body(Map.of("code","INTERNAL_ERROR","message","The request could not be completed. Please try again."));
    }

    @ExceptionHandler({DataAccessException.class, IllegalStateException.class, org.springframework.transaction.TransactionException.class})
    ResponseEntity<Map<String, String>> infrastructureUnavailable(RuntimeException exception) {
        LOG.warn("Infrastructure check failed: {}", exception.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("code", "SERVICE_UNAVAILABLE", "message", "A required service is unavailable."));
    }
}
