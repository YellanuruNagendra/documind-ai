package com.documind.common;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Semaphore;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.slf4j.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/** Bounded request bodies and metadata-only request logs; never log paths, queries, headers or bodies. */
@Component @Order(Ordered.HIGHEST_PRECEDENCE+10)
public class RequestSafetyFilter extends OncePerRequestFilter {
    static final int MAX_JSON_BYTES=64*1024;
    private static final Logger LOG=LoggerFactory.getLogger(RequestSafetyFilter.class);
    private final ObjectMapper json;
    private final Semaphore multipart=new Semaphore(2);
    public RequestSafetyFilter(ObjectMapper json){this.json=json;}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws IOException,ServletException {
        String id=UUID.randomUUID().toString();response.setHeader("X-Request-ID",id);MDC.put("requestId",id);
        long start=System.nanoTime();boolean upload=false;
        try {
            HttpServletRequest bounded=request;
            if(RequestPaths.routed(request).startsWith("/api/") && Set.of("POST","PUT","PATCH","DELETE").contains(request.getMethod())) {
                boolean isMultipart=request.getContentType()!=null && request.getContentType().toLowerCase(Locale.ROOT).startsWith("multipart/");
                if(isMultipart) {
                    upload=multipart.tryAcquire();
                    if(!upload){error(response,429,"UPLOAD_BUSY","The upload service is busy. Please retry shortly.");return;}
                } else {
                    if(request.getContentLengthLong()>MAX_JSON_BYTES){error(response,413,"REQUEST_TOO_LARGE","JSON requests are limited to 64 KiB.");return;}
                    byte[] body=request.getInputStream().readNBytes(MAX_JSON_BYTES+1);
                    if(body.length>MAX_JSON_BYTES){error(response,413,"REQUEST_TOO_LARGE","JSON requests are limited to 64 KiB.");return;}
                    bounded=new BufferedRequest(request,body);
                }
            }
            chain.doFilter(bounded,response);
        } catch(Exception exception) {
            LOG.warn("request_failed category={}",exception.getClass().getSimpleName());
            if(!response.isCommitted()) {
                response.resetBuffer();
                if(exception instanceof org.springframework.dao.DataAccessException)error(response,503,"SERVICE_UNAVAILABLE","A required service is unavailable.");
                else error(response,500,"INTERNAL_ERROR","The request could not be completed. Please try again.");
            }
        } finally {
            if(upload)multipart.release();
            Object pattern=request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            String method=Set.of("GET","POST","PUT","PATCH","DELETE","OPTIONS","HEAD").contains(request.getMethod())?request.getMethod():"OTHER";
            LOG.info("request_completed method={} route={} status={} durationMs={}",method,pattern==null?"UNMAPPED":pattern,response.getStatus(),(System.nanoTime()-start)/1_000_000);
            MDC.remove("requestId");
        }
    }
    private void error(HttpServletResponse response,int status,String code,String message) throws IOException {
        response.setStatus(status);response.setContentType("application/json");response.setHeader("Cache-Control","no-store");
        response.setHeader("X-Content-Type-Options","nosniff");
        if(status==429)response.setHeader("Retry-After","60");
        json.writeValue(response.getOutputStream(),Map.of("code",code,"message",message));
    }
    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final byte[] body;
        BufferedRequest(HttpServletRequest request,byte[] body){super(request);this.body=body;}
        @Override public ServletInputStream getInputStream() {
            var input=new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read(){return input.read();}
                @Override public int read(byte[] bytes,int offset,int length){return input.read(bytes,offset,length);}
                @Override public boolean isFinished(){return input.available()==0;}
                @Override public boolean isReady(){return true;}
                @Override public void setReadListener(ReadListener listener){throw new UnsupportedOperationException("Async request reading is unsupported");}
            };
        }
        @Override public BufferedReader getReader(){return new BufferedReader(new InputStreamReader(getInputStream(),StandardCharsets.UTF_8));}
    }
}
