package com.documind.common;

import jakarta.servlet.http.HttpServletRequest;

public final class RequestPaths {
    private RequestPaths() {}
    /** Container-decoded routing path, not raw encoded URI; also handles a non-root servlet context. */
    public static String routed(HttpServletRequest request) {
        String servlet=request.getServletPath();
        return servlet.isEmpty()?request.getRequestURI().substring(request.getContextPath().length()):servlet;
    }
}
