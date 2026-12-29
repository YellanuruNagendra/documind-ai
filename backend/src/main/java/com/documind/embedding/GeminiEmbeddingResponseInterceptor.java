package com.documind.embedding;

import java.io.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.*;
import org.springframework.http.client.*;

/** Gemini returns embeddings in input order but can omit OpenAI's index field. */
final class GeminiEmbeddingResponseInterceptor implements ClientHttpRequestInterceptor {
    private final ObjectMapper json=new ObjectMapper();
    @Override public ClientHttpResponse intercept(HttpRequest request,byte[] body,ClientHttpRequestExecution execution) throws IOException {
        ClientHttpResponse response=execution.execute(request,body);
        if(!response.getStatusCode().is2xxSuccessful())return response;
        try {
            byte[] original=response.getBody().readNBytes(2*1024*1024+1);
            if(original.length>2*1024*1024)throw new IOException("Embedding response exceeds the supported size.");
            var root=json.readTree(original);
            if(root==null || !root.path("data").isArray())throw new IOException("Invalid embedding response.");
            var data=root.path("data");
            for(int i=0;i<data.size();i++) {
                if(!(data.get(i) instanceof ObjectNode entry))throw new IOException("Invalid embedding entry.");
                if(!entry.hasNonNull("index"))entry.put("index",i);
            }
            byte[] normalized=json.writeValueAsBytes(root);
            var headers=new HttpHeaders();headers.putAll(response.getHeaders());headers.setContentLength(normalized.length);
            return new ClientHttpResponse() {
                @Override public HttpStatusCode getStatusCode() throws IOException {return response.getStatusCode();}
                @Override public String getStatusText() throws IOException {return response.getStatusText();}
                @Override public HttpHeaders getHeaders(){return headers;}
                @Override public InputStream getBody(){return new ByteArrayInputStream(normalized);}
                @Override public void close(){response.close();}
            };
        } catch(IOException|RuntimeException exception) {response.close();throw exception;}
    }
}
